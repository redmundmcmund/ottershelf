package io.github.ottershelf.feature.dictionary

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import io.github.ottershelf.feature.reader.lookup.GlossaryEntry
import io.github.ottershelf.feature.reader.lookup.LookupText
import io.github.ottershelf.feature.reader.lookup.OfflineDictionaries
import io.github.ottershelf.feature.reader.lookup.WikimediaParsing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.GZIPInputStream

/**
 * The dictionaries on the phone (Settings > Dictionaries), for Look up ([lookupSource]) to read
 * without a connection:
 *
 * - **Wiktionary packs** ([Catalogs.wiktionary]): a language's words with English definitions,
 *   built from kaikki.org's extracts by tools/dictionary-packs and published with this project's
 *   releases; a gzipped SQLite file, checked against its SHA-256, unpacked as it is.
 * - **FreeDict** ([Catalogs.freedict]): bilingual StarDict dictionaries (a word's translations),
 *   a `.tar.xz` checked against its SHA-512 and converted ([StarDict.convert]).
 * - **Imported** StarDict files: an archive (zip, tar, tar.gz, tar.xz) or the loose files chosen.
 *
 * Each is a folder under `noBackupFilesDir/dictionaries/` holding `dict.sqlite` ([Packs]); a
 * download or import is built in a `.tmp-` folder and moved in only when complete, so a cancelled
 * or failed one leaves nothing (left-over `.tmp-` folders are removed at start). Installing what is
 * already there replaces it. The work runs in [scope] (the app's), so it carries on when Settings
 * is left; [tasks] shows it (Cancel; a failure stays until dismissed or tried again).
 *
 * [onlineLookup] (on unless turned off): whether Look up may ask Wiktionary and Wikipedia; off,
 * only what is on the phone answers.
 */
