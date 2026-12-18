package com.cmhr.box.engine.v2rayng

import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Stage on the target filesystem so a failed download never truncates the active rules. */
internal fun installGeoFile(target: File, download: (File) -> Boolean): Boolean {
    return try {
        val temp = File.createTempFile("geo-", ".tmp", target.parentFile)
        try {
            if (!download(temp) || !validGeoList(temp)) return false
            // Android's rename replaces an existing destination atomically, unlike Windows.
            if (File.separatorChar == '\\' || android.os.Build.VERSION.SDK_INT >= 26) {
                Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                true
            } else {
                temp.renameTo(target)
            }
        } finally {
            temp.delete()
        }
    } catch (_: Exception) {
        false
    }
}

// GeoIPList and GeoSiteList are both repeated length-delimited field 1. Reject HTML,
// empty responses and truncated entries before replacing a working file.
private fun validGeoList(file: File): Boolean = RandomAccessFile(file, "r").use { data ->
    val end = data.length()
    if (end == 0L) return false
    while (data.filePointer < end) {
        if (data.read() != 0x0a) return false
        var size = 0L
        var shift = 0
        do {
            val b = data.read()
            if (b < 0 || shift > 28) return false
            size = size or ((b and 127).toLong() shl shift)
            shift += 7
        } while (b >= 128)
        if (size == 0L || size > end - data.filePointer) return false
        data.seek(data.filePointer + size)
    }
    true
}
