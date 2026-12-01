package io.github.ottershelf.feature.dictionary

import org.tukaani.xz.XZInputStream
import java.io.BufferedInputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream

/**
 * Unpacks dictionary downloads and imports: tar (plain, gzip or xz, as FreeDict and most StarDict
 * sites ship them) and zip. Every file lands directly in the destination folder under its own base
 * name (the archive's folders are dropped, so no path in it can point outside), and only the files
 * [wanted] accepts are written. [limit] bounds what is written in all, against archive bombs.
 */
internal object Archives {

    class UnsupportedArchive(message: String) : IOException(message)

    enum class Kind { Gzip, Xz, Zip, Bzip2, Rar, SevenZip, Other }

    /** What [file] is, from its first bytes. */
    fun kind(file: File): Kind {
        val head = ByteArray(6)
        val n = file.inputStream().use { it.readNBytesCompat(head) }
        fun starts(vararg bytes: Int) = n >= bytes.size && bytes.indices.all { head[it].toInt() and 0xFF == bytes[it] }
        return when {
            starts(0x1F, 0x8B) -> Kind.Gzip
            starts(0xFD, 0x37, 0x7A, 0x58, 0x5A, 0x00) -> Kind.Xz
            starts(0x50, 0x4B, 0x03, 0x04) -> Kind.Zip
            starts(0x42, 0x5A, 0x68) -> Kind.Bzip2
            starts(0x52, 0x61, 0x72, 0x21) -> Kind.Rar
            starts(0x37, 0x7A, 0xBC, 0xAF, 0x27, 0x1C) -> Kind.SevenZip
            else -> Kind.Other
        }
    }

    /** Whether [file] is a tar archive (the `ustar` magic, or a plausible old-style header). */
    fun isTar(file: File): Boolean {
        if (file.length() < BLOCK) return false
        val header = ByteArray(BLOCK)
        file.inputStream().use { it.readNBytesCompat(header) }
        return isTarHeader(header)
    }

    /**
     * Unpacks [archive] into [dest] when it is an archive: a `.tar.gz`/`.tgz`, `.tar.xz`, `.tar` or
     * `.zip`. Returns false (and writes nothing) for a file that isn't one, such as a lone gzipped
     * `.dict.dz` or `.idx.gz`. Throws [UnsupportedArchive] for bzip2, rar and 7z.
     */
    fun extract(archive: File, dest: File, limit: Long, wanted: (String) -> Boolean): Boolean {
        when (kind(archive)) {
            Kind.Zip -> {
                ZipInputStream(BufferedInputStream(archive.inputStream())).use { unzip(it, dest, limit, wanted) }
                return true
            }
            Kind.Gzip -> {
                if (!startsWithTar { GZIPInputStream(archive.inputStream(), BUFFER) }) return false
                GZIPInputStream(BufferedInputStream(archive.inputStream()), BUFFER).use { untar(it, dest, limit, wanted) }
                return true
            }
            Kind.Xz -> {
                XZInputStream(BufferedInputStream(archive.inputStream())).use { untar(it, dest, limit, wanted) }
                return true
            }
            Kind.Bzip2, Kind.Rar, Kind.SevenZip -> throw UnsupportedArchive("Can't open this kind of archive")
            Kind.Other -> {
                if (!isTar(archive)) return false
                BufferedInputStream(archive.inputStream()).use { untar(it, dest, limit, wanted) }
                return true
            }
        }
    }

    private fun startsWithTar(open: () -> InputStream): Boolean = runCatching {
        open().use { s ->
            val header = ByteArray(BLOCK)
            s.readNBytesCompat(header) == BLOCK && isTarHeader(header)
        }
    }.getOrDefault(false)

    private fun isTarHeader(header: ByteArray): Boolean {
        if (String(header, 257, 5, Charsets.US_ASCII) == "ustar") return true
        // An old (v7) tar: a name, and a checksum that adds up.
        val stored = octal(header, 148, 8) ?: return false
        var sum = 0L
        for (i in 0 until BLOCK) sum += if (i in 148 until 156) 32 else header[i].toInt() and 0xFF
        return header[0].toInt() != 0 && stored == sum
    }

