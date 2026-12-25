package com.hangarzero.android.engine

import java.io.Serializable
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

enum class TextEncodingOption(
    val key: String,
    val label: String,
    val charsetName: String,
    val emitUtf8Bom: Boolean = false,
) : Serializable {
    UTF8("utf8", "UTF-8", "UTF-8"),
    UTF8_BOM("utf8_bom", "UTF-8 (带 BOM)", "UTF-8", emitUtf8Bom = true),
    GB18030("gb18030", "GB18030/GBK", "GB18030"),
    BIG5("big5", "Big5", "Big5"),
    SHIFT_JIS("shift_jis", "Shift_JIS", "Shift_JIS"),
    EUC_KR("euc_kr", "EUC-KR", "EUC-KR"),
    UTF16_LE("utf16_le", "UTF-16LE", "UTF-16LE"),
    UTF16_BE("utf16_be", "UTF-16BE", "UTF-16BE");

    fun toCharset(): Charset = Charset.forName(charsetName)

    companion object {
        val TARGET_OPTIONS: List<TextEncodingOption> = listOf(
            UTF8,
            UTF8_BOM,
            GB18030,
            BIG5,
            SHIFT_JIS,
            UTF16_LE,
        )

        val SOURCE_OPTIONS: List<TextEncodingOption> = entries

        fun fromKey(key: String?): TextEncodingOption =
            entries.firstOrNull { it.key == key } ?: UTF8
    }
}

enum class LineEndingMode(val key: String, val label: String) : Serializable {
    KEEP("keep", "保持原样"),
    LF("lf", "LF (\\n)"),
    CRLF("crlf", "CRLF (\\r\\n)");

    companion object {
        fun fromKey(key: String?): LineEndingMode =
            entries.firstOrNull { it.key == key } ?: KEEP
    }
}

data class EncodingDetectionResult(
    val encoding: TextEncodingOption,
    val confidence: Int,
    val reason: String,
) : Serializable

data class TextPreviewLine(
    val lineNumber: Int,
    val before: String,
    val after: String,
)

object TextEncodingDetector {
    private val UTF8_BOM_BYTES = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
    private val UTF16_LE_BOM_BYTES = byteArrayOf(0xFF.toByte(), 0xFE.toByte())
    private val UTF16_BE_BOM_BYTES = byteArrayOf(0xFE.toByte(), 0xFF.toByte())

    private val SUPPORTED_EXTENSIONS = setOf(
        "txt", "srt", "ass", "ssa", "lrc", "json", "csv", "tsv",
        "md", "markdown", "ini", "cfg", "conf", "xml", "po", "pot",
        "log", "yaml", "yml", "toml", "html", "htm", "css", "js",
        "ts", "py", "kt", "java", "c", "cpp", "h", "hpp", "sh", "bat",
    )

    // Common character frequency tables for lightweight heuristic disambiguation.
    private val COMMON_SC_CHARS = (
        "的了是在我有人这中大为上个国和到说时要就出会可也你对生能而子那得于着下自之年过发后作里用道行所然" +
            "家种事成方多经么去法学如都同现当没动面起看定天分还进好小部其些主样理心她本前开但因只从想实日军" +
            "者意无力它与长把机十民第公此已工使情明性知全三又关点正业外将两高间由问很最重并物手应战向头文体" +
            "政美相见被利什二等产或新己制身果加西斯月话合回特代内信表化老给世位次度门任常先海通教儿原东声提" +
            "立及比员解水名真论处走义各入几口认条平系气题活尔更别打女变四神总何电数安少报才结反受目太量再感" +
            "建务做接必场件计管期市直德资命山金指克许统区保至队形社便空决治展马科司五基眼书非则听白却界达光" +
            "放强即像难且权思王象完设式色路记南品住告类求据程北边死张该交规万取拉格望觉术领共确传师观清今切" +
            "院让识带飞爱"
        ).toHashSet()

    private val SC_DISTINCT_CHARS = (
        "这为个国说时就会对能而着过发后里产经么学现当没动起还进部些样理开从实长机业将两问应战头体见利" +
            "话给门常海教儿东声员解论处义认条系气题活尔别变总电数报结计直德资统区队社决展马书则听白却达光" +
            "强即难权设记类据程边张该规取格望觉术领确传师观清让识带"
        ).toHashSet()

