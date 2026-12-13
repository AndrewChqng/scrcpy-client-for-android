package com.scrcpy.remote

import com.scrcpy.remote.scrcpy.DisplayResize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DisplayResizeTest {
    @Test
    fun parsesPhysicalSize() {
        assertEquals(1080 to 2400, DisplayResize.parsePhysicalSize("Physical size: 1080x2400\nOverride size: 1080x1080"))
        assertNull(DisplayResize.parsePhysicalSize("nothing"))
    }

    @Test
    fun resolvesAspectSpecs() {
        assertEquals("1080x1080", DisplayResize.resolve("1:1", 1080 to 2400))
        assertEquals("1080x1440", DisplayResize.resolve("3:4", 1080 to 2400))
        assertEquals("500x500", DisplayResize.resolve("500x500", null))
        assertNull(DisplayResize.resolve("1:1", null))
    }
}
