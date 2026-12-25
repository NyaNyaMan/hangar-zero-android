package com.hangarzero.android.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FormatConverterTest {

    @Test
    fun buildsRemuxArgsWithFaststartForMp4AndCopyOrAacFallback() {
        val copyMp4 = FormatConverter.buildVideoRemuxArgs(
            ffmpegBinary = "/bin/ffmpeg",
            inputPath = "/tmp/in.mkv",
            outputPath = "/tmp/out.mp4",
            target = VideoContainerFormat.MP4,
            audioMode = RemuxAudioMode.COPY_ONLY,
        )
        assertTrue(copyMp4.contains("-c") && copyMp4.contains("copy"))
        assertTrue(copyMp4.contains("-movflags") && copyMp4.contains("+faststart"))

        val fallbackMp4 = FormatConverter.buildVideoRemuxArgs(
            ffmpegBinary = "/bin/ffmpeg",
            inputPath = "/tmp/in.webm",
            outputPath = "/tmp/out.mp4",
            target = VideoContainerFormat.MP4,
            audioMode = RemuxAudioMode.VIDEO_COPY_AUDIO_AAC,
        )
        assertTrue(fallbackMp4.contains("-c:v") && fallbackMp4.contains("copy"))
        assertTrue(fallbackMp4.contains("-c:a") && fallbackMp4.contains("aac"))
        assertTrue(fallbackMp4.contains("+faststart"))

        val mkvArgs = FormatConverter.buildVideoRemuxArgs(
            ffmpegBinary = "/bin/ffmpeg",
            inputPath = "/tmp/in.mp4",
            outputPath = "/tmp/out.mkv",
            target = VideoContainerFormat.MKV,
            audioMode = RemuxAudioMode.COPY_ONLY,
        )
        assertFalse(mkvArgs.contains("+faststart"))
    }

    @Test
    fun buildsAudioExtractArgsCorrectly() {
        val mp3 = FormatConverter.buildAudioExtractArgs("/bin/ffmpeg", "/in.mp4", "/out.mp3", AudioExtractFormat.MP3)
        assertTrue(mp3.contains("-vn"))
        assertTrue(mp3.contains("libmp3lame"))

        val flac = FormatConverter.buildAudioExtractArgs("/bin/ffmpeg", "/in.mp4", "/out.flac", AudioExtractFormat.FLAC)
        assertTrue(flac.contains("flac"))

        val wav = FormatConverter.buildAudioExtractArgs("/bin/ffmpeg", "/in.mp4", "/out.wav", AudioExtractFormat.WAV)
        assertTrue(wav.contains("pcm_s16le"))

        val m4a = FormatConverter.buildAudioExtractArgs("/bin/ffmpeg", "/in.mp4", "/out.m4a", AudioExtractFormat.M4A)
        assertTrue(m4a.contains("aac"))
    }

    @Test
    fun detectsAnimatedGifAndAnimatedWebp() {
        // Minimal GIF with 2 image descriptors
        val animatedGif = byteArrayOf(
            'G'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(), '8'.code.toByte(), '9'.code.toByte(), 'a'.code.toByte(),
            1, 0, 1, 0, 0, 0, 0,
            0x2C, 0, 0, 0, 0, 1, 0, 1, 0, 0, 2, 0,
            0x2C, 0, 0, 0, 0, 1, 0, 1, 0, 0, 2, 0,
            0x3B,
        )
        assertTrue(FormatConverter.isAnimatedImage(animatedGif, "anim.gif"))

        // Minimal GIF with 1 image descriptor
        val staticGif = byteArrayOf(
            'G'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(), '8'.code.toByte(), '9'.code.toByte(), 'a'.code.toByte(),
            1, 0, 1, 0, 0, 0, 0,
            0x2C, 0, 0, 0, 0, 1, 0, 1, 0, 0, 2, 0,
            0x3B,
        )
        assertFalse(FormatConverter.isAnimatedImage(staticGif, "still.gif"))

        // Minimal WebP with VP8X chunk having animation flag (0x02)
        val animatedWebp = byteArrayOf(
            'R'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(), 'F'.code.toByte(),
            20, 0, 0, 0,
            'W'.code.toByte(), 'E'.code.toByte(), 'B'.code.toByte(), 'P'.code.toByte(),
            'V'.code.toByte(), 'P'.code.toByte(), '8'.code.toByte(), 'X'.code.toByte(),
            10, 0, 0, 0,
            0x02, 0, 0, 0, 0, 0, 0, 0, 0, 0,
        )
        assertTrue(FormatConverter.isAnimatedImage(animatedWebp, "anim.webp"))

        val staticWebp = animatedWebp.copyOf().also { it[20] = 0x00 }
        assertFalse(FormatConverter.isAnimatedImage(staticWebp, "still.webp"))
    }

    @Test
    fun detectsContainerCodecMismatchErrors() {
        assertTrue(
            FormatConverter.isContainerCodecMismatchError(
                "Could not find tag for codec opus in stream #1, codec not currently supported in container",
            ),
        )
        assertFalse(FormatConverter.isContainerCodecMismatchError("No such file or directory"))
        assertEquals(FormatConvertMode.VIDEO_REMUX, FormatConvertMode.fromKey("unknown"))
    }
}
