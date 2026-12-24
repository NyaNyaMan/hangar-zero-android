package com.hangarzero.android.engine

import org.json.JSONObject

enum class TwitterMediaKind(val label: String) {
    TWITTER_GIF("Twitter GIF"),
    NORMAL_VIDEO("普通视频"),
}

enum class TwitterOutputMode(val key: String, val label: String) {
    AUTO("auto", "自动"),
    FORCE_GIF("force_gif", "强制 GIF"),
    FORCE_MP4("force_mp4", "强制 MP4");

    companion object {
        fun fromKey(key: String?): TwitterOutputMode = entries.firstOrNull { it.key == key } ?: AUTO
    }
}

enum class TwitterAction(val label: String) {
    CONVERT_TO_GIF("转换为高清 GIF"),
    SAVE_MP4("无损保存 MP4"),
}

data class DetectedTwitterEntry(
    val index: Int,
    val id: String,
    val kind: TwitterMediaKind,
    val reason: String,
    val durationSecs: Double?,
)

object TwitterDetector {
    fun decideAction(kind: TwitterMediaKind, outputMode: TwitterOutputMode): TwitterAction {
        return when (outputMode) {
            TwitterOutputMode.AUTO -> if (kind == TwitterMediaKind.TWITTER_GIF) {
                TwitterAction.CONVERT_TO_GIF
            } else {
                TwitterAction.SAVE_MP4
            }

            TwitterOutputMode.FORCE_GIF -> TwitterAction.CONVERT_TO_GIF
            TwitterOutputMode.FORCE_MP4 -> TwitterAction.SAVE_MP4
        }
    }

    fun parseMetadataJson(rawJson: String): List<DetectedTwitterEntry> {
        val root = JSONObject(rawJson.trim())
        val entriesArray = root.optJSONArray("entries")
        if (entriesArray != null && entriesArray.length() > 0) {
            val list = mutableListOf<DetectedTwitterEntry>()
            for (i in 0 until entriesArray.length()) {
                val obj = entriesArray.optJSONObject(i) ?: continue
                list.add(classifyObject(obj, index = i + 1))
            }
            if (list.isNotEmpty()) return list
        }
        return listOf(classifyObject(root, index = 1))
    }

    private fun classifyObject(obj: JSONObject, index: Int): DetectedTwitterEntry {
        val id = obj.optString("id").takeIf { it.isNotBlank() } ?: "twitter_$index"
        val duration = obj.optDouble("duration").takeIf { !it.isNaN() && it > 0.0 }

        val urls = mutableListOf<String>()
        obj.optString("url").takeIf { it.isNotBlank() }?.let(urls::add)
        val formats = obj.optJSONArray("formats")
        if (formats != null) {
            for (i in 0 until formats.length()) {
                val fmt = formats.optJSONObject(i) ?: continue
                fmt.optString("url").takeIf { it.isNotBlank() }?.let(urls::add)
            }
        }

        if (urls.any { it.contains("/tweet_video/", ignoreCase = true) }) {
            return DetectedTwitterEntry(
                index = index,
                id = id,
                kind = TwitterMediaKind.TWITTER_GIF,
                reason = "流地址命中 /tweet_video/",
                durationSecs = duration,
            )
        }
        if (urls.any {
                it.contains("/ext_tw_video/", ignoreCase = true) ||
                    it.contains("/amplify_video/", ignoreCase = true)
            }
        ) {
            return DetectedTwitterEntry(
                index = index,
                id = id,
                kind = TwitterMediaKind.NORMAL_VIDEO,
                reason = "流地址命中普通视频路径",
                durationSecs = duration,
            )
        }

        // Fallback: inspect audio codec metadata.
        val acodec = obj.optString("acodec").trim().lowercase()
        val anyFormatHasAudio = if (formats != null) {
            (0 until formats.length()).any { i ->
                val fmtAcodec = formats.optJSONObject(i)?.optString("acodec")?.trim()?.lowercase().orEmpty()
                fmtAcodec.isNotEmpty() && fmtAcodec != "none"
            }
        } else {
            false
        }

        return if (!anyFormatHasAudio && (acodec.isEmpty() || acodec == "none")) {
            DetectedTwitterEntry(
                index = index,
                id = id,
                kind = TwitterMediaKind.TWITTER_GIF,
                reason = "无音轨兜底判定 (acodec=none)",
                durationSecs = duration,
            )
        } else {
            DetectedTwitterEntry(
                index = index,
                id = id,
                kind = TwitterMediaKind.NORMAL_VIDEO,
                reason = "检测到音轨，判定为普通视频",
                durationSecs = duration,
            )
        }
    }
}
