package com.maple.app.data

import com.maple.app.data.remote.Lk21Client
import com.maple.app.data.remote.MirrorClient
import com.maple.app.data.remote.OppadramaClient
import com.maple.app.util.DebugLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/** How many episodes the UI assumes one API page holds; LK21 serves a whole title on page 0. */
const val EPISODE_PAGE_SIZE = 30

/** Poster cards per listing page on the LK21 sites. */
const val EXPLORE_PAGE_SIZE = 24

enum class SortOrder(val apiValue: String, val label: String) {
    POPULAR("views", "Populer"),
    TITLE("alphabet", "A–Z"),
    LATEST("latest", "Terbaru"),
}

/** Editorial picks from the home listings: trending and newly added titles. */
data class HomePicks(val hot: List<Anime>, val fresh: List<Anime>)

/**
 * Remote data from our LK21 reader with a small in-memory cache so screens can show what they already know
 * (e.g. a poster tapped on Home) while the full payload loads.
 */
class AnimeRepository(
    private val client: Lk21Client,
    /** Fallback catalogue, consulted only when the main source has no match. */
    private val mirror: MirrorClient? = null,
    /** Third source, consulted when neither LK21 nor the mirror has the title. */
    private val oppadrama: OppadramaClient? = null,
    /** Global "Mature content" preference; false hides anime carrying explicit mature genres. */
    private val mature: suspend () -> Boolean = { false },
) {

    private val animeCache = ConcurrentHashMap<String, Anime>()

    /** animeId -> the title's full episode list (LK21 gives it all with the detail page). */
    private val episodeCache = ConcurrentHashMap<String, List<Episode>>()
    private val detailLock = Mutex()

    fun cachedAnime(id: String): Anime? = animeCache[id]

    /** Seeds the cache with what a list already shows, so the next screen can draw it before loading. */
    fun prime(anime: Anime) {
        if (anime.id.isNotBlank()) animeCache.putIfAbsent(anime.id, anime)
    }

    private suspend fun visible(list: List<Anime>): List<Anime> =
        if (mature()) list else list.filterNot { it.hasMatureGenre() }

    private fun remember(list: List<Anime>): List<Anime> {
        list.forEach { anime -> animeCache.merge(anime.id, anime, ::mergeAnime) }
        return list
    }

    /** Detail responses carry fields list responses lack, and vice versa; feeds without genres keep known ones. */
    private fun mergeAnime(old: Anime, new: Anime) = new.copy(
        synopsis = new.synopsis.ifBlank { old.synopsis },
        cover = new.cover.ifBlank { old.cover },
        poster = new.poster.ifBlank { old.poster },
        genres = new.genres.ifEmpty { old.genres },
        status = new.status.ifBlank { old.status },
        year = new.year.ifBlank { old.year },
        airedStart = new.airedStart.ifBlank { old.airedStart },
        rating = if (new.rating > 0.0) new.rating else old.rating,
        duration = new.duration.ifBlank { old.duration },
    )

    /** One page of the catalogue. LK21 has no alphabet sort, so [SortOrder.TITLE] falls back to popularity. */
    suspend fun explore(
        page: Int,
        sort: SortOrder = SortOrder.POPULAR,
        keyword: String = "",
        type: String? = null,
        genre: String? = null,
        cacheOnly: Boolean = false,
    ): Result<List<Anime>> = io {
        val q = keyword.trim()
        val items = when {
            q.isNotBlank() -> {
                val main = client.search(q, page)
                if (main.hasTitleMatchFor(q)) {
                    main.rankByTitle(q)
                } else {
                    // The main search is fuzzy ("sewu dino" returns Sew Torn, Ram Setu…): when nothing really
                    // matches, the mirror takes over, then Oppadrama under its English titles.
                    val mirrored = mirror?.search(q, page).orEmpty()
                    val mirrorMatches = if (mirrored.hasTitleMatchFor(q)) mirrored.rankByTitle(q) else emptyList()
                    mirrorMatches.ifEmpty {
                        val oppa = oppadrama?.search(q, page).orEmpty()
                        oppa.ifEmpty { mirrored.ifEmpty { main } }
                    }
                }
            }
            genre != null -> client.listing("/genre/${genreSlug(genre)}", page)
            type.equals("SERIES", ignoreCase = true) -> client.listing("/latest", page, series = true)
            else -> client.listing(
                when (sort) {
                    SortOrder.LATEST -> "/latest"
                    SortOrder.POPULAR, SortOrder.TITLE -> "/populer"
                },
                page,
            )
        }
        remember(visible(items).distinctBy { it.id })
    }

    /** Oppadrama catalogue by type: "Drama" for series, "Movie" for films. */
    suspend fun oppadramaListing(type: String): Result<List<Anime>> = io {
        val client = oppadrama ?: return@io emptyList()
        remember(visible(client.listing(type)).distinctBy { it.id })
    }

    /** Pool for "Judul Serupa": popular titles of this anime's most specific genres. */
    suspend fun similarCandidates(anime: Anime): Result<List<Anime>> = io {
        val series = anime.type.equals("Series", ignoreCase = true)
        val seeds = anime.genres.mapNotNull(::genreSlugOrNull).distinct().take(2)
        val items = if (seeds.isEmpty()) {
            client.listing("/populer", series = series)
        } else {
            seeds.flatMap { slug -> client.listing("/genre/$slug", series = series) }
        }
        remember(visible(items).distinctBy { it.id })
    }

    /** New episodes from both sites, newest first, as the home "latest" shelf. */
    suspend fun latestReleases(limit: Int = 20, cacheOnly: Boolean = false): Result<List<LatestRelease>> = io {
        val movies = client.listing("/latest")
        val series = client.listing("/latest", series = true)
        val releases = (movies + series)
            .distinctBy { it.id }
            .take(limit)
            .map { anime ->
                val label = when {
                    anime.type.equals("Series", ignoreCase = true) -> anime.alternativeTitles
                    anime.duration.isNotBlank() -> anime.duration
                    else -> anime.alternativeTitles
                }
                LatestRelease(anime, label.trim(), "")
            }
        remember(releases.map { it.anime })
        val merged = releases.map { r -> r.copy(anime = animeCache[r.anime.id] ?: r.anime) }
        if (mature()) merged else merged.filterNot { it.anime.hasMatureGenre() }
    }

    /** Editorial trending picks; wide cards render [Anime.cover] (16:9), posters stay 2:3. */
    suspend fun homePicks(cacheOnly: Boolean = false): Result<HomePicks> = io {
        val hot = visible(client.listing("/top-movie-today"))
        val fresh = visible(client.listing("/latest"))
        remember(hot + fresh)
        HomePicks(hot, fresh)
    }

    /**
     * LK21 has no weekly TV schedule; the closest thing is the ongoing-series list, so every day asks for it
     * (the client caches the page for a minute, so the seven home calls cost one request).
     */
    suspend fun schedule(day: String, cacheOnly: Boolean = false): Result<List<Anime>> = io {
        remember(visible(client.listing("/series/ongoing", series = true)))
    }

    /** Detail plus the franchise list ("S1", "Movie", …) that only the detail response carries. */
    suspend fun detailWithSeasons(id: String): Result<AnimeDetail> = io {
        detailLock.withLock {
            if (oppadrama != null && OppadramaClient.isOppadramaId(id)) {
                val anime = oppadrama.detail(id)
                animeCache.merge(id, anime, ::mergeAnime)
                episodeCache[id] = oppadrama.episodes(anime)
                return@withLock AnimeDetail(animeCache[id] ?: anime, emptyList())
            }
            if (mirror != null && MirrorClient.isMirrorId(id)) {
                val anime = mirror.detail(id)
                animeCache.merge(id, anime, ::mergeAnime)
                episodeCache[id] = mirror.episodes(anime)
                return@withLock AnimeDetail(animeCache[id] ?: anime, emptyList())
            }
            val d = client.detail(id)
            animeCache.merge(id, d.anime, ::mergeAnime)
            episodeCache[id] = d.episodes
            AnimeDetail(animeCache[id] ?: d.anime, d.related.mapIndexed { i, a -> SeasonEntry(a, a.year.ifBlank { "S${i + 1}" }) })
        }
    }

    suspend fun detail(id: String): Result<Anime> = detailWithSeasons(id).map { it.anime }

    suspend fun episodePage(animeId: String, page: Int, forceRefresh: Boolean = false): Result<List<Episode>> = io {
        if (page != 0) return@io emptyList()
        val cached = episodeCache[animeId]
        if (cached != null && !forceRefresh) return@io cached
        if (oppadrama != null && OppadramaClient.isOppadramaId(animeId)) {
            val anime = animeCache[animeId] ?: oppadrama.detail(animeId)
            animeCache.merge(animeId, anime, ::mergeAnime)
            return@io oppadrama.episodes(anime).also { episodeCache[animeId] = it }
        }
        if (mirror != null && MirrorClient.isMirrorId(animeId)) {
            val anime = mirror.detail(animeId)
            animeCache.merge(animeId, anime, ::mergeAnime)
            return@io mirror.episodes(anime).also { episodeCache[animeId] = it }
        }
        val d = client.detail(animeId)
        animeCache.merge(animeId, d.anime, ::mergeAnime)
        episodeCache[animeId] = d.episodes
        d.episodes
    }

    /** Substring match on the episode number or title, e.g. "10" -> 10, 100–109, 110, 210… */
    suspend fun searchEpisodes(animeId: String, query: String): Result<List<Episode>> = io {
        val q = query.trim()
        val all = episodeCache[animeId] ?: when {
            oppadrama != null && OppadramaClient.isOppadramaId(animeId) ->
                oppadrama.episodes(animeCache[animeId] ?: oppadrama.detail(animeId))
            mirror != null && MirrorClient.isMirrorId(animeId) ->
                mirror.episodes(mirror.detail(animeId))
            else -> client.detail(animeId).episodes
        }.also { episodeCache[animeId] = it }
        all.filter { it.number.contains(q, ignoreCase = true) || it.title.contains(q, ignoreCase = true) }
    }

    fun pageOf(animeId: String, episodeId: String): Int? =
        episodeCache[animeId]?.let { if (it.any { ep -> ep.id == episodeId }) 0 else null }

    /** Finds the chronologically adjacent episode in the cached list. [newer] = true means the next episode to watch. */
    suspend fun adjacentEpisode(animeId: String, episode: Episode, newer: Boolean): Episode? {
        val list = episodeCache[animeId] ?: episodePage(animeId, 0).getOrNull() ?: return null
        val i = list.indexOfFirst { it.id == episode.id }
        if (i < 0) return null
        return list.getOrNull(if (newer) i + 1 else i - 1)
    }

    suspend fun stream(episodeId: String): Result<EpisodeStream> = io {
        val viaMirror = mirror != null && MirrorClient.isMirrorId(episodeId)
        val viaOppa = oppadrama != null && OppadramaClient.isOppadramaId(episodeId)
        DebugLog.log("stream", "resolve id=$episodeId via=${when { viaOppa -> "oppadrama"; viaMirror -> "mirror"; else -> "main" }}")
        val sources = try {
            when {
                viaOppa -> oppadrama!!.streams(episodeId)
                viaMirror -> mirror!!.streams(episodeId)
                else -> client.streams(episodeId)
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            DebugLog.log("stream", "gagal id=$episodeId ${e.javaClass.simpleName}: ${e.message}")
            throw e
        }
        DebugLog.log(
            "stream",
            "sources id=$episodeId count=${sources.size} " +
                sources.joinToString(" | ") { "${it.server}/${it.quality} ${it.url}" },
        )
        EpisodeStream(episode = episodeCache.values.firstOrNull { list -> list.any { it.id == episodeId } }?.firstOrNull { it.id == episodeId }, sources = sources)
    }

    // ------------------------------------------------------------------ genre helpers

    private fun genreSlug(name: String): String = genreSlugOrNull(name) ?: name.trim().lowercase().replace(' ', '-')

    private fun genreSlugOrNull(name: String): String? {
        val key = name.trim().lowercase().replace('_', ' ').replace('-', ' ')
        return Lk21Client.GENRES.firstOrNull { it.replace('-', ' ') == key }
    }

    private suspend fun <T> io(block: suspend () -> T): Result<T> = withContext(Dispatchers.IO) {
        try {
            Result.success(block())
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
