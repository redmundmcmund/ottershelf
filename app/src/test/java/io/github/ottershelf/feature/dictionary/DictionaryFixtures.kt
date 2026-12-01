package io.github.ottershelf.feature.dictionary

import android.database.sqlite.SQLiteDatabase
import org.tukaani.xz.LZMA2Options
import org.tukaani.xz.XZOutputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.util.zip.GZIPOutputStream

/** Small StarDict dictionaries, archives and Wiktionary packs, made in the tests. */
internal object DictionaryFixtures {

    /**
     * A StarDict dictionary's files: [entries] (word to its text, as type [type]) in `.idx` order,
     * [shared] words pointing at an earlier word's entry, and [synonyms] (a word and the `.idx`
     * position it stands for).
     */
    fun starDict(
        name: String = "French-English Test",
        entries: List<Pair<String, String>>,
        type: String = "h",
        shared: List<Pair<String, String>> = emptyList(),
        synonyms: List<Pair<String, Int>> = emptyList(),
        gzipped: Boolean = true,
    ): Map<String, ByteArray> {
        val dict = ByteArrayOutputStream()
        val places = LinkedHashMap<String, Pair<Int, Int>>()
        for ((word, text) in entries) {
            val bytes = text.toByteArray()
            places[word] = dict.size() to bytes.size
            dict.write(bytes)
        }
        val idx = ByteArrayOutputStream()
        val out = DataOutputStream(idx)
        val rows = entries.map { it.first to places.getValue(it.first) } + shared.map { (word, of) -> word to places.getValue(of) }
        for ((word, place) in rows.sortedBy { it.first.lowercase() }) {
            out.write(word.toByteArray())
            out.write(0)
            out.writeInt(place.first)
            out.writeInt(place.second)
        }
        val ifo = buildString {
            appendLine("StarDict's dict ifo file")
            appendLine("version=3.0.0")
            appendLine("bookname=$name")
            appendLine("wordcount=${rows.size}")
            appendLine("idxfilesize=${idx.size()}")
            appendLine("sametypesequence=$type")
            appendLine("description=Test data<br>Available under the GPL.")
        }
        val files = linkedMapOf(
            "test.ifo" to ifo.toByteArray(),
            (if (gzipped) "test.idx.gz" else "test.idx") to idx.toByteArray().let { if (gzipped) gzip(it) else it },
            (if (gzipped) "test.dict.dz" else "test.dict") to dict.toByteArray().let { if (gzipped) gzip(it) else it },
        )
        if (synonyms.isNotEmpty()) {
            val syn = ByteArrayOutputStream()
            val s = DataOutputStream(syn)
            for ((word, index) in synonyms) {
                s.write(word.toByteArray())
                s.write(0)
                s.writeInt(index)
            }
            files["test.syn"] = syn.toByteArray()
        }
        return files
    }

    fun gzip(bytes: ByteArray): ByteArray = ByteArrayOutputStream().also { b -> GZIPOutputStream(b).use { it.write(bytes) } }.toByteArray()

    fun xz(bytes: ByteArray): ByteArray = ByteArrayOutputStream().also { b -> XZOutputStream(b, LZMA2Options()).use { it.write(bytes) } }.toByteArray()

    /** A ustar archive of [files] (name to content), names as given (folders included). */
    fun tar(files: Map<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        for ((name, content) in files) {
            val header = ByteArray(512)
            name.toByteArray().copyInto(header, 0)
            "0000644\u0000".toByteArray().copyInto(header, 100)
            "0000000\u0000".toByteArray().copyInto(header, 108)
            "0000000\u0000".toByteArray().copyInto(header, 116)
            String.format("%011o\u0000", content.size).toByteArray().copyInto(header, 124)
            "00000000000\u0000".toByteArray().copyInto(header, 136)
            header[156] = '0'.code.toByte()
            "ustar\u000000".toByteArray().copyInto(header, 257)
            for (i in 148 until 156) header[i] = ' '.code.toByte()
            val sum = header.sumOf { it.toInt() and 0xFF }
            String.format("%06o\u0000 ", sum).toByteArray().copyInto(header, 148)
            out.write(header)
            out.write(content)
            val pad = (512 - content.size % 512) % 512
            out.write(ByteArray(pad))
        }
        out.write(ByteArray(1024))
        return out.toByteArray()
    }

    /** A Wiktionary pack ([Packs]) of [entries] (word, part of speech, senses JSON) in [dir]. */
    fun wiktionaryPack(dir: File, code: String, language: String, entries: List<Triple<String, String, String>>): File {
        dir.mkdirs()
        val file = File(dir, "pack-$code.sqlite")
        file.delete()
        val db = SQLiteDatabase.openOrCreateDatabase(file, null)
        db.execSQL("CREATE TABLE meta(key TEXT PRIMARY KEY, value TEXT)")
        db.execSQL("CREATE TABLE entries(word TEXT NOT NULL, pos TEXT NOT NULL, senses TEXT NOT NULL)")
        for ((word, pos, senses) in entries) db.execSQL("INSERT INTO entries VALUES (?, ?, ?)", arrayOf(word, pos, senses))
        db.execSQL("CREATE INDEX entries_word ON entries(word)")
        val meta = mapOf(
            "format" to "1", "kind" to "wiktionary", "lang" to code, "lang_name" to language,
            "name" to "$language (Wiktionary)", "source" to "wiktionary:$code", "version" to "2026-12-01",
            "entries" to entries.size.toString(), "license" to "CC BY-SA 4.0",
        )
        for ((k, v) in meta) db.execSQL("INSERT INTO meta VALUES (?, ?)", arrayOf(k, v))
        db.close()
        return file
    }
}
