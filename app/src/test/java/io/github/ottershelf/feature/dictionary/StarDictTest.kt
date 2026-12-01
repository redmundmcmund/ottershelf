package io.github.ottershelf.feature.dictionary

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.File

/** StarDict files to a glossary pack, and what Look up reads back from it. */
@RunWith(AndroidJUnit4::class)
class StarDictTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun install(files: Map<String, ByteArray>, meta: Map<String, String> = mapOf("lang" to "fra", "source" to "freedict:fra-eng")): Pack {
        val dir = temp.newFolder()
        files.forEach { (name, bytes) -> File(dir, name).writeBytes(bytes) }
        val set = StarDict.find(dir).single()
        val out = File(temp.newFolder("pack"), Packs.FILE)
        StarDict.convert(set, out, meta)
        val info = Packs.describe(out.parentFile!!, Packs.readMeta(out)!!)
        return Pack(info, out)
    }

    @Test
    fun wordsSharedEntriesAndSynonymsAreFound() {
        val pack = install(
            DictionaryFixtures.starDict(
                entries = listOf(
                    "chat" to "<div>/<font color=\"gray\">ʃa</font>/<br>\n<font color=\"green\">noun</font><br><ol><li><div>cat</div></li><li><div>tomcat</div></li></ol></div>",
                    "maison" to "<b>house</b>, home",
                ),
                shared = listOf("chatte" to "chat"),
                synonyms = listOf("minou" to 0),
            ),
        )
        assertEquals("French-English Test", pack.info.name)
        assertEquals(DictionarySource.FreeDict, pack.info.source)
        assertEquals("freedict:fra-eng", pack.info.key)
        assertEquals("fra", pack.info.language)
        assertEquals(3L, pack.info.entries)
        assertTrue(pack.info.license.contains("GPL"))

        val chat = pack.glossary(listOf("Chat", "chat")).single()
        assertEquals("chat", chat.headword)
        assertEquals("/ʃa/\nnoun\n• cat\n• tomcat", chat.text.text)
        assertEquals("French-English Test", chat.dictionary)

        // Another word with the same entry, and a .syn word, find it too.
        assertEquals("cat", pack.glossary(listOf("chatte")).single().text.text.lines()[2].removePrefix("• "))
        assertEquals("chat", pack.glossary(listOf("MINOU")).single().headword)

        // The first word it has: "maisons" isn't there, "maison" is.
        assertEquals("house, home", pack.glossary(listOf("maisons", "maison")).single().text.text)
        assertEquals(emptyList<Any>(), pack.glossary(listOf("chien")))
        pack.close()
        assertEquals(emptyList<Any>(), pack.glossary(listOf("chat")))
    }

    @Test
    fun uncompressedFilesAndPlainText() {
        val pack = install(
            DictionaryFixtures.starDict(entries = listOf("a<b" to "first line\nsecond & <third>"), type = "m", gzipped = false),
            mapOf("lang" to "", "source" to "import"),
        )
        assertEquals(DictionarySource.Imported, pack.info.source)
        assertEquals(null, pack.info.key)
        assertEquals("first line\nsecond & <third>", pack.glossary(listOf("A<B")).single().text.text)
    }

    @Test
    fun entryFieldsByType() {
        // sametypesequence "tm": a phonetic field, then the text running to the end.
        assertEquals("/kæt/<br>a cat", StarDict.html("kæt\u0000a cat".toByteArray(), "tm"))
        // Each field typed: a sound (W, sized) is left out, XDXF loses its repeated headword.
        val sound = byteArrayOf('W'.code.toByte(), 0, 0, 0, 2, 9, 9)
        val xdxf = "x<k>cat</k>\n<dtrn>chat</dtrn>\u0000".toByteArray()
        assertEquals("<br><dtrn>chat</dtrn>", StarDict.html(sound + xdxf, null))
    }

    @Test(expected = StarDict.NotADictionary::class)
    fun aFileThatIsNotAnIfoIsRefused() {
        val files = DictionaryFixtures.starDict(entries = listOf("a" to "b")).toMutableMap()
        files["test.ifo"] = "hello".toByteArray()
        install(files)
    }
}
