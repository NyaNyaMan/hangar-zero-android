package com.hangarzero.android.engine

import android.content.Context
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.os.Build
import java.io.Serializable

enum class VideoCodecType(
    val key: String,
    val label: String,
    val subtitle: String,
    val mimeType: String,
    val ffmpegCandidates: List<String>,
) : Serializable {
    H264(
        key = "h264",
        label = "H.264",
        subtitle = "兼容性最好",
        mimeType = "video/avc",
        ffmpegCandidates = listOf("libx264", "libopenh264"),
    ),
    H265(
        key = "h265",
        label = "H.265",
        subtitle = "体积更小",
        mimeType = "video/hevc",
        ffmpegCandidates = listOf("libx265"),
    ),
    AV1(
        key = "av1",
        label = "AV1",
        subtitle = "极限压缩",
        mimeType = "video/av01",
        ffmpegCandidates = listOf("libsvtav1", "libaom-av1", "librav1e"),
    );

    companion object {
        fun fromKey(key: String?): VideoCodecType =
            entries.firstOrNull { it.key == key } ?: H264
    }
}

enum class CodecBackend(val badgeLabel: String) : Serializable {
    HARDWARE("硬件加速"),
    SOFTWARE_ONLY("软编·较慢"),
    UNSUPPORTED("当前设备不支持");
}

data class CodecCapability(
    val codec: VideoCodecType,
    val backend: CodecBackend,
    val hardwareEncoderName: String? = null,
    val ffmpegSoftwareEncoder: String? = null,
) : Serializable {
    val isSupported: Boolean
        get() = backend != CodecBackend.UNSUPPORTED
}

object CodecCapabilityProber {
    @Volatile
    private var cachedCapabilities: Map<VideoCodecType, CodecCapability>? = null

    private val SOFTWARE_CODEC_PREFIXES = listOf(
        "omx.google.",
        "c2.android.",
        "omx.sec.mpeg4.sw",
        "c2.ffmpeg.",
        "omx.ffmpeg.",
    )

    fun probe(context: Context, forceRefresh: Boolean = false): Map<VideoCodecType, CodecCapability> {
        if (!forceRefresh) {
            cachedCapabilities?.let { return it }
        }
        val hwByMime = probeHardwareEncoders()
        val swSet = runCatching {
            val out = FfmpegRunner.listEncodersOutput(context)
            parseFfmpegEncodersOutput(out)
        }.getOrDefault(emptySet())

        val resolved = resolveCapabilities(hwByMime, swSet)
        cachedCapabilities = resolved
        return resolved
    }

    fun isKnownSoftwareCodecName(name: String): Boolean {
        val lower = name.trim().lowercase()
        if (lower.isEmpty()) return true
        return SOFTWARE_CODEC_PREFIXES.any { lower.startsWith(it) } ||
            lower.contains(".sw.") ||
            lower.endsWith(".sw")
    }

    fun parseFfmpegEncodersOutput(output: String): Set<String> {
        val encoders = mutableSetOf<String>()
        for (rawLine in output.lineSequence()) {
            val trimmed = rawLine.trim()
            if (trimmed.length < 8) continue
            // Format: " V..... libx264              libx264 H.264 ..."
            val parts = trimmed.split(Regex("\\s+"))
            if (parts.size < 2) continue
            val flags = parts[0]
            val name = parts[1]
            if (flags.length == 6 && flags[0] == 'V') {
                encoders.add(name.lowercase())
            }
        }
        return encoders
    }

    fun resolveCapabilities(
        hardwareEncodersByMime: Map<String, String>,
        ffmpegEncoders: Set<String>,
    ): Map<VideoCodecType, CodecCapability> {
        return VideoCodecType.entries.associateWith { codec ->
            val hwName = hardwareEncodersByMime[codec.mimeType]
            val swName = codec.ffmpegCandidates.firstOrNull { it.lowercase() in ffmpegEncoders }
            val backend = when {
                hwName != null -> CodecBackend.HARDWARE
                swName != null -> CodecBackend.SOFTWARE_ONLY
                else -> CodecBackend.UNSUPPORTED
            }
            CodecCapability(
                codec = codec,
                backend = backend,
                hardwareEncoderName = hwName,
                ffmpegSoftwareEncoder = swName,
            )
        }
    }

    private fun probeHardwareEncoders(): Map<String, String> {
        val result = linkedMapOf<String, String>()
        val codecInfos = runCatching {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
        }.getOrNull() ?: return result

        for (info in codecInfos) {
            if (!info.isEncoder) continue
            if (!isHardwareEncoder(info)) continue
            for (type in info.supportedTypes) {
                val lower = type.lowercase()
                if (lower !in result && VideoCodecType.entries.any { it.mimeType == lower }) {
                    result[lower] = info.name
                }
            }
        }
        return result
    }

    private fun isHardwareEncoder(info: MediaCodecInfo): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            info.isHardwareAccelerated && !info.isSoftwareOnly
        } else {
            !isKnownSoftwareCodecName(info.name)
        }
    }
}
