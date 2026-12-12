package com.scrcpy.remote.adb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdbQrCodeTest {

    @Test fun parsesStandardWirelessDebuggingQr() {
        val parsed = AdbQrCode.parse("WIFI:T:ADB;S:studio-12345;P:abcdef;;")
        assertEquals(AdbQrPairing("studio-12345", "abcdef"), parsed)
    }

    @Test fun unescapesSpecialCharactersAndIgnoresExtraFields() {
        val parsed = AdbQrCode.parse("""WIFI:T:ADB;S:adb\-dev\:1\;x;P:pass\,word\\1;H:true;;""")
        assertEquals(AdbQrPairing("adb\\-dev:1;x", "pass,word\\1"), parsed)
    }

    @Test fun rejectsNonAdbOrIncompletePayloads() {
        assertNull(AdbQrCode.parse(null))
        assertNull(AdbQrCode.parse(""))
        assertNull(AdbQrCode.parse("WIFI:T:WPA;S:MyWifi;P:secret;;"))
        assertNull(AdbQrCode.parse("WIFI:T:ADB;S:;P:secret;;"))
        assertNull(AdbQrCode.parse("WIFI:T:ADB;S:studio-123;;"))
        assertNull(AdbQrCode.parse("scrcpy://connect?host=192.168.0.10"))
    }

    @Test fun generatesAndFormatsRoundTripWithEscaping() {
        val generated = AdbQrCode.generate()
        assertTrue(generated.serviceName.startsWith("scrcpy-"))
        assertEquals(generated, AdbQrCode.parse(AdbQrCode.format(generated)))

        val special = AdbQrPairing("dev:1;name,x", "p\\a:s;s,1")
        assertEquals(special, AdbQrCode.parse(AdbQrCode.format(special)))
    }
}
