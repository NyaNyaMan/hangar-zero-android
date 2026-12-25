package com.hangarzero.android.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.Charset

class TextEncodingDetectorTest {

    @Test
    fun detectsBomEncodingsWithFullConfidence() {
        val utf8Bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
            "你好 Hangar Zero".toByteArray(Charsets.UTF_8)
        assertEquals(TextEncodingOption.UTF8_BOM, TextEncodingDetector.detect(utf8Bom).encoding)
        assertEquals(100, TextEncodingDetector.detect(utf8Bom).confidence)

        val utf16LeBom = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) +
            "Hello 世界".toByteArray(Charset.forName("UTF-16LE"))
        assertEquals(TextEncodingOption.UTF16_LE, TextEncodingDetector.detect(utf16LeBom).encoding)

        val utf16BeBom = byteArrayOf(0xFE.toByte(), 0xFF.toByte()) +
            "Hello 世界".toByteArray(Charset.forName("UTF-16BE"))
        assertEquals(TextEncodingOption.UTF16_BE, TextEncodingDetector.detect(utf16BeBom).encoding)
    }

    @Test
    fun detectsStrictUtf8AndCjkLegacyEncodings() {
        val utf8 = "这是一段标准的 UTF-8 中文文本，包含标点符号。".toByteArray(Charsets.UTF_8)
        assertEquals(TextEncodingOption.UTF8, TextEncodingDetector.detect(utf8).encoding)

        val gbkSample = "这是一段简体中文的GBK编码测试文本，用来验证字节合法性与常见字频评分是否正确。"
            .toByteArray(Charset.forName("GB18030"))
        assertEquals(TextEncodingOption.GB18030, TextEncodingDetector.detect(gbkSample).encoding)

        val big5Sample = "這是一段繁體中文的測試文本，用來驗證系統是否能正確區分繁體與簡體編碼。"
            .toByteArray(Charset.forName("Big5"))
        assertEquals(TextEncodingOption.BIG5, TextEncodingDetector.detect(big5Sample).encoding)

        val sjisSample = "これは日本語のシフトJISエンコーディングのテスト文字列です。".toByteArray(Charset.forName("Shift_JIS"))
        assertEquals(TextEncodingOption.SHIFT_JIS, TextEncodingDetector.detect(sjisSample).encoding)

        val euckrSample = "이것은 한국어 인코딩을 테스트하기 위한 문장입니다."
            .toByteArray(Charset.forName("EUC-KR"))
        assertEquals(TextEncodingOption.EUC_KR, TextEncodingDetector.detect(euckrSample).encoding)
    }

    @Test
    fun detectsBinaryAndFiltersSupportedExtensions() {
        assertTrue(TextEncodingDetector.isLikelyBinary(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x00, 0x0D)))
        assertFalse(TextEncodingDetector.isLikelyBinary("plain text\nline 2".toByteArray(Charsets.UTF_8)))
        assertFalse(
            TextEncodingDetector.isLikelyBinary(
                byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "utf16".toByteArray(Charset.forName("UTF-16LE")),
            ),
        )

        assertTrue(TextEncodingDetector.isSupportedTextFileName("subtitles.srt"))
        assertTrue(TextEncodingDetector.isSupportedTextFileName("config.JSON"))
        assertTrue(TextEncodingDetector.isSupportedTextFileName("README.md"))
        assertFalse(TextEncodingDetector.isSupportedTextFileName("video.mp4"))
        assertFalse(TextEncodingDetector.isSupportedTextFileName("archive.zip"))
    }

    @Test
    fun convertsEncodingWithBomAndLineEndingNormalization() {
        val original = "第一行\r\n第二行\r第三行\n第四行"
        val gbkBytes = original.toByteArray(Charset.forName("GB18030"))

        val outUtf8BomLf = TextEncodingDetector.convertBytes(
            input = gbkBytes,
            source = TextEncodingOption.GB18030,
            target = TextEncodingOption.UTF8_BOM,
            lineEnding = LineEndingMode.LF,
        )
        assertEquals(0xEF.toByte(), outUtf8BomLf[0])
        assertEquals(0xBB.toByte(), outUtf8BomLf[1])
        assertEquals(0xBF.toByte(), outUtf8BomLf[2])
        val decoded = TextEncodingDetector.decodeBytes(outUtf8BomLf, TextEncodingOption.UTF8_BOM)
        assertEquals("第一行\n第二行\n第三行\n第四行", decoded)

        val outCrlf = TextEncodingDetector.convertBytes(
            input = "a\nb\nc".toByteArray(Charsets.UTF_8),
            source = TextEncodingOption.UTF8,
            target = TextEncodingOption.UTF8,
            lineEnding = LineEndingMode.CRLF,
        )
        assertEquals("a\r\nb\r\nc", String(outCrlf, Charsets.UTF_8))

        val preview = TextEncodingDetector.previewLines(
            input = gbkBytes,
            source = TextEncodingOption.GB18030,
            target = TextEncodingOption.UTF8,
            maxLines = 20,
        )
        assertEquals(4, preview.size)
        assertEquals("第一行", preview.first().before)
        assertEquals("第一行", preview.first().after)
    }
}
