package com.maple.app

import com.maple.app.data.Anime
import com.maple.app.data.hasTitleMatchFor
import com.maple.app.data.rankByTitle
import com.maple.app.ui.explore.headerOffsetAfterScroll
import com.maple.app.ui.explore.matchesGenres
import com.maple.app.ui.explore.pickRandom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class ExploreLogicTest {
    private fun anime(id: String = "a", genres: List<String> = emptyList(), synopsis: String = "") =
        Anime(id = id, title = id, genres = genres, synopsis = synopsis)

    @Test fun emptySetMatchesAll() = assertTrue(matchesGenres(anime(genres = listOf("Drama")), emptySet()))

    @Test fun allGenresRequired() {
        assertTrue(matchesGenres(anime(genres = listOf("Action", "Fantasy", "Comedy")), setOf("action", "Fantasy")))
        assertFalse(matchesGenres(anime(genres = listOf("Action")), setOf("Action", "Fantasy")))
    }

    @Test fun isekaiFromSynopsis() =
        assertTrue(matchesGenres(anime(genres = listOf("Action"), synopsis = "Dia terlempar ke dunia isekai"), setOf("Action", "Isekai")))

    @Test fun randomFromResults() {
        assertNull(pickRandom(emptyList()))
        val list = listOf(anime("a"), anime("b"), anime("c"))
        val seed = (0..100).first { Random(it).nextInt(list.size) == 1 }
        assertEquals("b", pickRandom(list, Random(seed))?.id)
    }

    @Test fun titleMatchRequiresEveryMeaningfulWord() {
        val fuzzy = listOf(Anime(id = "1", title = "Sew Torn (2025)"), Anime(id = "2", title = "Ram Setu (2022)"))
        assertFalse(fuzzy.hasTitleMatchFor("sewu dino"))
        assertTrue((fuzzy + Anime(id = "3", title = "Sewu Dino")).hasTitleMatchFor("sewu dino"))
        assertTrue(listOf(Anime(id = "3", title = "Sewu Dino")).hasTitleMatchFor("SEWU"))
    }

    @Test fun titleMatchIgnoresStopwords() {
        assertTrue(listOf(Anime(id = "1", title = "Fast & Furious")).hasTitleMatchFor("fast and furious"))
        assertFalse(listOf(Anime(id = "1", title = "Fast & Furious")).hasTitleMatchFor("furious seven"))
    }

    @Test fun titleMatchUsesWholeWords() {
        assertFalse(listOf(Anime(id = "1", title = "Dancing on Glass (Las niAas de cristal)")).hasTitleMatchFor("nia"))
        assertTrue(listOf(Anime(id = "2", title = "Nia")).hasTitleMatchFor("nia"))
        assertTrue(listOf(Anime(id = "3", title = "Spider-Man")).hasTitleMatchFor("spider man"))
        assertTrue(listOf(Anime(id = "4", title = "Lawang Sewu: Dendam Kuntilanak")).hasTitleMatchFor("lawang sewu"))
    }

    @Test fun titleMatchRejectsBorrowedLeadingWord() {
        assertFalse(listOf(Anime(id = "1", title = "Jack and Joker")).hasTitleMatchFor("Joker"))
        assertFalse(listOf(Anime(id = "2", title = "Emily in Paris Season 5")).hasTitleMatchFor("Paris in Bali"))
        assertFalse(listOf(Anime(id = "3", title = "Five Friends (2024)")).hasTitleMatchFor("Sekawan Limo"))
        // Oppadrama stores Indonesian films under their English title; the alias comes from the detail page,
        // so a card's title alone cannot match. The repository falls back to Oppadrama's quoted search instead.
    }

    @Test fun rankByTitlePutsExactFirst() {
        val list = listOf(
            Anime(id = "a", title = "Sew Torn (2025)"),
            Anime(id = "b", title = "Sewu Dino"),
            Anime(id = "c", title = "Sewu Dino 2"),
        )
        assertEquals(listOf("b", "c", "a"), list.rankByTitle("sewu dino").map { it.id })
    }

    // Header offset in px: 0 = fully shown, -height = fully hidden. Follows what the grid actually scrolled.    @Test fun headerHidesAsGridScrollsDown() = assertEquals(-50f, headerOffsetAfterScroll(0f, -50f, 300f), 0f)

    @Test fun headerStopsWhenFullyHidden() = assertEquals(-300f, headerOffsetAfterScroll(-280f, -100f, 300f), 0f)

    @Test fun headerReturnsOnScrollUp() {
        assertEquals(-260f, headerOffsetAfterScroll(-300f, 40f, 300f), 0f)
        assertEquals(0f, headerOffsetAfterScroll(-20f, 100f, 300f), 0f)
    }
}
