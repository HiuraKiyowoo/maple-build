package com.maple.app

import android.content.Intent
import com.maple.app.ui.navigation.LaunchTarget
import com.maple.app.ui.navigation.isFreshLaunch
import com.maple.app.ui.navigation.parseLaunchTarget
import com.maple.app.ui.navigation.resumeRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LaunchTargetTest {
    @Test fun resumeWins() = assertEquals(LaunchTarget.Resume("e1"), parseLaunchTarget("a1", "schedule", "e1"))
    @Test fun animeWhenNoResume() = assertEquals(LaunchTarget.Anime("a1"), parseLaunchTarget("a1", "schedule", null))
    @Test fun episodeDeepLink() =
        assertEquals(LaunchTarget.Episode("a1", "e1", "3"), parseLaunchTarget("a1", null, null, "e1", "3"))
    @Test fun episodeDeepLinkWithoutNumber() =
        assertEquals(LaunchTarget.Episode("a1", "e1", ""), parseLaunchTarget("a1", null, null, "e1", null))
    @Test fun resumeStillBeatsEpisodeDeepLink() =
        assertEquals(LaunchTarget.Resume("old"), parseLaunchTarget("a1", null, "old", "e1", "3"))
    @Test fun tabSearch() = assertEquals(LaunchTarget.Search, parseLaunchTarget(null, "explore_search", null))
    @Test fun tabSchedule() = assertEquals(LaunchTarget.Schedule, parseLaunchTarget(null, "schedule", null))
    @Test fun tabStats() = assertEquals(LaunchTarget.Stats, parseLaunchTarget(null, "stats", null))
    @Test fun unknownTabNull() = assertNull(parseLaunchTarget(null, "settings", null))
    @Test fun blanksNull() = assertNull(parseLaunchTarget(" ", "", " "))
    @Test fun resumeWithoutHistoryFallsBackHome() = assertNull(resumeRoute(null))

    @Test fun freshLaunch_appliesTarget() = assertTrue(isFreshLaunch(restored = false, flags = 0))
    @Test fun restoredState_skipsTarget() = assertFalse(isFreshLaunch(restored = true, flags = 0))
    @Test fun fromRecents_skipsTarget() = assertFalse(isFreshLaunch(restored = false, flags = Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY))
}
