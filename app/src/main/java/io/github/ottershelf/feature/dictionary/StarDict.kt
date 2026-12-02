package io.github.ottershelf.feature.dictionary

import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.text.Normalizer
import java.util.zip.GZIPInputStream

/**
 * StarDict dictionaries (FreeDict's downloads, and the files a user imports), turned into a glossary
 * pack ([Packs]) when they are installed, so Look up reads one format: an `.ifo` (the name and how
 * entries are stored), an `.idx` (each word and where its entry is; may be gzipped), a `.dict` (the
 * entries; may be dictzipped, `.dict.dz`) and an optional `.syn` (more words for an entry). The
 * text fields of an entry are kept, as HTML ([html]); pictures and sounds are left out.
 */
internal object StarDict {

    /** The files aren't a StarDict dictionary after all (no `.ifo` header, or no words). */
    class NotADictionary : IOException("Not a StarDict dictionary")

    class Info(
        val name: String,
        val wordCount: Int,
        val offsetBits: Int,
        /** Each entry's fields' types when every entry has the same ones (`h`, `tm`); null when each entry says. */
        val sameTypes: String?,
        val description: String,
    )

    /** One dictionary's files. */
    class Files(val ifo: File, val idx: File, val dict: File, val syn: File?)

    /** The `.ifo`'s settings, or null when [text] isn't one. */
    fun parseInfo(text: String): Info? {
        val lines = text.removePrefix(BOM).lines()
        if (lines.firstOrNull()?.trim() != "StarDict's dict ifo file") return null
        val values = lines.drop(1).mapNotNull { line ->
            val i = line.indexOf('=')
            if (i <= 0) null else line.substring(0, i).trim() to line.substring(i + 1).trim()
        }.toMap()
        return Info(
            name = values["bookname"].orEmpty(),
            wordCount = values["wordcount"]?.toIntOrNull() ?: 0,
            offsetBits = if (values["idxoffsetbits"] == "64") 64 else 32,
            sameTypes = values["sametypesequence"]?.takeIf { it.isNotEmpty() },
            description = values["description"].orEmpty(),
        )
    }

    /** The complete dictionaries in [dir]: each `.ifo` with its `.idx` and `.dict` (gzipped or not) and any `.syn`. */
    fun find(dir: File): List<Files> {
        val files = dir.listFiles().orEmpty().filter { it.isFile }.associateBy { it.name }
        return files.values.filter { it.name.endsWith(".ifo", ignoreCase = true) }.sortedBy { it.name }.mapNotNull { ifo ->
            val stem = ifo.name.dropLast(4)
            fun pick(vararg names: String) = names.firstNotNullOfOrNull { n -> files.entries.firstOrNull { it.key.equals(n, ignoreCase = true) }?.value }
            val idx = pick("$stem.idx", "$stem.idx.gz") ?: return@mapNotNull null
            val dict = pick("$stem.dict", "$stem.dict.dz", "$stem.dict.gz") ?: return@mapNotNull null
            Files(ifo, idx, dict, pick("$stem.syn", "$stem.syn.dz", "$stem.syn.gz"))
        }
    }

    /** The file names a StarDict dictionary is made of (what's kept from an archive). */
    fun isPart(name: String): Boolean {
        val n = name.lowercase()
        return PARTS.any { n.endsWith(it) }
    }

    private val PARTS = listOf(".ifo", ".idx", ".idx.gz", ".dict", ".dict.dz", ".dict.gz", ".syn", ".syn.dz", ".syn.gz")

