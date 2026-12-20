package com.maple.app.data

import androidx.compose.runtime.Immutable

@Immutable
data class Anime(
    val id: String,
    val title: String,
    val synopsis: String = "",
    val alternativeTitles: String = "",
    val poster: String = "",
    val cover: String = "",
    val type: String = "",
    val year: String = "",
    val status: String = "",
    val views: Long = 0,
    val favorites: Long = 0,
    /** Rating out of 10 from the source page, 0 when unknown. */
    val rating: Double = 0.0,
    val studio: String = "",
    val airedStart: String = "",
    val genres: List<String> = emptyList(),
    /** Schedule only: next air time as reported by the API. */
    val nextAirTime: String = "",
    /** YouTube trailer URL from the detail page; empty when the page has none. */
    val trailer: String = "",
    /** Billings from the detail page. */
    val cast: List<String> = emptyList(),
    /** Runtime as shown by the site, e.g. "2h 10m". */
    val duration: String = "",
) {
    val isOngoing: Boolean get() = status.equals("Ongoing", ignoreCase = true) || status.equals("ONGOING", ignoreCase = true)
    val isUpcoming: Boolean get() = status.equals("UPCOMING", true) || status.equals("NOT_YET_AIRED", true)
    /** The premiere year from [airedStart] when known: the catalog's [year] is often the airing year, not the first. */
    val displayYear: String
        get() = airedStart.take(4).takeIf { it.length == 4 && it.all(Char::isDigit) }
            ?: year.takeUnless { it.isBlank() || it.equals("UNKNOWN", true) }.orEmpty()
    val backdrop: String get() = cover.ifBlank { poster }
}

/** Explicit mature genres offered by the catalogs; broad demographics such as Seinen/Harem are not included. */
val MATURE_ANIME_GENRES = listOf("Ecchi", "Erotica", "Hentai")

private val MATURE_ANIME_GENRE_KEYS = setOf(
    "ecchi", "erotica", "hentai", "adult", "mature", "smut",
    "sexual content", "explicit sexual content", "18+", "r18", "r 18", "rx",
    "loli", "shota", "incest",
)

/** True only for an explicitly mature genre/rating, never merely Harem, Seinen, Yaoi, or Yuri. */
fun isMatureAnimeGenre(label: String): Boolean {
    val key = label.trim().lowercase().replace('_', ' ').replace('-', ' ').replace(Regex("\\s+"), " ")
    return key in MATURE_ANIME_GENRE_KEYS || key.startsWith("r18 ") || key.startsWith("rx ")
}

fun Anime.hasMatureGenre(): Boolean = genres.any(::isMatureAnimeGenre)

@Immutable
data class Episode(
    val id: String,
    val number: String,
    val title: String,
    val thumbnail: String = "",
    val releaseDate: String = "",
    val views: Long = 0,
    val isNew: Boolean = false,
) {
    /** Numeric episode index for sorting; fractional episodes (e.g. 12.5) keep their order. */
    val sortKey: Double get() = number.toDoubleOrNull() ?: Double.MAX_VALUE
}

@Immutable
data class StreamSource(
    val url: String,
    val quality: String,
    val server: String,
    /**
     * Explicit MIME for the player. ExoPlayer otherwise guesses the media type from the URL
     * extension alone, which misreads HLS variants that are not named *.m3u8.
     */
    val mime: String? = null,
) {
    /** Vertical resolution parsed from labels like "720p"; 0 when unknown. */
    val height: Int get() = Regex("""(\d{3,4})""").find(quality)?.value?.toIntOrNull() ?: 0
}

/** The best source below [current] that has not been tried yet; null when there is nothing lower. */
fun List<StreamSource>.nextLowerThan(current: StreamSource, tried: Set<String>): StreamSource? =
    filter { it.height in 1 until current.height && it.url !in tried }.maxByOrNull { it.height }

/** Source whose resolution is nearest the preferred height; unlabeled sources rank last. */
fun List<StreamSource>.closestTo(preferredHeight: Int): StreamSource? =
    minByOrNull { s -> if (s.height == 0) Int.MAX_VALUE else kotlin.math.abs(s.height - preferredHeight) }

/** Local reliability of one server/quality pair. Kept tiny so it can be ranked without Android types. */
data class SourceReliability(val successes: Int, val failures: Int, val startupTotalMs: Long) {
    /** Laplace-smoothed success rate: a never-tried source starts neutral instead of looking perfect. */
    val rate: Double get() = (successes + 1.0) / (successes + failures + 2.0)
    val averageStartupMs: Long get() = if (successes == 0) Long.MAX_VALUE else startupTotalMs / successes
}

fun StreamSource.reliabilityKey(): String = server.trim().lowercase().ifBlank { quality.trim().lowercase() }

/**
 * Smart Source order: resolution closest to the user's preference first, then the most reliable server,
 * then the one that starts fastest. The first entry is the recommended source.
 */
fun List<StreamSource>.smartOrder(
    preferredHeight: Int,
    stats: Map<String, SourceReliability>,
): List<StreamSource> = sortedWith(
    compareBy<StreamSource>(
        { s -> if (s.height == 0) Int.MAX_VALUE else kotlin.math.abs(s.height - preferredHeight) },
        { s -> -(stats[s.reliabilityKey()]?.rate ?: 0.5) },
        { s -> stats[s.reliabilityKey()]?.averageStartupMs ?: Long.MAX_VALUE },
    ),
)

/** Where the opening sits in an episodes list, as marked by the user. */
data class OpMark(val startMs: Long, val endMs: Long) {
    val isValid: Boolean get() = endMs > startMs
}

/** A title from the latest-episodes feed. */
@Immutable
data class LatestRelease(val anime: Anime, val episodeLabel: String, val updatedAt: String)

/** One entry of a title's franchise list ("S1", "Movie", …) from the detail response. */
@Immutable
data class SeasonEntry(val anime: Anime, val label: String)

@Immutable
data class AnimeDetail(val anime: Anime, val seasons: List<SeasonEntry>)

@Immutable
data class EpisodeStream(
    val episode: Episode?,
    val sources: List<StreamSource>,
)
