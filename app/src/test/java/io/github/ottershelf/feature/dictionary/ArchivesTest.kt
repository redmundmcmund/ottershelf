package io.github.ottershelf.feature.dictionary

import io.github.ottershelf.feature.dictionary.DictionaryFixtures.gzip
import io.github.ottershelf.feature.dictionary.DictionaryFixtures.tar
import io.github.ottershelf.feature.dictionary.DictionaryFixtures.xz
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Unpacking downloads and imports: only the wanted files, under their base names, never outside. */
class ArchivesTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val files = mapOf(
        "fra-eng/fra-eng.ifo" to "ifo".toByteArray(),
        "fra-eng/fra-eng.dict.dz" to "dict".toByteArray(),
        "fra-eng/COPYING" to "licence".toByteArray(),
    )

    private fun write(name: String, bytes: ByteArray) = File(temp.root, name).apply { writeBytes(bytes) }

    private fun names(dir: File) = dir.list().orEmpty().sorted()

    @Test
    fun tarXzKeepsTheWantedFilesFlat() {
        val dest = temp.newFolder("out")
        assertTrue(Archives.extract(write("a.tar.xz", xz(tar(files))), dest, 1 shl 20, StarDict::isPart))
        assertEquals(listOf("fra-eng.dict.dz", "fra-eng.ifo"), names(dest))
        assertEquals("ifo", File(dest, "fra-eng.ifo").readText())
    }

    @Test
    fun tarGzAndPlainTarAndZip() {
        val gz = temp.newFolder("gz")
        assertTrue(Archives.extract(write("a.tgz", gzip(tar(files))), gz, 1 shl 20, StarDict::isPart))
        assertEquals(listOf("fra-eng.dict.dz", "fra-eng.ifo"), names(gz))

        val plain = temp.newFolder("tar")
        assertTrue(Archives.extract(write("a.tar", tar(files)), plain, 1 shl 20) { true })
        assertEquals(listOf("COPYING", "fra-eng.dict.dz", "fra-eng.ifo"), names(plain))

        val zipBytes = ByteArrayOutputStream().also { b ->
            ZipOutputStream(b).use { z ->
                for ((name, content) in files) {
                    z.putNextEntry(ZipEntry(name))
                    z.write(content)
                    z.closeEntry()
                }
            }
        }.toByteArray()
        val zip = temp.newFolder("zip")
        assertTrue(Archives.extract(write("a.zip", zipBytes), zip, 1 shl 20, StarDict::isPart))
        assertEquals(listOf("fra-eng.dict.dz", "fra-eng.ifo"), names(zip))
    }

    @Test
    fun aPathOutsideTheFolderLandsInsideIt() {
        val dest = temp.newFolder("out")
        val evil = mapOf("../../evil.ifo" to "x".toByteArray(), "/abs/path.idx" to "y".toByteArray())
        Archives.extract(write("evil.tar", tar(evil)), dest, 1 shl 20) { true }
        assertEquals(listOf("evil.ifo", "path.idx"), names(dest))
        assertFalse(File(temp.root, "evil.ifo").exists())
    }

    @Test
    fun aLoneGzippedFileIsNotAnArchive() {
        val dest = temp.newFolder("out")
        assertFalse(Archives.extract(write("x.dict.dz", gzip("just a dictionary".toByteArray())), dest, 1 shl 20) { true })
        assertEquals(emptyList<String>(), names(dest))
    }

    @Test(expected = Archives.UnsupportedArchive::class)
    fun bzip2IsRefused() {
        Archives.extract(write("x.tar.bz2", "BZh91AY&SY".toByteArray()), temp.newFolder("out"), 1 shl 20) { true }
    }

    @Test(expected = IOException::class)
    fun tooMuchIsRefused() {
        val big = mapOf("a.dict" to ByteArray(4096))
        Archives.extract(write("big.tar", tar(big)), temp.newFolder("out"), 1000) { true }
    }
}
