package com.seca.core.files.engine

import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/**
 * Fingerprints a file's content: the duplicate finder compares them, and the details sheet shows
 * one so a download can be checked against the checksum its site publishes.
 *
 * Two implementations, chosen once: BLAKE3 in the Rust engine when the library loaded, and
 * SHA-256 from the platform otherwise. A comparison only ever uses one of them, so the two never
 * meet.
 */
interface ContentHasher {

    /** The algorithm's usual name, shown next to the value. */
    val algorithm: String

    /** The whole content of [file]. */
    @Throws(IOException::class)
    fun full(file: File): ByteArray

    /** The whole content behind [descriptor], for a document from another app. The caller closes it. */
    @Throws(IOException::class)
    fun full(descriptor: ParcelFileDescriptor): ByteArray

    /**
     * The size, the first [sample] and the last [sample] bytes. Two files that differ here
     * certainly differ; two that agree are worth reading in full. Reading 128 KiB instead of
     * gigabytes is what makes the duplicate finder quick on a phone full of videos.
     */
    @Throws(IOException::class)
    fun sample(file: File, size: Long, sample: Long): ByteArray

    companion object {
        /** BLAKE3 when the engine is there, SHA-256 when it is not. */
        val Default: ContentHasher by lazy { if (NativeBridge.available) NativeHasher else Sha256Hasher }

        /** The engine's version, or null when the app runs without it. */
        val engineVersion: String? get() = if (NativeBridge.available) NativeBridge.version() else null
    }
}

/** BLAKE3, read and hashed in Rust from a descriptor Kotlin opened. */
internal object NativeHasher : ContentHasher {

    override val algorithm = "BLAKE3"

    override fun full(file: File): ByteArray =
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { full(it) }

    override fun full(descriptor: ParcelFileDescriptor): ByteArray =
        NativeBridge.blake3Range(descriptor.fd, 0, -1) ?: throw IOException("Could not read the file")

    override fun sample(file: File, size: Long, sample: Long): ByteArray =
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use {
            NativeBridge.blake3Sample(it.fd, size, sample) ?: throw IOException("Could not read ${file.name}")
        }
}

/** SHA-256 from the platform: everywhere, and the checksum most download pages publish. */
object Sha256Hasher : ContentHasher {

    override val algorithm = "SHA-256"

    private const val BUFFER = 256 * 1024

    override fun full(file: File): ByteArray = FileInputStream(file).use(::digest)

    // The stream is not closed: closing it could close the descriptor, which belongs to the caller.
    override fun full(descriptor: ParcelFileDescriptor): ByteArray = digest(FileInputStream(descriptor.fileDescriptor))

    override fun sample(file: File, size: Long, sample: Long): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(size).array())
        RandomAccessFile(file, "r").use { raf ->
            val buffer = ByteArray(sample.coerceAtMost(size).toInt())
            raf.readFully(buffer)
            digest.update(buffer)
            if (size > sample) {
                val tail = ByteArray(sample.coerceAtMost(size - sample).toInt())
                raf.seek(size - tail.size)
                raf.readFully(tail)
                digest.update(tail)
            }
        }
        return digest.digest()
    }

    private fun digest(input: InputStream): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(BUFFER)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
        return digest.digest()
    }
}

/** Lower-case hexadecimal, as checksums are printed. */
fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it.toInt() and 0xff) }
