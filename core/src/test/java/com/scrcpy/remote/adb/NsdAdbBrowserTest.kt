package com.scrcpy.remote.adb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NsdAdbBrowserTest {

    @Test fun deduplicatesSameEndpointAcrossServiceRenames() {
        val registry = AdbServiceRegistry()
        registry.upsert("adb-old", "192.168.1.42", 40123, AdbServiceKind.CONNECT)
        val updated = registry.upsert("adb-new", "192.168.1.42", 40123, AdbServiceKind.CONNECT)

        assertEquals(
            listOf(LanAdbService("adb-new", "192.168.1.42", 40123, AdbServiceKind.CONNECT)),
            updated,
        )
    }

    @Test fun keepsConnectAndPairingSeparateAtSameHostDifferentPorts() {
        val registry = AdbServiceRegistry()
        registry.upsert("adb-connect", "192.168.1.42", 40123, AdbServiceKind.CONNECT)
        val both = registry.upsert("adb-pair", "192.168.1.42", 37111, AdbServiceKind.PAIRING)

        assertEquals(2, both?.size)
        assertEquals(AdbServiceKind.CONNECT, both?.get(0)?.kind)
        assertEquals(AdbServiceKind.PAIRING, both?.get(1)?.kind)
    }

    @Test fun rejectsInvalidOrLoopbackEndpoints() {
        val registry = AdbServiceRegistry()
        assertNull(registry.upsert("bad-loopback", "127.0.0.1", 5555, AdbServiceKind.CONNECT))
        assertNull(registry.upsert("bad-port", "192.168.1.42", 0, AdbServiceKind.CONNECT))
        assertNull(registry.upsert("bad-host", "", 5555, AdbServiceKind.CONNECT))
    }

    @Test fun removeDropsMatchingServiceAndKind() {
        val registry = AdbServiceRegistry()
        registry.upsert("adb-1", "192.168.1.42", 40123, AdbServiceKind.CONNECT)
        registry.upsert("adb-1", "192.168.1.42", 37111, AdbServiceKind.PAIRING)

        val remaining = registry.remove("adb-1", AdbServiceKind.PAIRING)
        assertEquals(
            listOf(LanAdbService("adb-1", "192.168.1.42", 40123, AdbServiceKind.CONNECT)),
            remaining,
        )
    }
}
