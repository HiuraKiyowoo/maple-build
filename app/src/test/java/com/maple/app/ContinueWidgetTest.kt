package com.maple.app

import com.maple.app.data.local.WatchHistoryEntity
import com.maple.app.widget.ContinueEntry
import com.maple.app.widget.mergeContinue
import org.junit.Assert.assertEquals
import org.junit.Test

class ContinueWidgetTest {
    private fun watch(animeId: String, at: Long, pos: Long = 30, dur: Long = 100) =
        WatchHistoryEntity("e-$animeId-$at", animeId, "A $animeId", "poster", "cover", "1", "", "", pos, dur, at)

    @Test fun newestFirstAndOneRowPerTitle() {
        val merged = mergeContinue(listOf(watch("a1", 10), watch("a2", 30), watch("a1", 20)), limit = 2)
        assertEquals(listOf("a:a2", "a:a1"), merged.map { it.key })
        assertEquals(30L, merged.first().updatedAt)
    }

    @Test fun progressComesFromTheWatchHistory() {
        assertEquals(0.5f, ContinueEntry.Anime(watch("a1", 1, pos = 50, dur = 100)).progress)
        assertEquals(1f, ContinueEntry.Anime(watch("a1", 1, pos = 120, dur = 100)).progress)
        assertEquals(0f, ContinueEntry.Anime(watch("a1", 1, pos = 0, dur = 0)).progress)
    }

    @Test fun emptyWhenNothingWatched() = assertEquals(emptyList<ContinueEntry>(), mergeContinue(emptyList(), 3))
}
