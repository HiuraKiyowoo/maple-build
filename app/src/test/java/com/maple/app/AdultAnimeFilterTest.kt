package com.maple.app

import com.maple.app.data.Anime
import com.maple.app.data.hasMatureGenre
import com.maple.app.ui.explore.availableAnimeGenres
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdultAnimeFilterTest {

    @Test fun onlyExplicitMatureGenresAreClassified() {
        assertTrue(Anime("1", "Ecchi", genres = listOf("Romance", "Ecchi")).hasMatureGenre())
        assertTrue(Anime("2", "Hentai", genres = listOf("Hentai")).hasMatureGenre())
        assertTrue(Anime("3", "R18", genres = listOf("R-18")).hasMatureGenre())
        assertFalse(Anime("4", "Harem", genres = listOf("Harem", "Seinen")).hasMatureGenre())
        assertFalse(Anime("5", "Yuri", genres = listOf("Yuri", "Girls Love")).hasMatureGenre())
    }

    @Test fun matureGenresOnlyAppearInPickerWhenEnabled() {
        assertFalse("Ecchi" in availableAnimeGenres(false))
        assertFalse("Hentai" in availableAnimeGenres(false))
        assertTrue("Ecchi" in availableAnimeGenres(true))
        assertTrue("Erotica" in availableAnimeGenres(true))
        assertTrue("Hentai" in availableAnimeGenres(true))
    }
}
