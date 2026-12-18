package com.mochyy.mochymusic.playback.voice

import com.mochyy.mochymusic.models.MediaMetadata
import org.junit.Assert.*
import org.junit.Test

class LyraNativeRadioTest {
    private fun track(id: String, explicit: Boolean = false, video: Boolean = false) =
        MediaMetadata(id, id, listOf(MediaMetadata.Artist("artist", "Artist")), 180,
            explicit = explicit, musicVideoType = if (video) "MUSIC_VIDEO_TYPE_OMV" else null)

    @Test fun onlyOneNativeSeedIsSelected() {
        val seed = LyraHomePicks.surpriseSeed(listOf(track("current"), track("one"), track("two")),
            "current", false, false) { false }
        assertEquals("one", seed?.id)
    }

    @Test fun seedHonorsRejectionsAndContentFilters() {
        val seed = LyraHomePicks.surpriseSeed(
            listOf(track("explicit", explicit = true), track("video", video = true),
                track("blocked"), track("safe")),
            null, true, true) { it.id == "blocked" }
        assertEquals("safe", seed?.id)
    }

    @Test fun noHistoryFallbackWhenNativeCandidatesUnavailable() {
        assertNull(LyraHomePicks.surpriseSeed(listOf(track("LOCAL_a"), track("svc:b")),
            null, false, false) { false })
        assertNull(LyraHomePicks.surpriseSeed(emptyList(), null, false, false) { false })
    }
}
