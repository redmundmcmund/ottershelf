package io.github.ottershelf.feature.reader.lookup

import androidx.compose.ui.text.AnnotatedString
import io.github.ottershelf.feature.reader.lookup.WikimediaParsingTest.Companion.fixture
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** Look up with dictionaries on the phone: asked first, Wiktionary online only when it may know more. */
class OfflineLookupTest {

    private class Remote : WikimediaRemote {
        val asked = mutableListOf<String>()
        var offline = false
        override suspend fun get(url: HttpUrl): String? {
            synchronized(asked) { asked += url.toString() }
            if (offline) throw IOException("offline")
            return mapOf(Urls.definition("chat").toString() to fixture("def_chat.json"))[url.toString()]
        }
    }

    private class Offline(
        val packs: Map<String, List<WikimediaParsing.RawEntry>> = emptyMap(),
        val glossary: Map<String, GlossaryEntry> = emptyMap(),
        val glossaryLang: String = "fr",
    ) : OfflineDictionaries {
        override var generation = 1
        override val hasDefinitions get() = packs.isNotEmpty()
        override fun definitions(word: String) = packs[word].orEmpty()
        override fun glossaries(words: List<String>, bookLang: String): List<GlossaryEntry> {
            if (bookLang != glossaryLang) return emptyList()
            return words.firstNotNullOfOrNull { glossary[it.lowercase()] }?.let(::listOf).orEmpty()
        }
    }

    private fun sense(text: String, formOf: String? = null) = Sense(AnnotatedString(text), formOf = formOf)

    private fun english(vararg entries: Pair<String, List<Sense>>) = entries.associate { (word, senses) ->
        word to listOf(WikimediaParsing.RawEntry("en", "English", "Noun", senses))
    }

    @Test
    fun anEnglishPackAnswersAnEnglishBookWithoutAsking() = runTest {
        val remote = Remote()
        val repository = LookupRepository(remote, Offline(english("serendipity" to listOf(sense("luck")))))
        val r = repository.dictionary("Serendipity", "en")!!
        assertEquals("serendipity", r.word)
        assertEquals("luck", r.sections.single().blocks.single().senses.single().text.text)
        assertEquals("https://en.wiktionary.org/wiki/serendipity#English", r.url)
        assertEquals(emptyList<String>(), remote.asked)
    }

    @Test
    fun aFormOfFindsItsWordInThePack() = runTest {
        val offline = Offline(english("walked" to listOf(sense("simple past of walk", formOf = "walk")), "walk" to listOf(sense("to move on foot"))))
        val r = LookupRepository(Remote(), offline).dictionary("walked", "en")!!
        assertEquals(listOf("walked", "walk"), r.sections.single().blocks.map { it.headword })
    }

    @Test
    fun aFrenchBookAsksOnlineWhenThePackHasNoFrench() = runTest {
        val remote = Remote()
        val repository = LookupRepository(remote, Offline(english("chat" to listOf(sense("informal conversation")))))
        val r = repository.dictionary("chat", "fr")!!
        assertEquals("French", r.sections.first().language)
        assertEquals(listOf(Urls.definition("chat").toString()), remote.asked)
    }

    @Test
    fun withOnlineOffNothingIsSent() = runTest {
        val remote = Remote()
        val repository = LookupRepository(remote, Offline(english("chat" to listOf(sense("informal conversation")))), online = { false })
        val r = repository.dictionary("chat", "fr")!!
        assertEquals(listOf("English"), r.sections.map { it.language })
        assertNull(repository.wikipedia("chat", "fr"))
        assertEquals(false, repository.wikipediaAllowed())
        assertEquals(emptyList<String>(), remote.asked)
    }

    @Test
    fun offlineThePacksAnswerIsShownButAskedAgainLater() = runTest {
        val remote = Remote().apply { offline = true }
        val repository = LookupRepository(remote, Offline(english("chat" to listOf(sense("informal conversation")))))
        assertEquals("English", repository.dictionary("chat", "fr")!!.sections.single().language)
        val before = remote.asked.size
        remote.offline = false
        assertEquals("French", repository.dictionary("chat", "fr")!!.sections.first().language)
        assertTrue(remote.asked.size > before)
    }

    @Test
    fun aGlossaryAloneAnswers() = runTest {
        val entry = GlossaryEntry("French-English", "chat", AnnotatedString("cat"))
        val repository = LookupRepository(Remote(), Offline(glossary = mapOf("chat" to entry)), online = { false })
        val r = repository.dictionary("Chat", "fr")!!
        assertEquals(emptyList<LanguageSection>(), r.sections)
        assertNull(r.url)
        assertEquals(listOf(entry), r.glossaries)
        assertEquals("chat", r.word)
    }

    @Test
    fun aGlossaryIsAddedToWiktionarysAnswerAndKeepsItOffline() = runTest {
        val entry = GlossaryEntry("French-English", "chat", AnnotatedString("cat"))
        val remote = Remote()
        val repository = LookupRepository(remote, Offline(glossary = mapOf("chat" to entry)))
        val online = repository.dictionary("chat", "fr")!!
        assertEquals("French", online.sections.first().language)
        assertEquals(listOf(entry), online.glossaries)

        val offlineRemote = Remote().apply { offline = true }
        val offline = LookupRepository(offlineRemote, Offline(glossary = mapOf("chat" to entry))).dictionary("chat", "fr")!!
        assertEquals(emptyList<LanguageSection>(), offline.sections)
        assertEquals(listOf(entry), offline.glossaries)
    }

    @Test(expected = IOException::class)
    fun offlineWithNothingOnThePhoneFails() = runTest {
        LookupRepository(Remote().apply { offline = true }, Offline()).dictionary("chat", "fr")
    }

    @Test
    fun linesKeepAGlossarysLayout() {
        assertEquals(
            "/ʃa/\nnoun\n• cat\n• tomcat",
            HtmlText.toLines("<div>/<font>ʃa</font>/<br>\n<font>noun</font><br><ol><li><div>cat</div></li><li><div>tomcat</div></li></ol></div>").text,
        )
        assertEquals("one two", HtmlText.toAnnotated("<p>one</p><p>two</p>").text)
    }
}