    private val TC_DISTINCT_CHARS = (
        "這為個國說時就會對能而著過發後裡產經麼學現當沒動起還進部些樣理開從實長機業將兩問應戰頭體見利" +
            "話給門常海教兒東聲員解論處義認條系氣題活爾別變總電數報結計直德資統區隊社決展馬書則聽白卻達光" +
            "強即難權設記類據程邊張該規取格望覺術領確傳師觀清讓識帶"
        ).toHashSet()

    private val COMMON_TC_CHARS = (COMMON_SC_CHARS + TC_DISTINCT_CHARS).toHashSet()

    private val COMMON_KO_CHARS = (
        "이가은는을를에의도만로와과하되다요고지서한있없것수그저우나너보주오니시리라기아어자해할습입" +
            "니데면며들인정사대중시일번년월생국어문테스글말"
        ).toHashSet()

    fun isSupportedTextFileName(fileName: String): Boolean {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return ext in SUPPORTED_EXTENSIONS
    }

    fun isLikelyBinary(bytes: ByteArray): Boolean {
        if (bytes.isEmpty()) return false
        val sampleLen = minOf(bytes.size, 8192)
        if (hasBom(bytes, UTF16_LE_BOM_BYTES) || hasBom(bytes, UTF16_BE_BOM_BYTES)) {
            return false
        }
        val utf16Guess = detectUtf16ByNullPattern(bytes, sampleLen)
        if (utf16Guess != null) return false

        var controlCount = 0
        for (i in 0 until sampleLen) {
            val b = bytes[i].toInt() and 0xFF
            if (b == 0) return true
            if (b < 0x09 || (b in 0x0E..0x1F && b != 0x1B)) {
                controlCount++
            }
        }
        return controlCount.toDouble() / sampleLen.toDouble() > 0.10
    }

    fun detect(bytes: ByteArray): EncodingDetectionResult {
        if (bytes.isEmpty()) {
            return EncodingDetectionResult(TextEncodingOption.UTF8, 100, "空文件")
        }

        // Layer 1: BOM detection
        if (hasBom(bytes, UTF8_BOM_BYTES)) {
            return EncodingDetectionResult(TextEncodingOption.UTF8_BOM, 100, "检测到 UTF-8 BOM")
        }
        if (hasBom(bytes, UTF16_LE_BOM_BYTES)) {
            return EncodingDetectionResult(TextEncodingOption.UTF16_LE, 100, "检测到 UTF-16LE BOM")
        }
        if (hasBom(bytes, UTF16_BE_BOM_BYTES)) {
            return EncodingDetectionResult(TextEncodingOption.UTF16_BE, 100, "检测到 UTF-16BE BOM")
        }

        val sample = if (bytes.size > 64 * 1024) bytes.copyOf(64 * 1024) else bytes

        // Layer 2: UTF-16 NUL pattern heuristic
        detectUtf16ByNullPattern(sample, sample.size)?.let { utf16 ->
            return EncodingDetectionResult(utf16, 90, "NUL 字节分布符合 ${utf16.label}")
        }

        // Layer 3: Strict UTF-8 validation
        val hasHighBytes = sample.any { (it.toInt() and 0x80) != 0 }
        if (!hasHighBytes) {
            return EncodingDetectionResult(TextEncodingOption.UTF8, 95, "纯 ASCII 兼容 UTF-8")
        }
        if (isStrictValidCharset(sample, TextEncodingOption.UTF8.toCharset())) {
            return EncodingDetectionResult(TextEncodingOption.UTF8, 98, "严格 UTF-8 字节序列校验通过")
        }

        // Layer 4: Multi-byte CJK heuristic scoring
        val candidates = listOf(
            TextEncodingOption.GB18030,
            TextEncodingOption.BIG5,
            TextEncodingOption.SHIFT_JIS,
            TextEncodingOption.EUC_KR,
        )

        val scored = candidates.mapNotNull { option ->
            runCatching {
                val score = scoreCandidate(sample, option)
                option to score
            }.getOrNull()
        }.sortedByDescending { it.second }

        val best = scored.firstOrNull()
            ?: return EncodingDetectionResult(TextEncodingOption.GB18030, 45, "回退推断为 GB18030")
        val secondScore = scored.getOrNull(1)?.second ?: 0.0
        val margin = (best.second - secondScore).coerceAtLeast(0.0)
        val confidence = when {
            best.second <= 0.0 -> 45
            margin >= 25.0 -> 92
            margin >= 12.0 -> 84
            margin >= 5.0 -> 74
            else -> 62
        }
        return EncodingDetectionResult(
            encoding = best.first,
            confidence = confidence,
            reason = "字节合法性与常见字频评分最高 (${best.first.label})",
        )
    }

