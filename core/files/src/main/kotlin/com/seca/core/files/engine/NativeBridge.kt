package com.seca.core.files.engine

/**
 * The Rust engine in `rust/file_engine`, reached through JNI.
 *
 * It does the one job where native code pays: reading whole files to fingerprint them. The read
 * loop stays in native code, with positional reads and no copy into the Java heap per block, and
 * BLAKE3 uses the CPU's vector unit. Everything else stays in Kotlin.
 *
 * The library may be missing — a build without Rust, an ABI it was not built for, a unit test on
 * the JVM — and the app must work the same without it, more slowly: [available] says which.
 */
internal object NativeBridge {

    val available: Boolean = try {
        System.loadLibrary("file_engine")
        version().isNotEmpty()
    } catch (_: UnsatisfiedLinkError) {
        false
    } catch (_: SecurityException) {
        false
    }

    /** BLAKE3 of [length] bytes from [offset] of the open file [fd] (-1 for "to the end"); null when the read failed. */
    @JvmStatic
    external fun blake3Range(fd: Int, offset: Long, length: Long): ByteArray?

    /** BLAKE3 over the size, the first and the last [sample] bytes: a cheap first sort of likely duplicates. */
    @JvmStatic
    external fun blake3Sample(fd: Int, size: Long, sample: Long): ByteArray?

    @JvmStatic
    external fun version(): String
}
