package io.github.ottershelf.feature.dictionary

import android.database.sqlite.SQLiteDatabase
import androidx.compose.ui.text.AnnotatedString
import io.github.ottershelf.feature.reader.lookup.GlossaryEntry
import io.github.ottershelf.feature.reader.lookup.HtmlText
import io.github.ottershelf.feature.reader.lookup.Sense
import io.github.ottershelf.feature.reader.lookup.WikimediaParsing
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File

/**
 * A dictionary on the phone is one SQLite file (`dict.sqlite`), read-only once installed:
 *
 * - `meta(key, value)`: `format` (1), `kind` (`wiktionary` or `glossary`), `lang` (the words'
 *   language code, "" when not known), `lang_name`, `name`, `source` (`wiktionary:fr`,
 *   `freedict:fra-eng`, `import`), `version`, `entries`, `license`.
 * - A Wiktionary pack (built by tools/dictionary-packs from kaikki.org's extracts):
 *   `entries(word, pos, senses)`, indexed on `word` (exact: `Chat` isn't `chat`, as on Wiktionary);
 *   `senses` is a JSON array of `{g: gloss, e: example, t: its translation, f: form of}`.
 * - A glossary (StarDict, written by [StarDict.convert]): `entries(id, word, body)`, the body as
 *   HTML, and `keys(key, entry)` indexed on `key` (lower case, NFC), one row per word or synonym.
 */
internal object Packs {

    const val FILE = "dict.sqlite"
    const val FORMAT = "1"

    fun createGlossary(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE meta(key TEXT PRIMARY KEY, value TEXT)")
        db.execSQL("CREATE TABLE entries(id INTEGER PRIMARY KEY, word TEXT NOT NULL, body TEXT NOT NULL)")
        db.execSQL("CREATE TABLE keys(key TEXT NOT NULL, entry INTEGER NOT NULL)")
    }

    fun writeMeta(db: SQLiteDatabase, meta: Map<String, String>) {
        val all = LinkedHashMap(meta)
        all["format"] = FORMAT
        all.putIfAbsent("kind", "glossary")
        val insert = db.compileStatement("INSERT OR REPLACE INTO meta(key, value) VALUES (?, ?)")
        for ((k, v) in all) {
            insert.bindString(1, k)
            insert.bindString(2, v)
            insert.executeInsert()
        }
    }

    /** [file]'s meta table, or null when it isn't a dictionary this app can read. */
    fun readMeta(file: File): Map<String, String>? = runCatching {
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS).use { db ->
            db.rawQuery("SELECT key, value FROM meta", null).use { c ->
                buildMap { while (c.moveToNext()) put(c.getString(0), c.getString(1).orEmpty()) }
            }
        }
    }.getOrNull()?.takeIf { it["format"] == FORMAT && (it["kind"] == "wiktionary" || it["kind"] == "glossary") }

    /** The dictionary [meta] describes, in folder [dir]. */
    fun describe(dir: File, meta: Map<String, String>): InstalledDictionary {
        val kind = if (meta["kind"] == "wiktionary") DictionaryKind.Wiktionary else DictionaryKind.Glossary
        val source = meta["source"].orEmpty()
        return InstalledDictionary(
            id = dir.name,
            kind = kind,
            source = when {
                kind == DictionaryKind.Wiktionary -> DictionarySource.Wiktionary
                source.startsWith("freedict:") -> DictionarySource.FreeDict
                else -> DictionarySource.Imported
            },
            key = source.takeIf { ':' in it },
            name = meta["name"].orEmpty().ifBlank { dir.name },
            language = meta["lang"].orEmpty(),
            languageName = meta["lang_name"].orEmpty(),
            entries = meta["entries"]?.toLongOrNull() ?: 0,
            bytes = File(dir, FILE).length(),
            version = meta["version"].orEmpty(),
            license = meta["license"].orEmpty(),
        )
    }
}

/** An installed dictionary, open for Look up. The database opens at the first lookup. */
internal class Pack(val info: InstalledDictionary, private val file: File) {

    @Volatile private var db: SQLiteDatabase? = null
    @Volatile private var closed = false

    private fun db(): SQLiteDatabase? {
        if (closed) return null
        db?.let { return it }
        return synchronized(this) {
            if (closed) return null
            db ?: SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS)
                .also { db = it }
        }
    }

    fun close() = synchronized(this) {
        closed = true
        db?.close()
        db = null
    }

    /** A Wiktionary pack's entries for [word] exactly as written. */
    fun definitions(word: String): List<WikimediaParsing.RawEntry> = read(emptyList()) { db ->
        db.rawQuery("SELECT pos, senses FROM entries WHERE word = ?", arrayOf(word)).use { c ->
            buildList {
                while (c.moveToNext()) {
                    val senses = senses(c.getString(1))
                    if (senses.isNotEmpty()) add(WikimediaParsing.RawEntry(info.language, info.languageName, c.getString(0), senses))
                }
            }
        }
    }

    /** A glossary's entries for the first of [words] it has (at most [MAX_GLOSSARY_ENTRIES]). */
    fun glossary(words: List<String>): List<GlossaryEntry> = read(emptyList()) { db ->
        for (word in words) {
            val found = db.rawQuery(
                "SELECT e.word, e.body FROM keys k JOIN entries e ON e.id = k.entry WHERE k.key = ? GROUP BY e.id ORDER BY MIN(k.rowid) LIMIT $MAX_GLOSSARY_ENTRIES",
                arrayOf(StarDict.key(word)),
            ).use { c ->
                buildList {
                    while (c.moveToNext()) {
                        val text = HtmlText.toLines(c.getString(1))
                        if (text.isNotBlank()) add(GlossaryEntry(info.name, c.getString(0), text))
                    }
                }
            }
            if (found.isNotEmpty()) return@read found
        }
        emptyList()
    }

    private inline fun <T> read(fallback: T, block: (SQLiteDatabase) -> T): T =
        try {
            db()?.let(block) ?: fallback
        } catch (e: Exception) {
            // Deleted while asked, or damaged: it answers nothing.
            fallback
        }

    private fun senses(json: String): List<Sense> {
        val array = runCatching { JSON.parseToJsonElement(json) }.getOrNull() as? JsonArray ?: return emptyList()
        return array.mapNotNull { element ->
            val o = element as? JsonObject ?: return@mapNotNull null
            val gloss = o.string("g")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            Sense(
                text = AnnotatedString(gloss),
                example = o.string("e")?.let(::AnnotatedString),
                translation = o.string("t")?.let(::AnnotatedString),
                formOf = o.string("f"),
            )
        }
    }

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private companion object {
        val JSON = Json { ignoreUnknownKeys = true }
        const val MAX_GLOSSARY_ENTRIES = 3
    }
}
