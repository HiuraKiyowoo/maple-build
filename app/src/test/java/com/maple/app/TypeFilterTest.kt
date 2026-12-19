package com.maple.app

import com.maple.app.ui.explore.ExploreFilters
import com.maple.app.ui.explore.TypeFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TypeFilterTest {
    @Test
    fun all_matchesEveryType() {
        listOf("SERIES", "MOVIE", "", "UNKNOWN").forEach { assertTrue(TypeFilter.ALL.matches(it)) }
    }

    @Test
    fun matches_apiTypeIgnoringCase() {
        assertTrue(TypeFilter.MOVIE.matches("MOVIE"))
        assertTrue(TypeFilter.MOVIE.matches("movie"))
        assertTrue(TypeFilter.SERIES.matches("SERIES"))
        assertTrue(TypeFilter.SERIES.matches("series"))
    }

    @Test
    fun matches_rejectsOtherTypes() {
        assertFalse(TypeFilter.MOVIE.matches("SERIES"))
        assertFalse(TypeFilter.MOVIE.matches(""))
        assertFalse(TypeFilter.SERIES.matches("MOVIE"))
    }

    @Test
    fun activeCount_includesType() {
        assertEquals(0, ExploreFilters().activeCount)
        assertEquals(1, ExploreFilters(type = TypeFilter.MOVIE).activeCount)
        assertEquals(2, ExploreFilters(genres = setOf("Action"), type = TypeFilter.SERIES).activeCount)
    }
}
