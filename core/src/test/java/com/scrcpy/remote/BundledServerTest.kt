package com.scrcpy.remote

import com.scrcpy.remote.scrcpy.ScrcpyServerVersion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile

/**
 * Verifies every bundled scrcpy server built from the `third_party/scrcpy` submodule.
 *
 * The server jar is built from `third_party/scrcpy/server` during Gradle build into
 * `build/generated/scrcpy-assets`, and its SHA-256 and size are recorded in generated metadata.
 * This test verifies that the generated asset matches the registered digest, size, and binary
 * protocol version ("5.2"), and rejects extra or obsolete server assets.
 */
class BundledServerTest {

    @Test fun everyBundledServerMatchesItsRegisteredDigestAndSize() {
        for (server in ScrcpyServerVersion.entries) {
            val bytes = File(ASSETS, server.assetName).readBytes()
            assertTrue("Bundled ${server.version} server should be non-empty", bytes.isNotEmpty())
            assertEquals("Bundled ${server.version} server size changed", server.size, bytes.size)
            assertEquals(
                "Bundled scrcpy server SHA-256 mismatch for v${server.version}",
                server.sha256,
                sha256(bytes),
            )
        }
    }

    @Test fun eachDeclaredVersionIsTheOneItsBinaryChecks() {
        // The version is sent on the server's own command line, and the server refuses a client
        // that sends any other: a registry entry pointing at the other jar fails every session with
        // nothing useful to show the user. Each binary inlines its version into that refusal.
        for (server in ScrcpyServerVersion.entries) {
            val dex = ZipFile(File(ASSETS, server.assetName)).use { zip ->
                zip.getInputStream(zip.getEntry("classes.dex")).use { it.readBytes() }
            }
            val checked = Regex("""The server version \(([0-9.]+)\) does not match the client""")
                .findAll(String(dex, Charsets.ISO_8859_1)).map { it.groupValues[1] }.toSet()
            assertEquals(server.assetName, setOf(server.version), checked)
        }
    }

    @Test fun theAssetsHoldExactlyTheRegisteredServers() {
        // A server left behind under an old name is dead weight in every APK, and one added without
        // an entry is a binary nothing verifies.
        val shipped = ASSETS.listFiles().orEmpty().map { it.name }.filter { it.startsWith("scrcpy-server") }.toSet()
        assertEquals(ScrcpyServerVersion.entries.map { it.assetName }.toSet(), shipped)
        val staticLegacy = File("src/main/assets").listFiles().orEmpty()
            .map { it.name }.filter { it.startsWith("scrcpy-server") }
        assertTrue("Static src/main/assets should not contain legacy scrcpy-server binaries: $staticLegacy", staticLegacy.isEmpty())
    }

    @Test fun eachServerHasItsOwnPathOnTheDevice() {
        // A device keeps a pushed server between sessions; its path names the exact version.
        val paths = ScrcpyServerVersion.entries.map { it.remotePath }
        assertEquals(paths.size, paths.toSet().size)
        for (server in ScrcpyServerVersion.entries) {
            assertTrue(server.remotePath, server.remotePath.startsWith("/data/local/tmp/"))
            assertTrue(server.remotePath, server.remotePath.contains(server.version))
        }
    }

    @Test fun theNewestServerIsTheDefault() {
        assertEquals(ScrcpyServerVersion.V5_0, ScrcpyServerVersion.DEFAULT)
        assertEquals(ScrcpyServerVersion.DEFAULT, ScrcpyServerVersion.of("4.1"))
        assertEquals(ScrcpyServerVersion.V5_0, ScrcpyServerVersion.of("5.0.1"))
        assertEquals(ScrcpyServerVersion.V5_0, ScrcpyServerVersion.of(ScrcpyServerVersion.DEFAULT.version))
        assertEquals(null, ScrcpyServerVersion.of("6.0"))
    }

    @Test fun legacyVersionLinksSelectThePatchUpgrade() {
        assertEquals(listOf(ScrcpyServerVersion.DEFAULT.version), ScrcpyServerVersion.entries.map { it.version })
        for (token in listOf("4.1", "5.0", "V4_1", "V5_0", "5.0.1", "5.1", "5.2", "V5_1", "V5_2")) {
            assertEquals(ScrcpyServerVersion.DEFAULT, ScrcpyServerVersion.of(token))
        }
        assertEquals(ScrcpyServerVersion.DEFAULT, ScrcpyServerVersion.of("5.0"))
        assertEquals(ScrcpyServerVersion.DEFAULT.version, ScrcpyServerVersion.V5_0.version)
        assertEquals("V5_0", ScrcpyServerVersion.V5_0.name)
    }

    private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private companion object {
        val ASSETS = File("build/generated/scrcpy-assets")
    }
}