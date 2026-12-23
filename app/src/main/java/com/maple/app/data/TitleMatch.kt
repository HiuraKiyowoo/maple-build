package com.maple.app.data

/** Words that never help tell one title from another. */
private val TITLE_STOPWORDS = setOf(
    "the", "and", "of", "for", "to", "in", "on", "di", "yang", "dan", "sub", "indo", "a", "an",
)

private val YEAR_TOKEN = Regex("""^(19|20)\d{2}$""")
private const val TITLE_MATCH_THRESHOLD = 0.7

private fun titleTokens(text: String): List<String> =
    text.lowercase().split(Regex("[^a-z0-9]+"))
        .filter { it.isNotEmpty() && it !in TITLE_STOPWORDS && !YEAR_TOKEN.matches(it) }

private fun titleVariants(title: String): List<List<String>> {
    val variants = mutableListOf<List<String>>()
    val full = titleTokens(title)
    if (full.isNotEmpty()) variants += full
    val base = title.substringBefore('(').substringBefore('[')
    val baseTokens = titleTokens(base)
    if (baseTokens.isNotEmpty() && baseTokens != full) variants += baseTokens
    Regex("""\(([^)]*)\)""").findAll(title).forEach { m ->
        val inner = titleTokens(m.groupValues[1])
        if (inner.isNotEmpty() && inner !in variants) variants += inner
    }
    return variants
}

/**
 * How strongly [title] answers [query], from 0 (unrelated) to 1 (exact / parenthetical alias).
 * A query may be a prefix of the title, but a title word buried behind unrelated leading words
 * ("Joker" inside "Jack and Joker") is not a match.
 */
internal fun titleMatchScore(query: String, title: String): Double {
    val q = titleTokens(query)
    if (q.isEmpty()) return 0.0
    var best = 0.0
    for (v in titleVariants(title)) {
        val score = when {
            v == q -> 1.0
            // A query may only lead the title: "Sewu" -> "Sewu Dino", "Lawang Sewu" -> "Lawang Sewu: ...".
            // A title word buried behind unrelated leading words ("Joker" inside "Jack and Joker") stays 0.
            v.size > q.size && v.take(q.size) == q -> 0.85
            else -> 0.0
        }
        if (score > best) best = score
    }
    return best
}

/** True when at least one result plausibly is the title the user typed. */
internal fun List<Anime>.hasTitleMatchFor(query: String): Boolean =
    any { titleMatchScore(query, it.title) >= TITLE_MATCH_THRESHOLD }

/** Strict matches first, keeping site order for equally good titles. */
internal fun List<Anime>.rankByTitle(query: String): List<Anime> =
    mapIndexed { index, anime -> Triple(anime, titleMatchScore(query, anime.title), index) }
        .sortedWith(compareByDescending<Triple<Anime, Double, Int>> { it.second }.thenBy { it.third })
        .map { it.first }
