package com.hangarzero.android.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class TwitterDetectorTest {
    @Test
    fun classifiesTweetVideoAsGif() {
        val json = """
            {
              "id": "1001",
              "duration": 4.2,
              "url": "https://video.twimg.com/tweet_video/Abc.mp4",
              "acodec": "none"
            }
        """.trimIndent()
        val entries = TwitterDetector.parseMetadataJson(json)
        assertEquals(1, entries.size)
        assertEquals(TwitterMediaKind.TWITTER_GIF, entries[0].kind)
    }

    @Test
    fun classifiesExtTwVideoAsNormalVideo() {
        val json = """
            {
              "id": "1002",
              "duration": 18.0,
              "formats": [
                {"url": "https://video.twimg.com/ext_tw_video/123/pu/vid/720x1280/out.mp4", "acodec": "mp4a.40.2"}
              ]
            }
        """.trimIndent()
        val entries = TwitterDetector.parseMetadataJson(json)
        assertEquals(TwitterMediaKind.NORMAL_VIDEO, entries[0].kind)
    }

    @Test
    fun handlesMixedEntriesAndOutputModeMatrix() {
        val json = """
            {
              "entries": [
                {"id": "a1", "url": "https://video.twimg.com/tweet_video/1.mp4"},
                {"id": "a2", "url": "https://video.twimg.com/amplify_video/2.mp4"},
                {"id": "a3", "url": "https://cdn.example.com/noaudio.mp4", "acodec": "none"}
              ]
            }
        """.trimIndent()
        val entries = TwitterDetector.parseMetadataJson(json)
        assertEquals(3, entries.size)
        assertEquals(TwitterMediaKind.TWITTER_GIF, entries[0].kind)
        assertEquals(TwitterMediaKind.NORMAL_VIDEO, entries[1].kind)
        assertEquals(TwitterMediaKind.TWITTER_GIF, entries[2].kind)

        assertEquals(TwitterAction.CONVERT_TO_GIF, TwitterDetector.decideAction(TwitterMediaKind.TWITTER_GIF, TwitterOutputMode.AUTO))
        assertEquals(TwitterAction.SAVE_MP4, TwitterDetector.decideAction(TwitterMediaKind.NORMAL_VIDEO, TwitterOutputMode.AUTO))
        assertEquals(TwitterAction.CONVERT_TO_GIF, TwitterDetector.decideAction(TwitterMediaKind.NORMAL_VIDEO, TwitterOutputMode.FORCE_GIF))
        assertEquals(TwitterAction.SAVE_MP4, TwitterDetector.decideAction(TwitterMediaKind.TWITTER_GIF, TwitterOutputMode.FORCE_MP4))
    }
}
