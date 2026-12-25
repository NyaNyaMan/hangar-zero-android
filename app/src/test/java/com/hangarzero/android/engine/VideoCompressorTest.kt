package com.hangarzero.android.engine

import com.hangarzero.android.core.MediaStoreSaver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoCompressorTest {

    @Test
    fun parsesFfmpegEncodersAndResolvesBackends() {
        val sample = """
            Encoders:
             V..... libx264              libx264 H.264 / AVC / MPEG-4 AVC / MPEG-4 part 10
             V..... libx265              libx265 H.265 / HEVC
             V..... libaom-av1           libaom AV1
             A..... aac                  AAC (Advanced Audio Coding)
        """.trimIndent()

        val sw = CodecCapabilityProber.parseFfmpegEncodersOutput(sample)
        assertTrue("libx264" in sw)
        assertTrue("libx265" in sw)
        assertTrue("libaom-av1" in sw)
        assertFalse("aac" in sw)

        val caps = CodecCapabilityProber.resolveCapabilities(
            hardwareEncodersByMime = mapOf("video/avc" to "c2.qti.avc.encoder"),
            ffmpegEncoders = setOf("libx264", "libaom-av1"),
        )
        assertEquals(CodecBackend.HARDWARE, caps[VideoCodecType.H264]?.backend)
        assertEquals(CodecBackend.UNSUPPORTED, caps[VideoCodecType.H265]?.backend)
        assertEquals(CodecBackend.SOFTWARE_ONLY, caps[VideoCodecType.AV1]?.backend)
        assertEquals("libaom-av1", caps[VideoCodecType.AV1]?.ffmpegSoftwareEncoder)
    }

    @Test
    fun identifiesKnownSoftwareCodecNames() {
        assertTrue(CodecCapabilityProber.isKnownSoftwareCodecName("OMX.google.h264.encoder"))
        assertTrue(CodecCapabilityProber.isKnownSoftwareCodecName("c2.android.hevc.encoder"))
        assertFalse(CodecCapabilityProber.isKnownSoftwareCodecName("c2.qti.avc.encoder"))
        assertFalse(CodecCapabilityProber.isKnownSoftwareCodecName("OMX.Exynos.AVC.Encoder"))
    }

    @Test
    fun scalesLandscapeAndPortraitWithoutUpscaling() {
        assertEquals(1280 to 720, VideoCompressor.computeScaledDimensions(1920, 1080, 720))
        assertEquals(720 to 1280, VideoCompressor.computeScaledDimensions(1080, 1920, 720))
        assertEquals(640 to 360, VideoCompressor.computeScaledDimensions(640, 360, 720))
        assertEquals(1920 to 1080, VideoCompressor.computeScaledDimensions(1921, 1081, null))
    }

    @Test
    fun computesBitratesAndBuildsFfmpegArgs() {
        val h264Bps = VideoCompressor.computeTargetBitrateBps(1920, 1080, 30f, VideoCodecType.H264, CompressQualityPreset.BALANCED, null)
        val h265Bps = VideoCompressor.computeTargetBitrateBps(1920, 1080, 30f, VideoCodecType.H265, CompressQualityPreset.BALANCED, null)
        val av1Bps = VideoCompressor.computeTargetBitrateBps(1920, 1080, 30f, VideoCodecType.AV1, CompressQualityPreset.BALANCED, null)
        assertTrue(h264Bps > h265Bps && h265Bps > av1Bps)
        assertEquals(2_500_000, VideoCompressor.computeTargetBitrateBps(1920, 1080, 30f, VideoCodecType.H264, CompressQualityPreset.HIGH, 2500))

        val args = VideoCompressor.buildFfmpegCompressArgs(
            ffmpegBinary = "/bin/ffmpeg",
            inputPath = "/in.mp4",
            outputPath = "/out.mp4",
            softwareEncoder = "libx265",
            codec = VideoCodecType.H265,
            preset = CompressQualityPreset.COMPACT,
            targetWidth = 1280,
            targetHeight = 720,
            targetFps = 30f,
            audioStrategy = CompressAudioStrategy.AAC_128K,
            customBitrateKbps = null,
            customCrf = 28,
        )
        assertTrue(args.contains("libx265"))
        assertTrue(args.contains("scale=1280:720,fps=30"))
        assertTrue(args.contains("-crf") && args.contains("28"))
        assertTrue(args.contains("-c:a") && args.contains("aac"))
        assertTrue(args.contains("+faststart"))

        val muteArgs = VideoCompressor.buildFfmpegCompressArgs(
            ffmpegBinary = "/bin/ffmpeg",
            inputPath = "/in.mp4",
            outputPath = "/out.mp4",
            softwareEncoder = "libsvtav1",
            codec = VideoCodecType.AV1,
            preset = CompressQualityPreset.BALANCED,
            targetWidth = null,
            targetHeight = null,
            targetFps = null,
            audioStrategy = CompressAudioStrategy.MUTE,
            customBitrateKbps = null,
            customCrf = null,
        )
        assertTrue(muteArgs.contains("-an"))
        assertTrue(muteArgs.contains("libsvtav1"))
    }

    @Test
    fun formatsCompressionSummary() {
        val summary = MediaStoreSaver.formatCompressionSummary(10L * 1024 * 1024, 3L * 1024 * 1024)
        assertTrue(summary.contains("10.00 MB"))
        assertTrue(summary.contains("3.00 MB"))
        assertTrue(summary.contains("-70.0%"))
    }
}
