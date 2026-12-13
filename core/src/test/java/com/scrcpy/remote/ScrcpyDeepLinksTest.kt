package com.scrcpy.remote

import com.scrcpy.remote.scrcpy.DirectBridgeProtocol
import com.scrcpy.remote.scrcpy.ScrcpyDeepLinks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScrcpyDeepLinksTest {
    @Test
    fun parsesAdbAndDirectLinksWithTheirOwnDefaultPorts() {
        val adb = requireNotNull(ScrcpyDeepLinks.parse("scrcpy://connect?host=192.168.0.10"))
        assertEquals("192.168.0.10", adb.host)
        assertEquals(ScrcpyDeepLinks.DEFAULT_ADB_PORT, adb.port)
        assertFalse(adb.direct)

        val direct = requireNotNull(ScrcpyDeepLinks.parse("scrcpy://direct?host=192.168.0.20"))
        assertEquals(DirectBridgeProtocol.DEFAULT_PORT, direct.port)
        assertTrue(direct.direct)
    }

    @Test
    fun parsesAuthorityHostsAndStrictlyRejectsMalformedQueries() {
        val endpoint = requireNotNull(ScrcpyDeepLinks.parse("scrcpy://[::1]:40123"))
        assertEquals("::1", endpoint.host)
        assertEquals(40123, endpoint.port)

        assertNull(ScrcpyDeepLinks.parse("scrcpy://connect?host=phone&host=other"))
        assertNull(ScrcpyDeepLinks.parse("scrcpy://connect?host=phone&port=70000"))
        assertNull(ScrcpyDeepLinks.parse("scrcpy://connect?host=%FF"))
        assertNull(ScrcpyDeepLinks.parse("https://connect?host=phone"))
    }
}
