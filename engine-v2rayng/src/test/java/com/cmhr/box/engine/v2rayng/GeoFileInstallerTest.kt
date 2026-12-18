package com.cmhr.box.engine.v2rayng

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GeoFileInstallerTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun mirrorRequiresAnExactDigestBeforeReplacingLocalRules() {
        val target = temp.newFile("geosite.dat").apply { writeText("old") }
        val bytes = byteArrayOf(10, 3, 10, 1, 65)
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
        for (bad in listOf("", "garbage", "0".repeat(64))) {
            assertFalse(installGeoFile(target) { copyVerifiedGeo(bytes.inputStream(), it, bad) })
            assertEquals("old", target.readText())
        }
        assertTrue(installGeoFile(target) { copyVerifiedGeo(bytes.inputStream(), it, digest) })
        assertArrayEquals(bytes, target.readBytes())
    }

    @Test fun interruptedOrInvalidDownloadNeverReplacesOldRules() {
        val target = temp.newFile("geoip.dat").apply { writeText("old") }
        for (body in listOf("", "<html>error", "\n\u0004ab")) {
            assertFalse(installGeoFile(target) { it.writeText(body); true })
            assertEquals("old", target.readText())
        }
        assertFalse(installGeoFile(target) { throw java.io.IOException() })
        assertEquals("old", target.readText())
        val content = byteArrayOf(10, 3, 10, 1, 65, 10, 2, 10, 0)
        assertTrue(installGeoFile(target) { it.writeBytes(content); true })
        assertArrayEquals(content, target.readBytes())
        assertEquals(1, temp.root.listFiles()!!.size)
    }
}