class Dictionaries internal constructor(
    private val context: Context,
    private val scope: CoroutineScope,
    private val prefs: DataStore<Preferences>,
    private val root: File,
    private val client: () -> OkHttpClient,
    private val io: CoroutineDispatcher,
    private val wiktionaryIndexUrl: String,
    private val freedictUrl: String,
) {
    constructor(context: Context, scope: CoroutineScope, prefs: DataStore<Preferences>) : this(
        context = context.applicationContext,
        scope = scope,
        prefs = prefs,
        root = File(context.noBackupFilesDir, "dictionaries"),
        client = { DictionaryHttp.client },
        io = Dispatchers.IO,
        wiktionaryIndexUrl = Catalogs.WIKTIONARY_INDEX,
        freedictUrl = Catalogs.FREEDICT_DATABASE,
    )

    private val _installed = MutableStateFlow<List<InstalledDictionary>>(emptyList())

    /** What is on the phone: Wiktionary packs first, then glossaries, each by name. */
    val installed: StateFlow<List<InstalledDictionary>> = _installed.asStateFlow()

    private val _tasks = MutableStateFlow<Map<String, DictionaryTask>>(emptyMap())

    /** Downloads and imports under way, or failed (by catalog key, or [DictionaryTask.IMPORT]). */
    val tasks: StateFlow<Map<String, DictionaryTask>> = _tasks.asStateFlow()

    private val jobs = ConcurrentHashMap<String, Job>()

    val onlineLookup: StateFlow<Boolean> = prefs.data
        .catch { emit(androidx.datastore.preferences.core.emptyPreferences()) }
        .map { it[ONLINE_LOOKUP] ?: true }
        .stateIn(scope, SharingStarted.Eagerly, true)

    fun setOnlineLookup(on: Boolean) {
        scope.launch { runCatching { prefs.edit { it[ONLINE_LOOKUP] = on } } }
    }

    // --- what is installed -----------------------------------------------------------------------

    @Volatile private var packs: List<Pack>? = null
    @Volatile private var generation = 0
    private val lock = Any()

    init {
        scope.launch(io) { packs() }
    }

    /** The installed dictionaries, read from disk the first time. */
    private fun packs(): List<Pack> {
        packs?.let { return it }
        return synchronized(lock) { packs ?: scan().also { publish(it) } }
    }

    private fun scan(): List<Pack> {
        root.mkdirs()
        root.listFiles().orEmpty().filter { it.isDirectory && it.name.startsWith(TEMP_PREFIX) }.forEach { it.deleteRecursively() }
        return root.listFiles().orEmpty()
            .filter { it.isDirectory && !it.name.startsWith(".") }
            .mapNotNull { dir ->
                val file = File(dir, Packs.FILE)
                Packs.readMeta(file)?.let { Pack(Packs.describe(dir, it), file) }
            }
            .sortedWith(compareBy({ it.info.kind }, { it.info.name.lowercase() }))
    }

    private fun publish(list: List<Pack>) {
        packs = list
        generation++
        _installed.value = list.map { it.info }
    }

    /** Swaps [id]'s folder for [built] (a finished `dict.sqlite`), or removes it ([built] null). */
    private fun replace(id: String, built: File?) = synchronized(lock) {
        val current = packs()
        current.filter { it.info.id == id }.forEach { it.close() }
        val dir = File(root, id)
        dir.deleteRecursively()
        if (built != null) {
            dir.mkdirs()
            if (!built.renameTo(File(dir, Packs.FILE))) {
                built.copyTo(File(dir, Packs.FILE), overwrite = true)
                built.delete()
            }
        }
        val others = current.filter { it.info.id != id }
        val added = built?.let { _ ->
            val file = File(dir, Packs.FILE)
            Packs.readMeta(file)?.let { Pack(Packs.describe(dir, it), file) }
        }
        publish((others + listOfNotNull(added)).sortedWith(compareBy({ it.info.kind }, { it.info.name.lowercase() })))
    }

    fun delete(id: String) {
        scope.launch(io) { replace(id, null) }
    }

    // --- Look up ---------------------------------------------------------------------------------

    internal val lookupSource: OfflineDictionaries = object : OfflineDictionaries {
        override val generation: Int get() = this@Dictionaries.generation.also { packs() }

        override val hasDefinitions: Boolean get() = packs().any { it.info.kind == DictionaryKind.Wiktionary }

        override fun definitions(word: String): List<WikimediaParsing.RawEntry> =
            packs().filter { it.info.kind == DictionaryKind.Wiktionary }.flatMap { it.definitions(word) }

        override fun glossaries(words: List<String>, bookLang: String): List<GlossaryEntry> =
            packs().filter { it.info.kind == DictionaryKind.Glossary && suits(it.info, bookLang) }.flatMap { it.glossary(words) }
    }

    private fun suits(info: InstalledDictionary, bookLang: String): Boolean =
        info.language.isBlank() || LookupText.language(info.language) == bookLang

    // --- catalogs --------------------------------------------------------------------------------

    private val catalogs = ConcurrentHashMap<DictionarySource, List<CatalogItem>>()

    /** The dictionaries [source] offers (fetched once a session); throws when it can't be read. */
    suspend fun catalog(source: DictionarySource): List<CatalogItem> {
        catalogs[source]?.let { return it }
        val items = withContext(io) {
            when (source) {
                DictionarySource.Wiktionary -> Catalogs.wiktionary(fetchText(wiktionaryIndexUrl))
                DictionarySource.FreeDict -> Catalogs.freedict(fetchText(freedictUrl))
                DictionarySource.Imported -> emptyList()
            }
        }
        if (items.isEmpty()) throw IOException("Empty catalog")
        catalogs[source] = items
        return items
    }

    private fun fetchText(url: String): String =
        client().newCall(Request.Builder().url(url).get().build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            response.body.string()
        }

    // --- installing ------------------------------------------------------------------------------

    /** Downloads [item] (and replaces the copy on the phone, if any). */
    fun download(item: CatalogItem, title: String) {
        run(item.key, title) { temp ->
            val download = File(temp, "download")
            fetchFile(item, download) { progress -> setTask(item.key, title, DictionaryTask.State.Downloading(progress)) }
            setTask(item.key, title, DictionaryTask.State.Installing)
            val built = File(temp, Packs.FILE)
            when (item.source) {
                DictionarySource.Wiktionary -> {
                    GZIPInputStream(download.inputStream(), BUFFER).use { input -> built.outputStream().use { input.copyTo(it, BUFFER) } }
                    download.delete()
                    val meta = Packs.readMeta(built)
                    if (meta == null || meta["kind"] != "wiktionary") throw DamagedException()
                }
                DictionarySource.FreeDict -> {
                    val unpacked = File(temp, "unpacked")
                    if (!Archives.extract(download, unpacked, MAX_UNPACKED, StarDict::isPart)) throw DamagedException()
                    download.delete()
                    val files = StarDict.find(unpacked).firstOrNull() ?: throw DamagedException()
                    val active = currentCoroutineContext()
                    StarDict.convert(
                        files,
                        built,
                        mapOf(
                            "kind" to "glossary",
                            "lang" to item.from,
                            "lang_name" to (Catalogs.languageName(item.from, java.util.Locale.ENGLISH) ?: item.from),
                            "source" to item.key,
                            "version" to item.version,
                        ),
                        active = { active.isActive },
                    )
                }
                DictionarySource.Imported -> error("Not a download")
            }
            replace(folderName(item.key), built)
        }
    }

    /** Installs the StarDict dictionaries in [uris] (an archive, or the loose files). */
    fun import(uris: List<Uri>) {
        if (uris.isEmpty()) return
        run(DictionaryTask.IMPORT, "") { temp ->
            setTask(DictionaryTask.IMPORT, "", DictionaryTask.State.Installing)
            val picked = File(temp, "picked").apply { mkdirs() }
            val unpacked = File(temp, "unpacked").apply { mkdirs() }
            var total = 0L
            for ((i, uri) in uris.withIndex()) {
                currentCoroutineContext().ensureActive()
                val name = Archives.baseName(displayName(uri) ?: "file$i").ifEmpty { "file$i" }
                val file = File(picked, "$i-$name")
                context.contentResolver.openInputStream(uri)?.use { input -> file.outputStream().use { input.copyTo(it, BUFFER) } }
                    ?: throw IOException("Can't read $name")
                total += file.length()
                if (total > MAX_UNPACKED) throw IOException("Too large")
                // An archive is unpacked; a dictionary's own file is kept under its name.
                if (!Archives.extract(file, unpacked, MAX_UNPACKED, StarDict::isPart)) {
                    if (StarDict.isPart(name)) file.renameTo(File(unpacked, name))
                }
            }
            val found = StarDict.find(unpacked)
            if (found.isEmpty()) throw NoDictionaryException()
            val stamp = System.currentTimeMillis()
            for ((i, files) in found.withIndex()) {
                val built = File(temp, "import-$i.sqlite")
                val active = currentCoroutineContext()
                StarDict.convert(files, built, mapOf("kind" to "glossary", "lang" to "", "source" to "import"), active = { active.isActive })
                replace("import-$stamp-$i", built)
            }
        }
    }

    /** Stops [key]'s download or import (nothing of it is kept), or forgets its failure. */
    fun cancel(key: String) {
        jobs.remove(key)?.cancel()
        _tasks.update { it - key }
    }

    private fun run(key: String, title: String, work: suspend (temp: File) -> Unit) {
        if (jobs[key]?.isActive == true) return
        setTask(key, title, DictionaryTask.State.Downloading(null))
        val job = scope.launch(io) {
            val temp = File(root, "$TEMP_PREFIX${folderName(key)}-${System.nanoTime()}")
            // Said only once the leftovers are gone (a failure, or done: no task).
            var outcome: DictionaryTask.State.Failed? = null
            try {
                packs()
                temp.mkdirs()
                work(temp)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                outcome = DictionaryTask.State.Failed(failureOf(e))
            } finally {
                temp.deleteRecursively()
                jobs.remove(key, currentCoroutineContext().job)
                if (outcome != null) setTask(key, title, outcome) else _tasks.update { it - key }
            }
        }
        jobs[key] = job
    }

    private fun setTask(key: String, title: String, state: DictionaryTask.State) {
        _tasks.update { it + (key to DictionaryTask(key, title, state)) }
    }

    private suspend fun fetchFile(item: CatalogItem, dest: File, progress: (Float?) -> Unit) {
        if (item.size > 0 && root.usableSpace < item.size * SPACE_FACTOR) throw StorageException()
        val call = client().newCall(Request.Builder().url(item.url).get().build())
        val job = currentCoroutineContext().job
        val handle = job.invokeOnCompletion { call.cancel() }
        try {
            val response = try {
                call.execute()
            } catch (e: IOException) {
                throw NetworkException(e)
            }
            response.use { response ->
                if (!response.isSuccessful) throw NetworkException(IOException("HTTP ${response.code}"))
                val length = response.body.contentLength().takeIf { it > 0 } ?: item.size
                val digest = item.checksum.takeIf { it.isNotEmpty() }?.let { MessageDigest.getInstance(item.algorithm) }
                response.body.byteStream().use { input ->
                    dest.outputStream().use { out ->
                        val buffer = ByteArray(BUFFER)
                        var read = 0L
                        var reported = -1
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = try {
                                input.read(buffer)
                            } catch (e: IOException) {
                                throw NetworkException(e)
                            }
                            if (n < 0) break
                            out.write(buffer, 0, n)
                            digest?.update(buffer, 0, n)
                            read += n
                            if (read > MAX_DOWNLOAD) throw IOException("Too large")
                            val percent = if (length > 0) (read * 100 / length).toInt() else -1
                            if (percent != reported) {
                                reported = percent
                                progress(if (length > 0) (read.toFloat() / length).coerceIn(0f, 1f) else null)
                            }
                        }
                    }
                }
                if (digest != null) {
                    val hex = digest.digest().joinToString("") { "%02x".format(it) }
                    if (hex != item.checksum) throw DamagedException()
                }
            }
        } finally {
            handle.dispose()
        }
    }

    private fun displayName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment

    private class NetworkException(cause: IOException) : IOException(cause)
    private class DamagedException : IOException("The download isn't the dictionary it should be")
    private class StorageException : IOException("Not enough room")
    private class NoDictionaryException : IOException("No StarDict dictionary")

    private fun failureOf(e: Throwable): Failure = when (e) {
        is DamagedException -> Failure.Damaged
        is StorageException -> Failure.Storage
        is NoDictionaryException, is StarDict.NotADictionary -> Failure.NoDictionary
        is Archives.UnsupportedArchive -> Failure.Unsupported
        is NetworkException -> Failure.Network
        else -> if (root.usableSpace < MIN_FREE) Failure.Storage else Failure.Other
    }

    internal companion object {
        private val ONLINE_LOOKUP = booleanPreferencesKey("dictionary.online_lookup")
        private const val TEMP_PREFIX = ".tmp-"
        private const val BUFFER = 64 * 1024
        /** Room wanted for a download: itself, and what it unpacks to. */
        private const val SPACE_FACTOR = 4
        private const val MIN_FREE = 16L shl 20
        private const val MAX_DOWNLOAD = 2L shl 30
        private const val MAX_UNPACKED = 4L shl 30

        /** A catalog key as a folder name (`wiktionary:fr` is `wiktionary-fr`). */
        fun folderName(key: String): String = key.map { if (it.isLetterOrDigit() || it == '-' || it == '_') it else '-' }.joinToString("")
    }
}
