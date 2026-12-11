package com.seca.core.files.trash

import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/**
 * What the trash remembers about one item, written the way the freedesktop.org Trash
 * specification writes it, so the trash on a memory card can be read by a desktop file manager too:
 *
 * ```
 * [Trash Info]
 * Path=/storage/emulated/0/Download/r%C3%A9sum%C3%A9.pdf
 * DeletionDate=2026-12-11T09:41:07
 * X-Seca-DeletedAt=1797061267000
 * X-Seca-Size=48213
 * ```
 *
 * `Path` is percent-encoded and `DeletionDate` is local time without a zone, as the specification
 * asks. The two `X-Seca-` keys are ours: the exact moment, so "deleted 30 days ago" is not off by a
 * time zone, and the size, so a trashed folder of ten thousand photos does not have to be walked
 * again each time the trash is opened. A reader that does not know them skips them, as the
 * specification allows of unknown keys.
 */
data class TrashInfo(
    val originalPath: String,
    val deletedAt: Long,
    val size: Long?,
) {
    fun write(zone: ZoneId = ZoneId.systemDefault()): String = buildString {
        append("[Trash Info]\n")
        append("Path=").append(encodePath(originalPath)).append('\n')
        val local = LocalDateTime.ofInstant(Instant.ofEpochMilli(deletedAt), zone).truncatedTo(ChronoUnit.SECONDS)
        append("DeletionDate=").append(local.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME)).append('\n')
        append("X-Seca-DeletedAt=").append(deletedAt).append('\n')
        if (size != null) append("X-Seca-Size=").append(size).append('\n')
    }

    companion object {
        /** Reads one back, or null when it is not a trash info file or has no path. */
        fun parse(text: String, zone: ZoneId = ZoneId.systemDefault()): TrashInfo? {
            val lines = text.lineSequence().map { it.trimEnd('\r') }.toList()
            if (lines.none { it.trim() == "[Trash Info]" }) return null
            val values = lines.mapNotNull { line ->
                val eq = line.indexOf('=')
                if (eq <= 0) null else line.substring(0, eq).trim() to line.substring(eq + 1)
            }.toMap()
            val path = values["Path"]?.let(::decodePath)?.takeIf { it.isNotBlank() } ?: return null
            val exact = values["X-Seca-DeletedAt"]?.toLongOrNull()
            val local = values["DeletionDate"]?.let { date ->
                runCatching { LocalDateTime.parse(date).atZone(zone).toInstant().toEpochMilli() }.getOrNull()
            }
            return TrashInfo(path, exact ?: local ?: 0L, values["X-Seca-Size"]?.toLongOrNull())
        }

        /** Percent-encodes everything but the characters a URI path keeps as they are, and the slashes. */
        fun encodePath(path: String): String {
            val out = StringBuilder()
            for (byte in path.toByteArray(Charsets.UTF_8)) {
                val c = byte.toInt() and 0xFF
                if (c.toChar().let { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it in "-._~/" }) {
                    out.append(c.toChar())
                } else {
                    out.append('%').append(HEX[c shr 4]).append(HEX[c and 0x0F])
                }
            }
            return out.toString()
        }

        /** Undoes [encodePath]; a malformed escape is kept as it was written rather than guessed at. */
        fun decodePath(encoded: String): String {
            val bytes = ByteArrayOutputStream()
            var i = 0
            while (i < encoded.length) {
                val c = encoded[i]
                if (c == '%' && i + 2 < encoded.length) {
                    val value = encoded.substring(i + 1, i + 3).toIntOrNull(16)
                    if (value != null) {
                        bytes.write(value)
                        i += 3
                        continue
                    }
                }
                bytes.write(c.toString().toByteArray(Charsets.UTF_8))
                i++
            }
            return bytes.toString(Charsets.UTF_8.name())
        }

        private const val HEX = "0123456789ABCDEF"
    }
}