    /**
     * Writes [files] to a glossary pack at [out] with [meta] (its `name` is the `.ifo`'s when not
     * given). [progress] hears 0..1 now and then; [active] false stops it (a cancel). The count of
     * words written.
     */
    fun convert(files: Files, out: File, meta: Map<String, String>, progress: (Float) -> Unit = {}, active: () -> Boolean = { true }): Long {
        val info = parseInfo(files.ifo.readText()) ?: throw NotADictionary()
        val idx = readMaybeGzipped(files.idx)
        val plainDict = if (isGzip(files.dict)) {
            File(out.parentFile, out.name + ".dict").also { tmp ->
                GZIPInputStream(files.dict.inputStream(), BUFFER).use { input -> tmp.outputStream().use { input.copyTo(it, BUFFER) } }
            }
        } else files.dict
        try {
            out.delete()
            val db = SQLiteDatabase.openOrCreateDatabase(out, null)
            try {
                Packs.createGlossary(db)
                var words = 0L
                db.beginTransaction()
                try {
                    val insertEntry = db.compileStatement("INSERT INTO entries(id, word, body) VALUES (?, ?, ?)")
                    val insertKey = db.compileStatement("INSERT INTO keys(key, entry) VALUES (?, ?)")
                    /** The entry id of each .idx word, in order (for .syn). */
                    val entryOfIndex = ArrayList<Long>(maxOf(info.wordCount, 16))
                    /** Words sharing one entry (same place in .dict) share its row. */
                    val entryAt = HashMap<Long, Long>()
                    var nextId = 1L
                    RandomAccessFile(plainDict, "r").use { dict ->
                        var pos = 0
                        val offsetBytes = info.offsetBits / 8
                        while (pos < idx.size) {
                            val end = indexOfZero(idx, pos)
                            if (end < 0 || end + offsetBytes + 4 > idx.size) break
                            val word = String(idx, pos, end - pos, Charsets.UTF_8)
                            var p = end + 1
                            val offset = if (offsetBytes == 8) readLong(idx, p) else readInt(idx, p).toLong() and 0xFFFFFFFFL
                            p += offsetBytes
                            val size = readInt(idx, p).toLong() and 0xFFFFFFFFL
                            pos = p + 4
                            val place = offset
                            var id = entryAt[place]
                            if (id == null && size in 1..MAX_ENTRY_BYTES && offset + size <= dict.length()) {
                                val data = ByteArray(size.toInt())
                                dict.seek(offset)
                                dict.readFully(data)
                                val body = html(data, info.sameTypes)
                                if (body.isNotBlank()) {
                                    id = nextId++
                                    insertEntry.bindLong(1, id)
                                    insertEntry.bindString(2, word)
                                    insertEntry.bindString(3, body)
                                    insertEntry.executeInsert()
                                    entryAt[place] = id
                                }
                            }
                            entryOfIndex += id ?: -1L
                            if (id != null && word.isNotBlank()) {
                                insertKey.bindString(1, key(word))
                                insertKey.bindLong(2, id)
                                insertKey.executeInsert()
                                words++
                            }
                            if (entryOfIndex.size % 2000 == 0) {
                                if (!active()) throw kotlinx.coroutines.CancellationException()
                                progress(pos.toFloat() / idx.size)
                            }
                        }
                    }
                    files.syn?.let { syn ->
                        val bytes = readMaybeGzipped(syn)
                        var pos = 0
                        while (pos < bytes.size) {
                            val end = indexOfZero(bytes, pos)
                            if (end < 0 || end + 4 > bytes.size) break
                            val word = String(bytes, pos, end - pos, Charsets.UTF_8)
                            val index = readInt(bytes, end + 1)
                            pos = end + 5
                            val id = entryOfIndex.getOrNull(index)?.takeIf { it > 0 } ?: continue
                            if (word.isBlank()) continue
                            insertKey.bindString(1, key(word))
                            insertKey.bindLong(2, id)
                            insertKey.executeInsert()
                        }
                    }
                    if (words == 0L) throw NotADictionary()
                    val all = LinkedHashMap(meta)
                    all.putIfAbsent("name", info.name.ifBlank { files.ifo.name.dropLast(4) })
                    all["entries"] = words.toString()
                    all.putIfAbsent("license", licenseOf(info.description))
                    Packs.writeMeta(db, all)
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
                db.execSQL("CREATE INDEX keys_key ON keys(key)")
                return words
            } finally {
                db.close()
            }
        } finally {
            if (plainDict !== files.dict) plainDict.delete()
        }
    }

    /** How a word is looked up: lower case, composed. */
    fun key(word: String): String = Normalizer.normalize(word.trim(), Normalizer.Form.NFC).lowercase()

    /**
     * An entry's text fields as HTML: `h` (HTML) and `g` (Pango markup) as they are, `x` (XDXF)
     * without its repeated headword, `t` (a pronunciation) between slashes, and plain text (`m`,
     * `l`, `y` and the rest) escaped with its line breaks. Pictures, sounds and other binary
     * fields (upper-case types) are left out.
     */
    fun html(data: ByteArray, sameTypes: String?): String {
        val parts = mutableListOf<String>()
        var pos = 0
        if (sameTypes != null) {
            for ((i, type) in sameTypes.withIndex()) {
                if (pos > data.size) break
                val last = i == sameTypes.lastIndex
                if (type.isLowerCase()) {
                    val end = if (last) data.size else indexOfZero(data, pos).let { if (it < 0) data.size else it }
                    field(type, String(data, pos, end - pos, Charsets.UTF_8))?.let(parts::add)
                    pos = end + 1
                } else {
                    val size = if (last) data.size - pos else if (pos + 4 <= data.size) readInt(data, pos) else break
                    if (!last) pos += 4
                    pos += size
                }
            }
        } else {
            while (pos < data.size) {
                val type = data[pos].toInt().toChar()
                pos++
                if (type.isLowerCase()) {
                    val end = indexOfZero(data, pos).let { if (it < 0) data.size else it }
                    field(type, String(data, pos, end - pos, Charsets.UTF_8))?.let(parts::add)
                    pos = end + 1
                } else {
                    if (pos + 4 > data.size) break
                    pos += 4 + readInt(data, pos)
                }
            }
        }
        return parts.joinToString("<br>").take(MAX_BODY_CHARS)
    }

    private fun field(type: Char, text: String): String? {
        if (text.isBlank()) return null
        return when (type) {
            'h', 'g' -> text
            'x' -> XDXF_KEY.replace(text, "").replace("\n", "<br>")
            't' -> "/" + escape(text.trim()) + "/"
            else -> escape(text).replace("\n", "<br>")
        }
    }

    private val XDXF_KEY = Regex("<k>.*?</k>", RegexOption.DOT_MATCHES_ALL)

    private fun escape(text: String) = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    /** The licence line of an `.ifo` description (HTML in FreeDict's): its text, shortened. */
    private fun licenseOf(description: String): String =
        io.github.ottershelf.feature.reader.lookup.HtmlText.toPlain(description.replace("<br>", " ")).take(400)

    private fun readMaybeGzipped(file: File): ByteArray =
        if (isGzip(file)) GZIPInputStream(file.inputStream(), BUFFER).use { it.readBytes() } else file.readBytes()

    private fun isGzip(file: File): Boolean = Archives.kind(file) == Archives.Kind.Gzip

    private fun indexOfZero(bytes: ByteArray, from: Int): Int {
        for (i in from until bytes.size) if (bytes[i].toInt() == 0) return i
        return -1
    }

    private fun readInt(b: ByteArray, p: Int): Int =
        (b[p].toInt() and 0xFF shl 24) or (b[p + 1].toInt() and 0xFF shl 16) or (b[p + 2].toInt() and 0xFF shl 8) or (b[p + 3].toInt() and 0xFF)

    private fun readLong(b: ByteArray, p: Int): Long =
        (readInt(b, p).toLong() and 0xFFFFFFFFL shl 32) or (readInt(b, p + 4).toLong() and 0xFFFFFFFFL)

    private val BOM = Char(0xFEFF).toString()
    private const val BUFFER = 64 * 1024
    private const val MAX_ENTRY_BYTES = 1L shl 20
    private const val MAX_BODY_CHARS = 20_000
}