    fun decodeBytes(bytes: ByteArray, source: TextEncodingOption): String {
        val stripped = stripMatchingBom(bytes, source)
        val decoder = source.toCharset().newDecoder()
            .onMalformedInput(CodingErrorAction.REPLACE)
            .onUnmappableCharacter(CodingErrorAction.REPLACE)
        return decoder.decode(ByteBuffer.wrap(stripped)).toString()
    }

    fun normalizeLineEndings(text: String, mode: LineEndingMode): String {
        return when (mode) {
            LineEndingMode.KEEP -> text
            LineEndingMode.LF -> text.replace("\r\n", "\n").replace("\r", "\n")
            LineEndingMode.CRLF -> text.replace("\r\n", "\n").replace("\r", "\n").replace("\n", "\r\n")
        }
    }

    fun encodeText(
        text: String,
        target: TextEncodingOption,
        lineEnding: LineEndingMode,
    ): ByteArray {
        val normalized = normalizeLineEndings(text, lineEnding)
        val payload = normalized.toByteArray(target.toCharset())
        return when (target) {
            TextEncodingOption.UTF8_BOM -> UTF8_BOM_BYTES + payload
            TextEncodingOption.UTF16_LE -> UTF16_LE_BOM_BYTES + payload
            TextEncodingOption.UTF16_BE -> UTF16_BE_BOM_BYTES + payload
            else -> payload
        }
    }

    fun convertBytes(
        input: ByteArray,
        source: TextEncodingOption,
        target: TextEncodingOption,
        lineEnding: LineEndingMode = LineEndingMode.KEEP,
    ): ByteArray {
        val decoded = decodeBytes(input, source)
        return encodeText(decoded, target, lineEnding)
    }

    fun previewLines(
        input: ByteArray,
        source: TextEncodingOption,
        target: TextEncodingOption,
        lineEnding: LineEndingMode = LineEndingMode.KEEP,
        maxLines: Int = 20,
    ): List<TextPreviewLine> {
        val sample = if (input.size > 32 * 1024) input.copyOf(32 * 1024) else input
        val decoded = decodeBytes(sample, source)
        val convertedBytes = encodeText(decoded, target, lineEnding)
        val reDecoded = decodeBytes(convertedBytes, target)

        val beforeLines = decoded.replace("\r\n", "\n").replace("\r", "\n").split('\n').take(maxLines)
        val afterLines = reDecoded.replace("\r\n", "\n").replace("\r", "\n").split('\n').take(maxLines)
        val count = maxOf(beforeLines.size, afterLines.size)
        return (0 until count).map { idx ->
            TextPreviewLine(
                lineNumber = idx + 1,
                before = beforeLines.getOrElse(idx) { "" },
                after = afterLines.getOrElse(idx) { "" },
            )
        }
    }

    private fun hasBom(bytes: ByteArray, bom: ByteArray): Boolean {
        if (bytes.size < bom.size) return false
        for (i in bom.indices) {
            if (bytes[i] != bom[i]) return false
        }
        return true
    }

    private fun stripMatchingBom(bytes: ByteArray, source: TextEncodingOption): ByteArray {
        return when {
            (source == TextEncodingOption.UTF8 || source == TextEncodingOption.UTF8_BOM) &&
                hasBom(bytes, UTF8_BOM_BYTES) -> bytes.copyOfRange(3, bytes.size)

            source == TextEncodingOption.UTF16_LE &&
                hasBom(bytes, UTF16_LE_BOM_BYTES) -> bytes.copyOfRange(2, bytes.size)

            source == TextEncodingOption.UTF16_BE &&
                hasBom(bytes, UTF16_BE_BOM_BYTES) -> bytes.copyOfRange(2, bytes.size)

            else -> bytes
        }
    }

    private fun detectUtf16ByNullPattern(bytes: ByteArray, len: Int): TextEncodingOption? {
        if (len < 12) return null
        var evenNull = 0
        var oddNull = 0
        var evenCount = 0
        var oddCount = 0
        for (i in 0 until len) {
            if (i % 2 == 0) {
                evenCount++
                if (bytes[i] == 0.toByte()) evenNull++
            } else {
                oddCount++
                if (bytes[i] == 0.toByte()) oddNull++
            }
        }
        val evenRatio = evenNull.toDouble() / evenCount.toDouble()
        val oddRatio = oddNull.toDouble() / oddCount.toDouble()
        return when {
            oddNull >= 2 && oddRatio > 0.30 && evenRatio < 0.05 -> TextEncodingOption.UTF16_LE
            evenNull >= 2 && evenRatio > 0.30 && oddRatio < 0.05 -> TextEncodingOption.UTF16_BE
            else -> null
        }
    }

