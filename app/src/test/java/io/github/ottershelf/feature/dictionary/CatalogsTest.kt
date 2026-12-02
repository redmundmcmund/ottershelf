package io.github.ottershelf.feature.dictionary

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

/** Reading the Wiktionary index and FreeDict's database; only https download hosts are kept. */
class CatalogsTest {

    @Test
    fun wiktionaryIndex() {
        val body = """
            {"format": 1, "packs": [
              {"code": "fr", "language": "French", "url": "https://github.com/redmundmcmund/ottershelf/releases/download/dictionaries/wiktionary-fr.sqlite.gz",
               "size": 31000000, "entries": 400000, "sha256": "ABCDEF", "version": "2026-12-01"},
              {"code": "de", "language": "German", "url": "http://github.com/x/wiktionary-de.sqlite.gz", "size": 1, "sha256": "x"},
              {"code": "es", "language": "Spanish", "url": "https://evil.example/wiktionary-es.sqlite.gz", "size": 1, "sha256": "x"},
              {"code": "../x", "language": "Bad", "url": "https://github.com/x", "size": 1, "sha256": "x"},
              "nonsense"
            ]}
        """.trimIndent()
        val item = Catalogs.wiktionary(body).single()
        assertEquals("wiktionary:fr", item.key)
        assertEquals("fr", item.from)
        assertEquals(null, item.to)
        assertEquals(31_000_000L, item.size)
        assertEquals(400_000L, item.entries)
        assertEquals("abcdef", item.checksum)
        assertEquals("SHA-256", item.algorithm)
        assertEquals("French", Catalogs.title(item, Locale.ENGLISH))
        assertEquals(emptyList<CatalogItem>(), Catalogs.wiktionary("""{"format": 2, "packs": []}"""))
        assertEquals(emptyList<CatalogItem>(), Catalogs.wiktionary("not json"))
    }

    @Test
    fun freedictDatabaseTakesTheStarDictRelease() {
        val checksum = "a".repeat(128)
        val body = """
            [
              {"name": "fra-eng", "headwords": "8505", "releases": [
                {"platform": "src", "URL": "https://download.freedict.org/dictionaries/fra-eng/0.4.1/freedict-fra-eng-0.4.1.src.tar.xz", "size": "214980", "checksum": "b"},
                {"platform": "stardict", "URL": "https://download.freedict.org/dictionaries/fra-eng/0.4.1/freedict-fra-eng-0.4.1.stardict.tar.xz", "size": "226632", "checksum": "$checksum", "version": "0.4.1"}
              ]},
              {"name": "deu-eng", "releases": [{"platform": "slob", "URL": "https://download.freedict.org/x.slob"}]},
              {"name": "kha-xyz", "releases": [{"platform": "stardict", "URL": "https://elsewhere.example/x.tar.xz", "size": "1", "checksum": "$checksum"}]},
              {"software": {"tools": {}}}
            ]
        """.trimIndent()
        val item = Catalogs.freedict(body).single()
        assertEquals("freedict:fra-eng", item.key)
        assertEquals("fra", item.from)
        assertEquals("eng", item.to)
        assertEquals(226_632L, item.size)
        assertEquals(8_505L, item.entries)
        assertEquals(checksum, item.checksum)
        assertEquals("SHA-512", item.algorithm)
        assertEquals("0.4.1", item.version)
        assertEquals("French → English", Catalogs.title(item, Locale.ENGLISH))
        assertEquals("français → anglais", Catalogs.title(item, Locale.FRENCH))
    }

    @Test
    fun theDownloadHosts() {
        assertEquals(true, DictionaryHttp.isAllowedHost("github.com"))
        assertEquals(true, DictionaryHttp.isAllowedHost("release-assets.githubusercontent.com"))
        assertEquals(true, DictionaryHttp.isAllowedHost("download.freedict.org"))
        assertEquals(false, DictionaryHttp.isAllowedHost("github.com.evil.example"))
        assertEquals(false, DictionaryHttp.isAllowedHost("notgithub.com"))
        assertEquals("wiktionary-fr", Dictionaries.folderName("wiktionary:fr"))
        assertEquals("freedict-fra-eng", Dictionaries.folderName("freedict:fra-eng"))
    }
}
