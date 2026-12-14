package com.scrcpy.remote.wear

import com.scrcpy.remote.data.PlaybackSyncMode
import com.scrcpy.remote.data.SettingsValidation
import com.scrcpy.remote.scrcpy.VideoCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WearStreamConfigTest {

    @Test fun streamConfigOptionsCycleInOrder() {
        var config = WearStreamConfig()
        assertEquals(720, config.maxSize)
        config = config.nextResolution()
        assertEquals(960, config.maxSize)

        assertEquals(2000, config.bitRateKbps)
        config = config.nextBitrate()
        assertEquals(4000, config.bitRateKbps)

        assertEquals(30, config.maxFps)
        config = config.nextFps()
        assertEquals(45, config.maxFps)

        assertEquals(VideoCodec.H264, config.videoCodec)
        config = config.nextCodec()
        assertEquals(VideoCodec.H265, config.videoCodec)
        config = config.nextCodec()
        assertEquals(VideoCodec.VP9, config.videoCodec)
        config = config.nextCodec()
        assertEquals(VideoCodec.AV1, config.videoCodec)
        config = config.nextCodec()
        assertEquals(VideoCodec.H264, config.videoCodec)
    }

    @Test fun subOneMegabitBitrateIsAllowedAndFormatted() {
        val low = WearStreamConfig(bitRateKbps = 500)
        val settings = WearMirrorDefaults.toMirrorSettings(low)
        assertTrue(SettingsValidation.settingsErrors(settings).isEmpty())
        assertEquals(500_000, WearMirrorDefaults.toScrcpyOptions(low).videoBitRate)
        assertEquals("500 kbps", WearStreamConfig.formatBitrateKbps(500))
        assertEquals("1.5 Mbps", WearStreamConfig.formatBitrateKbps(1500))
        assertEquals("2 Mbps", WearStreamConfig.formatBitrateKbps(2000))
    }

    @Test fun displayModesCycleAndMapToPhysicalResize() {
        assertEquals(WearDisplayMode.SQUARE, WearDisplayMode.NATIVE.next())
        assertEquals(WearDisplayMode.COMPACT, WearDisplayMode.SQUARE.next())
        assertEquals(WearDisplayMode.NATIVE, WearDisplayMode.COMPACT.next())

        val settings = WearMirrorDefaults.toMirrorSettings(
            WearStreamConfig(displayMode = WearDisplayMode.SQUARE),
        )
        assertNull(settings.virtualDisplay)
        assertEquals("1:1", WearDisplayMode.SQUARE.physicalResize)
        assertEquals("3:4", WearDisplayMode.COMPACT.physicalResize)
    }

    @Test fun allSliderStepsPassValidationWithoutAudio() {
        for (res in WearStreamConfig.RESOLUTION_SLIDER_STEPS) {
            val cfg = WearStreamConfig(maxSize = res)
            assertFalse(WearMirrorDefaults.toMirrorSettings(cfg).audioEnabled)
            assertEquals(res, WearMirrorDefaults.toScrcpyOptions(cfg).maxSize)
        }
        for (kbps in WearStreamConfig.BITRATE_SLIDER_STEPS) {
            val cfg = WearStreamConfig(bitRateKbps = kbps)
            val s = WearMirrorDefaults.toMirrorSettings(cfg)
            assertFalse(s.audioEnabled)
            assertEquals(kbps * 1_000, WearMirrorDefaults.toScrcpyOptions(cfg).videoBitRate)
            assertTrue("$kbps failed", SettingsValidation.settingsErrors(s).isEmpty())
        }
        for (fps in WearStreamConfig.FPS_SLIDER_STEPS) {
            val cfg = WearStreamConfig(maxFps = fps)
            val s = WearMirrorDefaults.toMirrorSettings(cfg)
            assertFalse(s.audioEnabled)
            assertEquals(PlaybackSyncMode.LOW_LATENCY, s.syncMode)
            assertEquals(fps, WearMirrorDefaults.toScrcpyOptions(cfg).maxFps)
        }
    }

    @Test fun bluetoothPresetDisablesClipboardAndAddsLowLatencyCodecOptions() {
        val base = WearMirrorDefaults.toScrcpyOptions(WearStreamConfig())
        assertTrue(base.toServerArgs().contains("clipboard_autosync=false"))
        assertNull(base.videoCodecOptions)

        val bt = WearStreamConfig().withBluetoothPreset(VideoCodec.H265)
        assertEquals(480, bt.maxSize)
        assertEquals(600, bt.bitRateKbps)
        assertEquals(20, bt.maxFps)
        assertEquals(VideoCodec.H265, bt.videoCodec)
        assertTrue(bt.lowBandwidthMode)
        assertTrue(bt.summary.endsWith("· BT"))

        val args = WearMirrorDefaults.toScrcpyOptions(bt).toServerArgs()
        assertTrue(args.contains("clipboard_autosync=false"))
        assertTrue(args.contains("video_codec_options=${WearStreamConfig.BLUETOOTH_CODEC_OPTIONS}"))
    }

    @Test
    fun jsonRoundTripsAndRejectsGarbage() {
        val cfg = WearStreamConfig().withBluetoothPreset(com.scrcpy.remote.scrcpy.VideoCodec.H265)
        assertEquals(cfg, parseWearStreamConfig(cfg.toJson()))
        assertEquals(null, parseWearStreamConfig("not json"))
    }
}
