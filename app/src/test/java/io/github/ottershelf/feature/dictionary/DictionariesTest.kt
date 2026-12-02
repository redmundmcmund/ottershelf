package io.github.ottershelf.feature.dictionary

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest

/** Downloading, checking, installing and removing dictionaries, and Look up reading them. */
@RunWith(AndroidJUnit4::class)
class DictionariesTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val served = mutableMapOf<String, ByteArray>()
    private val asked = mutableListOf<String>()

    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val url = chain.request().url.toString()
        synchronized(asked) { asked += url }
        val body = served[url]
        Response.Builder()
            .request(chain.request())
            .protocol(Protocol.HTTP_1_1)
            .code(if (body == null) 404 else 200)
            .message("")
            .body((body ?: ByteArray(0)).toResponseBody("application/octet-stream".toMediaType()))
            .build()
    }.build()

    private val root by lazy { temp.newFolder("dictionaries") }

    private fun dictionaries(): Dictionaries {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = PreferenceDataStoreFactory.create(scope = scope) { File(temp.root, "settings.preferences_pb") }
        return Dictionaries(context, scope, prefs, root, { client }, Dispatchers.IO, WIKTIONARY_INDEX, FREEDICT_DB)
    }

    @After
    fun tearDown() = scope.cancel()

    private fun hex(algorithm: String, bytes: ByteArray) = MessageDigest.getInstance(algorithm).digest(bytes).joinToString("") { "%02x".format(it) }

    private fun frenchPack(): ByteArray {
        val file = DictionaryFixtures.wiktionaryPack(
            temp.newFolder(),
            "fr",
            "French",
            listOf(
                Triple("chat", "Noun", """[{"g":"cat","e":"Le chat dort.","t":"The cat sleeps."},{"g":"tomcat"}]"""),
                Triple("chats", "Noun", """[{"g":"plural of chat","f":"chat"}]"""),
            ),
        )
        return DictionaryFixtures.gzip(file.readBytes())
    }

    private fun serveWiktionary(pack: ByteArray, checksum: String = hex("SHA-256", pack)) {
        served[PACK_URL] = pack
        served[WIKTIONARY_INDEX] = """
            {"format": 1, "packs": [{"code": "fr", "language": "French", "url": "$PACK_URL", "size": ${pack.size}, "entries": 2, "sha256": "$checksum", "version": "1"}]}
        """.trimIndent().toByteArray()
    }

    private suspend fun Dictionaries.settled(key: String) = withTimeout(20_000) { tasks.first { key !in it || it[key]?.state is DictionaryTask.State.Failed } }

    @Test
    fun aWiktionaryPackIsDownloadedCheckedAndRead() = runBlocking<Unit> {
        serveWiktionary(frenchPack())
        val dictionaries = dictionaries()
        val item = dictionaries.catalog(DictionarySource.Wiktionary).single()
        dictionaries.download(item, "French")
        dictionaries.settled(item.key)
        val installed = withTimeout(20_000) { dictionaries.installed.first { it.isNotEmpty() } }.single()
        assertEquals("wiktionary-fr", installed.id)
        assertEquals(DictionaryKind.Wiktionary, installed.kind)
        assertEquals("wiktionary:fr", installed.key)
        assertEquals("French", installed.languageName)

        val source = dictionaries.lookupSource
        assertTrue(source.hasDefinitions)
        val chat = source.definitions("chat").single()
        assertEquals("fr", chat.code)
        assertEquals("French", chat.language)
        assertEquals("Noun", chat.partOfSpeech)
        assertEquals(listOf("cat", "tomcat"), chat.senses.map { it.text.text })
        assertEquals("Le chat dort.", chat.senses[0].example?.text)
        assertEquals("The cat sleeps.", chat.senses[0].translation?.text)
        assertEquals("chat", source.definitions("chats").single().senses.single().formOf)
        // Exact, as a Wiktionary title: "Chat" is another page.
        assertEquals(emptyList<Any>(), source.definitions("Chat"))

        // Nothing is left of the download but the pack.
        assertEquals(listOf("wiktionary-fr"), root.list()!!.toList())

        val before = source.generation
        dictionaries.delete(installed.id)
        withTimeout(20_000) { dictionaries.installed.first { it.isEmpty() } }
        assertFalse(source.hasDefinitions)
        assertTrue(source.generation != before)
        assertFalse(File(root, "wiktionary-fr").exists())
    }

    @Test
    fun aDamagedDownloadIsNotInstalled() = runBlocking<Unit> {
        serveWiktionary(frenchPack(), checksum = "0".repeat(64))
        val dictionaries = dictionaries()
        val item = dictionaries.catalog(DictionarySource.Wiktionary).single()
        dictionaries.download(item, "French")
        val tasks = dictionaries.settled(item.key)
        assertEquals(DictionaryTask.State.Failed(Failure.Damaged), tasks.getValue(item.key).state)
        assertEquals(emptyList<InstalledDictionary>(), dictionaries.installed.value)
        assertEquals(emptyList<String>(), root.list()!!.toList())
        dictionaries.cancel(item.key)
        assertEquals(emptyMap<String, DictionaryTask>(), dictionaries.tasks.value)
    }

    @Test
    fun aFailedDownloadSaysSo() = runBlocking<Unit> {
        serveWiktionary(frenchPack())
        val dictionaries = dictionaries()
        val item = dictionaries.catalog(DictionarySource.Wiktionary).single()
        served.remove(PACK_URL)
        dictionaries.download(item, "French")
        assertEquals(DictionaryTask.State.Failed(Failure.Network), dictionaries.settled(item.key).getValue(item.key).state)
    }

    @Test
    fun aFreeDictDictionaryIsConvertedAndSuitsItsLanguage() = runBlocking<Unit> {
        val archive = DictionaryFixtures.xz(
            DictionaryFixtures.tar(
                DictionaryFixtures.starDict(entries = listOf("chat" to "<div>cat</div>")).mapKeys { "fra-eng/${it.key}" },
            ),
        )
        served[FREEDICT_DB] = """
            [{"name": "fra-eng", "headwords": "1", "releases": [{"platform": "stardict", "URL": "$FREEDICT_URL", "size": "${archive.size}", "checksum": "${hex("SHA-512", archive)}", "version": "1"}]}]
        """.trimIndent().toByteArray()
        served[FREEDICT_URL] = archive
        val dictionaries = dictionaries()
        val item = dictionaries.catalog(DictionarySource.FreeDict).single()
        dictionaries.download(item, "French → English")
        dictionaries.settled(item.key)
        val installed = withTimeout(20_000) { dictionaries.installed.first { it.isNotEmpty() } }.single()
        assertEquals(DictionaryKind.Glossary, installed.kind)
        assertEquals(DictionarySource.FreeDict, installed.source)
        assertEquals("freedict:fra-eng", installed.key)

        val source = dictionaries.lookupSource
        assertFalse(source.hasDefinitions)
        assertEquals("cat", source.glossaries(listOf("Chat", "chat"), "fr").single().text.text)
        // An English book isn't looked up in a French dictionary.
        assertEquals(emptyList<Any>(), source.glossaries(listOf("chat"), "en"))
    }

    @Test
    fun onlineLookupIsOnUntilTurnedOff() = runBlocking<Unit> {
        val dictionaries = dictionaries()
        assertTrue(dictionaries.onlineLookup.value)
        dictionaries.setOnlineLookup(false)
        withTimeout(20_000) { dictionaries.onlineLookup.first { !it } }
    }

    private companion object {
        const val WIKTIONARY_INDEX = "https://github.com/test/releases/download/dictionaries/index.json"
        const val PACK_URL = "https://github.com/test/releases/download/dictionaries/wiktionary-fr.sqlite.gz"
        const val FREEDICT_DB = "https://freedict.org/freedict-database.json"
        const val FREEDICT_URL = "https://download.freedict.org/dictionaries/fra-eng/1/freedict-fra-eng-1.stardict.tar.xz"
    }
}
