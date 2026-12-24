package com.hangarzero.android.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FfmpegGifConverterTest {
    @Test
    fun buildsTwoPassPaletteArgsCorrectly() {
        val p1 = FfmpegGifConverter.buildPaletteGenArgs(
            ffmpegBinary = "/bin/ffmpeg",
            inputPath = "/tmp/in.mp4",
            palettePath = "/tmp/p.png",
            fps = 24,
            maxWidth = 480,
        )
        assertTrue(p1.any { it.contains("fps=24") && it.contains("palettegen=stats_mode=diff") })

        val p2 = FfmpegGifConverter.buildPaletteUseArgs(
            ffmpegBinary = "/bin/ffmpeg",
            inputPath = "/tmp/in.mp4",
            palettePath = "/tmp/p.png",
            outputGifPath = "/tmp/out.gif",
            fps = 30,
            maxWidth = 640,
        )
        assertTrue(p2.contains("-progress"))
        assertTrue(p2.any { it.contains("paletteuse=dither=bayer") })
        assertEquals("/tmp/out.gif", p2.last())
    }

    @Test
    fun parsesDurationAndProgressUs() {
        val dur = FfmpegGifConverter.parseDurationSeconds("  Duration: 00:01:12.50, start: 0.000000")
        assertNotNull(dur)
        assertEquals(72.5, dur!!, 0.01)

        val sec = FfmpegGifConverter.parseProgressUs("out_time_us=15500000")
        assertNotNull(sec)
        assertEquals(15.5, sec!!, 0.001)
    }
}
