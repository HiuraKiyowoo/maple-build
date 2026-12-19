package com.maple.app

import com.maple.app.data.remote.releaseFromTag
import com.maple.app.data.remote.tagFromReleaseLocation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GitHubFallbackTest {
    @Test fun readsTheTagFromTheRedirect() {
        assertEquals("v2.7.0", tagFromReleaseLocation("https://github.com/maple/maple/releases/tag/v2.7.0"))
        assertNull(tagFromReleaseLocation(null))
        assertNull(tagFromReleaseLocation("https://github.com/maple/maple/releases"))
    }

    @Test fun rebuildsTheReleaseFromItsTag() {
        val r = releaseFromTag("HiuraKiyowoo/maple-build", "v2.7.0")
        assertEquals("v2.7.0", r.tagName)
        assertEquals(
            "https://github.com/HiuraKiyowoo/maple-build/releases/download/v2.7.0/Maple-2.7.0.apk",
            r.assets.single().url,
        )
    }
}
