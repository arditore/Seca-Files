package com.seca.core.files.archive

import com.seca.core.files.model.ContentProblem
import java.io.EOFException
import java.io.FilterInputStream
import java.io.InputStream

/**
 * A reader for the TAR format, as GNU tar, BSD tar and Python write it: POSIX ustar, with the GNU
 * long names and the pax headers that carry names and sizes too long for the classic header.
 *
 * Android has no TAR decoder, and the libraries that do bring a lot more than this needs; this
 * one reads entries in order, which is all listing and extracting ask for.
 */
internal class TarReader(private val input: InputStream) {

    enum class Type { File, Directory, Other }

    class Header(val path: String, val size: Long, val modified: Long, val type: Type)

    private val block = ByteArray(BLOCK)

    /** What is left of the current entry's data, padding included, for [skip] and [next]. */
    private var pending = 0L

    /** The next entry, or null at the end of the archive. */
    fun next(): Header? {
        drain(pending)
        pending = 0
        var longName: String? = null
        var paxPath: String? = null
        var paxSize: Long? = null
        while (true) {
            if (!readBlock()) return null
            if (block.all { it == 0.toByte() }) return null
            if (!checksumMatches()) throw ArchiveException(ContentProblem.Damaged)
            val flag = block[156].toInt().toChar()
            val own = number(124, 12)
            val ownPadded = padded(own)
            when (flag) {
                'L' -> {
                    longName = String(readBytes(own), Charsets.UTF_8).trimEnd('\u0000')
                    drain(ownPadded - own)
                    continue
                }
                'x' -> {
                    val pax = parsePax(String(readBytes(own), Charsets.UTF_8))
                    drain(ownPadded - own)
                    paxPath = pax["path"]
                    paxSize = pax["size"]?.toLongOrNull()
                    continue
                }
                'g' -> {
                    drain(ownPadded)
                    continue
                }
            }
            val size = paxSize ?: own
            val span = padded(size)
            val name = paxPath ?: longName ?: classicName()
            val type = when (flag) {
                '0', '\u0000', '7' -> if (name.endsWith('/')) Type.Directory else Type.File
                '5' -> Type.Directory
                // Links, devices, fifos: described in the list but never created.
                else -> Type.Other
            }
            pending = span
            return Header(name, if (type == Type.File) size else 0L, number(136, 12) * 1000, type)
        }
    }

    /** The content of [header], which must be the entry [next] just returned; read it before calling [next] again. */
    fun content(header: Header): InputStream {
        val length = header.size
        val padding = pending - length
        pending = 0
        return object : FilterInputStream(input) {
            var left = length

            override fun read(): Int {
                if (left <= 0) return -1
                val b = super.read()
                if (b >= 0) left--
                if (left == 0L) drain(padding)
                return b
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (left <= 0) return -1
                val n = super.read(b, off, minOf(len.toLong(), left).toInt())
                if (n < 0) throw EOFException()
                left -= n
                if (left == 0L) drain(padding)
                return n
            }

            // Closing an entry must not close the archive.
            override fun close() = Unit
        }
    }

    fun skip(@Suppress("UNUSED_PARAMETER") header: Header) {
        drain(pending)
        pending = 0
    }

    private fun padded(size: Long): Long = (size + BLOCK - 1) / BLOCK * BLOCK

    private fun classicName(): String {
        val name = text(0, 100)
        val magic = text(257, 6)
        val prefix = if (magic.startsWith("ustar")) text(345, 155) else ""
        return if (prefix.isEmpty()) name else "$prefix/$name"
    }

    private fun text(offset: Int, length: Int): String {
        var end = offset
        while (end < offset + length && block[end] != 0.toByte()) end++
        return String(block, offset, end - offset, Charsets.UTF_8)
    }

    /** An octal field, or a base-256 one for sizes past 8 GiB as GNU tar writes them. */
    private fun number(offset: Int, length: Int): Long {
        if (block[offset].toInt() and 0x80 != 0) {
            var value = 0L
            for (i in offset + 1 until offset + length) value = (value shl 8) or (block[i].toLong() and 0xff)
            return value
        }
        return text(offset, length).trim().takeIf { it.isNotEmpty() }?.toLongOrNull(8) ?: 0L
    }

    private fun checksumMatches(): Boolean {
        val stored = text(148, 8).trim().toLongOrNull(8) ?: return false
        var sum = 0L
        for (i in 0 until BLOCK) sum += if (i in 148 until 156) 32 else block[i].toLong() and 0xff
        return sum == stored
    }

    private fun parsePax(text: String): Map<String, String> {
        // Each record is "<length> <key>=<value>\n".
        val values = HashMap<String, String>()
        for (line in text.split('\n')) {
            val record = line.substringAfter(' ', "")
            val key = record.substringBefore('=', "")
            if (key.isNotEmpty()) values[key] = record.substringAfter('=')
        }
        return values
    }

    private fun readBlock(): Boolean {
        var read = 0
        while (read < BLOCK) {
            val n = input.read(block, read, BLOCK - read)
            if (n < 0) {
                if (read == 0) return false
                throw ArchiveException(ContentProblem.Damaged)
            }
            read += n
        }
        return true
    }

    private fun readBytes(length: Long): ByteArray {
        if (length > MAX_HEADER_DATA) throw ArchiveException(ContentProblem.Damaged)
        val bytes = ByteArray(length.toInt())
        var read = 0
        while (read < bytes.size) {
            val n = input.read(bytes, read, bytes.size - read)
            if (n < 0) throw ArchiveException(ContentProblem.Damaged)
            read += n
        }
        return bytes
    }

    private fun drain(length: Long) {
        var left = length
        val scratch = ByteArray(8192)
        while (left > 0) {
            val n = input.read(scratch, 0, minOf(left, scratch.size.toLong()).toInt())
            if (n < 0) throw ArchiveException(ContentProblem.Damaged)
            left -= n
        }
    }

    private companion object {
        const val BLOCK = 512

        /** A long name or a pax header is text; anything past this is a damaged or hostile archive. */
        const val MAX_HEADER_DATA = 1L shl 20
    }
}
