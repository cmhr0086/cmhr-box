package com.cmhr.box.engine.v2rayng

import java.io.File
import java.io.InputStream
import java.net.Proxy
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

/** The mirror is reachable before the local proxy starts. Never follow redirects with these headers. */
internal fun downloadMirror(address: String, target: File): Boolean {
    val connection = URL(address).openConnection(Proxy.NO_PROXY) as HttpsURLConnection
    return try {
        connection.connectTimeout = 8000
        connection.readTimeout = 20000
        connection.instanceFollowRedirects = false
        connection.setRequestProperty("Accept-Encoding", "identity")
        if (connection.responseCode != 200) return false
        val digest = connection.getHeaderField("X-Checksum-Sha256") ?: return false
        connection.inputStream.use { copyVerifiedGeo(it, target, digest) }
    } finally {
        connection.disconnect()
    }
}

internal fun copyVerifiedGeo(input: InputStream, temp: File, expected: String): Boolean {
    if (!expected.matches(Regex("[a-fA-F0-9]{64}"))) return false
    val sha = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(64 * 1024)
    var total = 0L
    temp.outputStream().use { output ->
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            total += n
            if (total > 150L * 1024 * 1024) return false
            sha.update(buffer, 0, n)
            output.write(buffer, 0, n)
        }
    }
    return total > 0 && sha.digest().contentEquals(expected.chunked(2).map { it.toInt(16).toByte() }.toByteArray())
}