    private fun isStrictValidCharset(bytes: ByteArray, charset: Charset): Boolean {
        return try {
            val decoder = charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            decoder.decode(ByteBuffer.wrap(bytes))
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun scoreCandidate(bytes: ByteArray, option: TextEncodingOption): Double {
        val charset = option.toCharset()
        val strictValid = isStrictValidCharset(bytes, charset)
        val decoded = runCatching {
            charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPLACE)
                .onUnmappableCharacter(CodingErrorAction.REPLACE)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        }.getOrNull() ?: return -1000.0

        var score = if (strictValid) 45.0 else -15.0
        var replacementCount = 0
        var nonAsciiCount = 0
        var controlCount = 0
        var scHits = 0
        var tcHits = 0
        var scDistinct = 0
        var tcDistinct = 0
        var kanaHits = 0
        var hangulHits = 0
        var commonKoHits = 0
        var kanjiHits = 0
        var weirdHits = 0

        for (ch in decoded) {
            val code = ch.code
            when {
                ch == '\uFFFD' -> replacementCount++
                code < 0x20 && ch != '\n' && ch != '\r' && ch != '\t' -> controlCount++
                code >= 0x80 -> {
                    nonAsciiCount++
                    when {
                        ch in '\u3040'..'\u309F' || ch in '\u30A0'..'\u30FF' || ch in '\uFF66'..'\uFF9F' -> kanaHits++
                        ch in '\uAC00'..'\uD7A3' || ch in '\u3130'..'\u318F' -> {
                            hangulHits++
                            if (ch in COMMON_KO_CHARS) commonKoHits++
                        }
                        ch in '\u4E00'..'\u9FFF' -> {
                            kanjiHits++
                            if (ch in COMMON_SC_CHARS) scHits++
                            if (ch in COMMON_TC_CHARS) tcHits++
                            if (ch in SC_DISTINCT_CHARS) scDistinct++
                            if (ch in TC_DISTINCT_CHARS) tcDistinct++
                        }

                        ch in '\u3000'..'\u303F' || ch in '\uFF00'..'\uFF65' -> {
                            // Fullwidth CJK punctuation is healthy for all CJK encodings.
                            score += 0.3
                        }

                        code in 0xE000..0xF8FF -> weirdHits++ // Private use area
                        code in 0x0080..0x024F -> weirdHits++ // Stray Latin-1 / Ext inside CJK bytes
                        else -> weirdHits++
                    }
                }
            }
        }

        val denom = maxOf(1, nonAsciiCount).toDouble()
        score -= (replacementCount.toDouble() / denom) * 140.0
        score -= (controlCount.toDouble() / maxOf(1, decoded.length).toDouble()) * 120.0
        score -= (weirdHits.toDouble() / denom) * 60.0

        when (option) {
            TextEncodingOption.GB18030 -> {
                score += (scHits.toDouble() / denom) * 55.0
                score += (scDistinct.toDouble() / denom) * 40.0
                score -= (tcDistinct.toDouble() / denom) * 18.0
                if (kanaHits > kanjiHits / 2) score -= 20.0
                if (hangulHits > 0) score -= 35.0
            }

            TextEncodingOption.BIG5 -> {
                score += (tcHits.toDouble() / denom) * 55.0
                score += (tcDistinct.toDouble() / denom) * 45.0
                score -= (scDistinct.toDouble() / denom) * 20.0
                if (kanaHits > kanjiHits / 2) score -= 20.0
                if (hangulHits > 0) score -= 35.0
            }

            TextEncodingOption.SHIFT_JIS -> {
                score += (kanaHits.toDouble() / denom) * 110.0
                score += (kanjiHits.toDouble() / denom) * 18.0
                if (kanaHits == 0) score -= 30.0
                if (hangulHits > 0) score -= 40.0
            }

            TextEncodingOption.EUC_KR -> {
                score += (hangulHits.toDouble() / denom) * 25.0
                score += (commonKoHits.toDouble() / denom) * 95.0
                if (hangulHits == 0) score -= 45.0
                if (kanjiHits > hangulHits / 3) score -= 55.0
                if (kanaHits > 0) score -= 20.0
            }

            else -> Unit
        }
        return score
    }
}
