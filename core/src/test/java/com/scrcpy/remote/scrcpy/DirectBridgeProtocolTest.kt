package com.scrcpy.remote.scrcpy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DirectBridgeProtocolTest {

    @Test fun roundTripsVideoCommand() {
        val options = ScrcpyOptions(
            maxSize = 720,
            videoBitRate = 2_000_000,
            maxFps = 30,
            videoCodec = VideoCodec.H264,
            keepActive = true,
            videoCodecOptions = "bitrate-mode=2,i-frame-interval=10,max-bframes=0,low-latency=1,priority=0",
        )
        val line = DirectBridgeProtocol.formatVideoLine("abc12345", options)
        val parsed = DirectBridgeProtocol.parseLine(line)

        assertEquals(
            DirectBridgeCommand.Video(
                token = "abc12345",
                maxSize = 720,
                bitRate = 2_000_000,
                maxFps = 30,
                videoCodec = VideoCodec.H264,
                keepActive = true,
                videoCodecOptions = "bitrate-mode=2,i-frame-interval=10,max-bframes=0,low-latency=1,priority=0",
            ),
            parsed,
        )
    }

    @Test fun roundTripsControlCommand() {
        val line = DirectBridgeProtocol.formatControlLine("tok_99")
        assertEquals(DirectBridgeCommand.Control("tok_99"), DirectBridgeProtocol.parseLine(line))
    }

    @Test fun roundTripsNewDisplayAndWmSize() {
        val options = ScrcpyOptions(
            maxSize = 720,
            videoBitRate = 2_000_000,
            maxFps = 30,
            videoCodec = VideoCodec.H264,
            keepActive = true,
            newDisplay = "720x720/240",
        )
        val line = DirectBridgeProtocol.formatVideoLine("tok1234", options, wmSize = "1:1")
        assertEquals(
            DirectBridgeCommand.Video(
                token = "tok1234",
                maxSize = 720,
                bitRate = 2_000_000,
                maxFps = 30,
                videoCodec = VideoCodec.H264,
                keepActive = true,
                newDisplay = "720x720/240",
                wmSize = "1:1",
            ),
            DirectBridgeProtocol.parseLine(line),
        )
        assertEquals("3:4", (DirectBridgeProtocol.parseLine("VIDEO tok1234 wm_size=3:4") as DirectBridgeCommand.Video).wmSize)
    }

    @Test fun roundTripsProbeAndResponse() {
        assertEquals(DirectBridgeCommand.Probe, DirectBridgeProtocol.parseLine(DirectBridgeProtocol.formatProbeLine()))

        val response = ProbeResponse(
            model = "Pixel 9 Pro",
            width = 1440,
            height = 3168,
            codecs = listOf(
                ProbedCodec(VideoCodec.H264, hardwareEncoder = true),
                ProbedCodec(VideoCodec.H265, hardwareEncoder = true),
                ProbedCodec(VideoCodec.AV1, hardwareEncoder = false),
            ),
        )
        val wire = DirectBridgeProtocol.formatProbeResponse(response)
        assertEquals(response, DirectBridgeProtocol.parseProbeResponse(wire))
        assertNull(DirectBridgeProtocol.parseProbeResponse("ERR failed"))
    }

    @Test fun rejectsMalformedCommands() {
        assertNull(DirectBridgeProtocol.parseLine(""))
        assertNull(DirectBridgeProtocol.parseLine("VIDEO bad"))
        assertNull(DirectBridgeProtocol.parseLine("CONTROL tok extra"))
        assertNull(DirectBridgeProtocol.parseLine("UNKNOWN tok"))
        assertNull(DirectBridgeProtocol.parseLine("VIDEO tok max_size=notanint"))
        assertNull(DirectBridgeProtocol.parseLine("VIDEO tok wm_size=1080x1080;rm"))
        assertNull(DirectBridgeProtocol.parseLine("VIDEO tok new_display=bad"))
        assertNull(DirectBridgeProtocol.parseLine("VIDEO tok video_codec_options=bad;cmd"))
    }
}