    /** Reads a tar stream: regular files only, GNU long names and pax `path` records followed. */
    fun untar(input: InputStream, dest: File, limit: Long, wanted: (String) -> Boolean) {
        dest.mkdirs()
        var written = 0L
        var longName: String? = null
        val header = ByteArray(BLOCK)
        while (true) {
            if (input.readNBytesCompat(header) < BLOCK) return
            if (header.all { it.toInt() == 0 }) return
            val size = octal(header, 124, 12) ?: throw IOException("Bad tar header")
            val type = header[156].toInt().toChar()
            val name = longName ?: run {
                val base = cString(header, 0, 100)
                val prefix = if (String(header, 257, 5, Charsets.US_ASCII) == "ustar") cString(header, 345, 155) else ""
                if (prefix.isEmpty()) base else "$prefix/$base"
            }
            longName = null
            val padded = (size + BLOCK - 1) / BLOCK * BLOCK
            when (type) {
                'L' -> {
                    longName = String(readFully(input, size), Charsets.UTF_8).trimEnd('\u0000')
                    skip(input, padded - size)
                }
                'x' -> {
                    longName = paxPath(String(readFully(input, size), Charsets.UTF_8))
                    skip(input, padded - size)
                }
                '0', '\u0000', '7' -> {
                    val base = baseName(name)
                    if (base.isNotEmpty() && wanted(base)) {
                        written += size
                        if (written > limit) throw IOException("Archive too large")
                        File(dest, base).outputStream().use { out -> copy(input, out, size) }
                        skip(input, padded - size)
                    } else {
                        skip(input, padded)
                    }
                }
                else -> skip(input, padded)
            }
        }
    }

    private fun unzip(zip: ZipInputStream, dest: File, limit: Long, wanted: (String) -> Boolean) {
        dest.mkdirs()
        var written = 0L
        val buffer = ByteArray(BUFFER)
        while (true) {
            val entry = zip.nextEntry ?: return
            val base = baseName(entry.name)
            if (entry.isDirectory || base.isEmpty() || !wanted(base)) continue
            File(dest, base).outputStream().use { out ->
                while (true) {
                    val n = zip.read(buffer)
                    if (n < 0) break
                    written += n
                    if (written > limit) throw IOException("Archive too large")
                    out.write(buffer, 0, n)
                }
            }
        }
    }

    /** The last part of an archive path: never `.`, `..` or empty. */
    fun baseName(path: String): String {
        val base = path.replace('\\', '/').trimEnd('/').substringAfterLast('/')
        return if (base == "." || base == "..") "" else base
    }

    private fun paxPath(records: String): String? =
        records.lineSequence().mapNotNull { line ->
            val record = line.substringAfter(' ', "")
            if (record.startsWith("path=")) record.removePrefix("path=") else null
        }.firstOrNull()

    private fun cString(bytes: ByteArray, offset: Int, length: Int): String {
        var end = offset
        while (end < offset + length && bytes[end].toInt() != 0) end++
        return String(bytes, offset, end - offset, Charsets.UTF_8)
    }

    private fun octal(bytes: ByteArray, offset: Int, length: Int): Long? {
        // GNU base-256 for sizes past 8 GB.
        if (bytes[offset].toInt() and 0x80 != 0) {
            var v = 0L
            for (i in offset + 1 until offset + length) v = (v shl 8) or (bytes[i].toLong() and 0xFF)
            return v
        }
        val s = cString(bytes, offset, length).trim()
        if (s.isEmpty()) return 0
        return s.toLongOrNull(8)
    }

    private fun readFully(input: InputStream, size: Long): ByteArray {
        if (size > MAX_HEADER_RECORD) throw IOException("Bad tar header")
        val bytes = ByteArray(size.toInt())
        if (input.readNBytesCompat(bytes) < bytes.size) throw EOFException()
        return bytes
    }

    private fun copy(input: InputStream, out: java.io.OutputStream, size: Long) {
        val buffer = ByteArray(BUFFER)
        var left = size
        while (left > 0) {
            val n = input.read(buffer, 0, minOf(buffer.size.toLong(), left).toInt())
            if (n < 0) throw EOFException()
            out.write(buffer, 0, n)
            left -= n
        }
    }

    private fun skip(input: InputStream, count: Long) {
        var left = count
        val buffer = ByteArray(BUFFER)
        while (left > 0) {
            val n = input.read(buffer, 0, minOf(buffer.size.toLong(), left).toInt())
            if (n < 0) throw EOFException()
            left -= n
        }
    }

    private const val BLOCK = 512
    private const val BUFFER = 64 * 1024
    private const val MAX_HEADER_RECORD = 1L shl 20
}

/** Fills [buffer] as far as the stream goes; the count read. */
internal fun InputStream.readNBytesCompat(buffer: ByteArray): Int {
    var total = 0
    while (total < buffer.size) {
        val n = read(buffer, total, buffer.size - total)
        if (n < 0) break
        total += n
    }
    return total
}
