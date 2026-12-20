package com.maple.app.data.remote

import com.maple.app.data.Anime
import com.maple.app.data.Episode
import com.maple.app.data.StreamSource
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Our own LK21 reader. Everything the app knows about movies and series comes through here: listings, search,
 * detail, episodes and the stream resolver. Ported from the reference scraper in the project notes.
 *
 * IDs are prefixed by kind so a movie and a series with the same slug never collide:
 * `movie:<slug>`, `series:<slug>` and `ep:<slug>` (one episode of a series).
 */
class Lk21Client(private val http: OkHttpClient) {

    // ------------------------------------------------------------------ routes

    val genres: List<String> = GENRES
    val countries: List<String> = COUNTRIES

    /** A listing page. [series] reads the series site, [page] is zero-based. */
    suspend fun listing(path: String, page: Int = 0, series: Boolean = false): List<Anime> {
        val base = if (series) SERIES_SITE else SITE
        val p = if (page <= 0) path else "$path/page/${page + 1}"
        val key = base + p
        cached(key)?.let { return it }
        val html = fetch(base + p).body
        val parsed = parseCards(html, base, if (series) TYPE_SERIES else TYPE_MOVIE)
        val cardType = if (series) TYPE_SERIES else TYPE_MOVIE
        // The ongoing-series listing is the closest thing we have to a live status flag on cards.
        val items = if (series && path.contains("ongoing", ignoreCase = true)) {
            parsed.map { it.copy(status = "Ongoing", type = cardType) }
        } else parsed
        return items.also { remember(key, it) }
    }

    suspend fun search(query: String, page: Int = 0): List<Anime> {
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        val raw = fetch("$SEARCH_API/search.php?s=$q&page=${page + 1}", referer = SITE + "/").body
        val root = asMap(raw)
        val rows = root["data"] as? List<*> ?: return emptyList()
        return rows.mapNotNull { row ->
            val m = row as? Map<*, *> ?: return@mapNotNull null
            val slug = m.str("slug") ?: return@mapNotNull null
            val type = m.str("type").orEmpty()
            val title = m.str("title") ?: slug
            Anime(
                id = if (type == "series") "$TYPE_SERIES:$slug" else "$TYPE_MOVIE:$slug",
                title = title.trim(),
                poster = posterUrl(m.str("poster").orEmpty()),
                type = if (type == "series") "Series" else "Movie",
                year = m.str("year").orEmpty(),
                status = if (m.str("is_complete") == "1") "Complete" else "Ongoing",
                favorites = m.str("rating")?.toDoubleOrNull()?.times(10)?.toLong() ?: 0,
                airedStart = m.str("year").orEmpty(),
                alternativeTitles = m.str("quality").orEmpty(),
                rating = m.str("rating")?.toDoubleOrNull() ?: 0.0,
            )
        }
    }

    /** Full detail: the title, its related titles and every episode the page knows about. */
    suspend fun detail(id: String): Lk21Detail {
        val (kind, slug) = splitId(id)
        val isSeries = kind == TYPE_SERIES || kind == KIND_EPISODE
        val url = if (isSeries) "$SERIES_SITE/$slug" else "$SITE/$slug"
        val page = fetch(url)
        // tv13 redirects series and episode slugs to the series host; parse whichever layout arrived.
        val seriesLayout = isSeries || page.url.contains("nontondrama")
        val html = page.body
        val anime = parseDetailAnime(html, id = idFor(kind, slug), type = if (seriesLayout) "Series" else "Movie")
        val players = parsePlayers(html)
        val seasons = parseSeasons(html)
        val episodes = buildEpisodes(anime, seasons)
        return Lk21Detail(
            anime = anime,
            related = parseRelated(html),
            episodes = episodes,
            trailer = parseTrailer(html),
            players = players,
            seasons = seasons,
        )
    }

    /**
     * Resolves every playable HLS URL for a title or episode: page -> player iframes -> videonode API ->
     * playcdn verify -> m3u8, one source per server. Mirrors the reference scraper's chain.
     */
    suspend fun streams(id: String): List<StreamSource> {
        val (kind, slug) = splitId(id)
        var html = when {
            kind == TYPE_MOVIE -> fetch("$SITE/$slug").body
            else -> fetch("$SERIES_SITE/$slug").body
        }
        var players = parsePlayers(html)
        if (players.isEmpty()) {
            // A series landing page has no player: resolve its first episode instead.
            val first = parseSeasons(html).values.firstOrNull()?.firstOrNull()?.str("slug")
                ?: throw IOException("no player for $id")
            html = fetch("$SERIES_SITE/$first").body
            players = parsePlayers(html)
        }
        val targets = players.mapNotNull { iframe ->
            Regex("""/iframe3/([^/]+)/([^/?]+)""").find(iframe)?.let { iframe to it }
        }.distinctBy { (_, match) -> match.value }.take(MAX_SERVERS)
        if (targets.isEmpty()) throw IOException("no player for $id")
        val sources = coroutineScope {
            targets.map { (iframe, match) ->
                async {
                    val (host, videoId) = match.destructured
                    resolveOrNull(iframe, host, videoId)
                }
            }.awaitAll()
        }.filterNotNull().distinctBy { it.url }
        if (sources.isEmpty()) throw IOException("no stream for $id")
        return sources
    }

    private suspend fun resolveOrNull(iframe: String, host: String, videoId: String): StreamSource? =
        try {
            resolve(iframe, host, videoId)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }

    private suspend fun resolve(iframe: String, host: String, videoId: String): StreamSource {
        val apiRaw = post(
            "https://videonode.de/api.php",
            FormBody.Builder().add("host", host).add("id", videoId).build(),
            referer = iframe,
        )
        val embed = asMap(apiRaw).str("embedUrl") ?: throw IOException("no embed url")
        val verifySlug = embed.substringAfter("://").substringAfter("/").substringBefore("?").trim('/')
        val verify = asMap(fetch("https://playcdn.de/verify/$verifySlug", referer = embed).body)
        if (verify.str("status") != "success") throw IOException("verify failed")
        val file = verify.str("fileUrl") ?: throw IOException("no file url")
        return StreamSource(
            url = file,
            quality = "Auto",
            server = host,
            mime = if (file.contains(".m3u8", ignoreCase = true)) "application/x-mpegURL" else null,
        )
    }

    // ------------------------------------------------------------------ detail pieces

    data class Lk21Detail(
        val anime: Anime,
        val related: List<Anime>,
        val episodes: List<Episode>,
        val trailer: String,
        val players: List<String>,
        val seasons: Map<String, List<Map<String, Any?>>>,
    )

    private fun parseDetailAnime(html: String, id: String, type: String): Anime {
        val title = Regex("""<h1[^>]*>(.*?)</h1>""", DOT_ALL).find(html)
            ?.groupValues?.get(1)?.let(::clean).orEmpty()
        val year = Regex("""\((\d{4})\)""").find(title)?.groupValues?.get(1).orEmpty()
        val rating = Regex("""itemprop="ratingValue">([\d.]+)<""").find(html)?.groupValues?.get(1)
            ?: Regex("""data-base-rating="([\d.]+)"""").find(html)?.groupValues?.get(1)
        val votes = Regex("""itemprop="ratingCount" content="(\d+)"""").find(html)?.groupValues?.get(1)
            ?: Regex("""data-base-votes="(\d+)"""").find(html)?.groupValues?.get(1)
        val poster = Regex("""<img[^>]+itemprop="image"[^>]+(?:data-src|src)="([^"]+)"""").find(html)
            ?.groupValues?.get(1).orEmpty()
        val synopsis = Regex("""<div class="synopsis[^"]*">(.*?)</div>""", DOT_ALL).find(html)
            ?.groupValues?.get(1)?.let(::clean).orEmpty()
        val genres = parseGenres(html)
        val release = labelled(html, "Release")
        val status = INFO_TAGS(html).firstOrNull { it == "Complete" || it == "Ongoing" }.orEmpty()
        val duration = Regex("""itemprop="duration" content="([^"]+)"""").find(html)?.groupValues?.get(1)
            ?.let(::isoRuntime).orEmpty()
        val cast = labelled(html, "Bintang Film").split(',').map { it.trim() }.filter { it.isNotEmpty() }
        return Anime(
            id = id,
            title = title.ifBlank { id.substringAfter(':') },
            synopsis = synopsis,
            poster = poster,
            cover = poster,
            type = type,
            year = year,
            status = status,
            favorites = votes?.toLongOrNull() ?: 0,
            rating = rating?.toDoubleOrNull() ?: 0.0,
            airedStart = release,
            genres = genres,
            alternativeTitles = rating?.let { "★ $it" }.orEmpty(),
            trailer = parseTrailer(html),
            cast = cast,
            duration = duration,
        )
    }

    private fun parseGenres(html: String): List<String> {
        val block = Regex("""<div class="tag-list">(.*?)</div>""", DOT_ALL).find(html)?.groupValues?.get(1)
            ?: return emptyList()
        return Regex("""href="/genre/([^"]+)">([^<]+)<""").findAll(block)
            .map { clean(it.groupValues[2]) }
            .filter { it.isNotEmpty() }
            .toList()
    }

    private fun parseTrailer(html: String): String =
        Regex("""href="(https://www\.youtube\.com/watch\?v=[^"]+)"""").find(html)?.groupValues?.get(1)
            ?: Regex("""youtube\.com/embed/([\w-]+)""").find(html)?.let { "https://www.youtube.com/watch?v=${it.groupValues[1]}" }
            ?: ""

    private fun parsePlayers(html: String): List<String> {
        val players = LinkedHashSet<String>()
        Regex("""<iframe[^>]+id="main-player"[^>]+src="([^"]+)"""").find(html)?.let { players += it.groupValues[1] }
        Regex("""data-url="(https://videonode\.de/iframe3/[^"]+)"""").findAll(html).forEach { players += it.groupValues[1] }
        return players.toList()
    }

    private fun parseRelated(html: String): List<Anime> {
        val block = Regex("""<h2>(?:Movie Terkait|Series Terkait)</h2>(.*?)(?:<h2>|FOLLOW US)""", DOT_ALL)
            .find(html)?.groupValues?.get(1) ?: return emptyList()
        return parseCards(block, SITE, TYPE_MOVIE)
    }

    private fun parseSeasons(html: String): Map<String, List<Map<String, Any?>>> {
        val raw = Regex("""<script id="season-data" type="application/json">(.*?)</script>""", DOT_ALL)
            .find(html)?.groupValues?.get(1) ?: return emptyMap()
        val root = runCatching { asMap(raw) }.getOrNull() ?: return emptyMap()
        return root.mapValues { (_, value) ->
            (value as? List<*>).orEmpty().mapNotNull { it as? Map<String, Any?> }
        }.filterValues { it.isNotEmpty() }
    }

    private fun buildEpisodes(anime: Anime, seasons: Map<String, List<Map<String, Any?>>>): List<Episode> {
        if (seasons.isEmpty()) {
            return listOf(Episode(id = anime.id, number = "1", title = anime.title, thumbnail = anime.poster))
        }
        val seasonNumbers = seasons.keys.mapNotNull { it.toIntOrNull() }.sorted()
        val multi = seasonNumbers.size > 1
        val out = mutableListOf<Episode>()
        for (season in seasonNumbers) {
            seasons[season.toString()].orEmpty().forEachIndexed { index, row ->
                val epNo = row.str("episode")?.toDoubleOrNull()?.let { d -> if (d % 1.0 == 0.0) d.toInt().toString() else d.toString() }
                    ?: (index + 1).toString()
                val position = if (multi) "$season.$epNo" else epNo
                val slug = row.str("slug") ?: return@forEachIndexed
                out += Episode(
                    id = "$KIND_EPISODE:$slug",
                    number = position,
                    title = row.str("title")?.trim().orEmpty().ifBlank { anime.title },
                    thumbnail = anime.poster,
                )
            }
        }
        return out.sortedBy { it.sortKey }
    }

    // ------------------------------------------------------------------ cards

    fun parseCards(html: String, base: String, type: String): List<Anime> =
        CARD.findAll(html).mapNotNull { match ->
            val art = match.value
            val href = Regex("""<a href="([^"]+)"[^>]*itemprop="url"""")
                .find(art)?.groupValues?.get(1)
                ?: Regex("""<a href="([^"]+)"""").find(art)?.groupValues?.get(1)
                ?: return@mapNotNull null
            val title = Regex("""<h3 class="poster-title"[^>]*>(.*?)</h3>""", DOT_ALL)
                .find(art)?.groupValues?.get(1)?.let(::clean)
                ?: return@mapNotNull null
            val slug = href.trimEnd('/').substringAfterLast('/')
            val year = Regex("""<span class="year"[^>]*>(\d{4})</span>""").find(art)?.groupValues?.get(1).orEmpty()
            val votes = Regex("""itemprop="ratingCount" content="(\d+)"""").find(art)?.groupValues?.get(1)
            val quality = Regex("""<span class="label[^"]*">([^<]+)</span>""").find(art)?.groupValues?.get(1)?.let(::clean)
            val durationTag = Regex("""<span class="duration"([^>]*)>([^<]*)</span>""").find(art)
            val durationText = durationTag?.groupValues?.get(2)?.let(::clean).orEmpty()
            val durationIso = durationTag?.groupValues?.get(1)
                ?.let { Regex("""content="([^"]+)"""").find(it)?.groupValues?.get(1) }
            val runtime = durationIso?.let(::isoRuntime).orEmpty()
                .ifBlank { durationText.takeIf { Regex("""^\d{1,2}:\d{2}$""").matches(it) }.orEmpty() }
            // Series cards use the duration slot for the season label ("S.4"); movies carry the runtime.
            val season = durationText.takeIf { Regex("""^S\.?\d+$""", RegexOption.IGNORE_CASE).matches(it) }
                ?.replace(".", "")?.uppercase()
            val episodes = Regex("""<span class="episode[^"]*">EPS<strong>(\d+)</strong></span>""").find(art)?.groupValues?.get(1)
            val genres = Regex("""<meta itemprop="genre" content="([^"]*)"""")
                .find(art)?.groupValues?.get(1)?.split(',')
                ?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
            val rating = Regex("""itemprop="ratingValue">\s*([\d.]+)""").find(art)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
            val poster = Regex("""<img[^>]+data-src="([^"]+)"""").find(art)?.groupValues?.get(1)
                ?: Regex("""<img[^>]+src="([^"]+)"""").find(art)?.groupValues?.get(1)
                ?: Regex("""<source type="image/jpeg" srcset="([^ "]+)"""").find(art)?.groupValues?.get(1)
            val isSeries = type == TYPE_SERIES
            Anime(
                id = "${if (isSeries) TYPE_SERIES else TYPE_MOVIE}:$slug",
                title = title,
                poster = poster.orEmpty(),
                cover = poster.orEmpty(),
                type = if (isSeries) "Series" else "Movie",
                year = year,
                genres = genres,
                favorites = votes?.toLongOrNull() ?: 0,
                rating = rating,
                airedStart = year,
                duration = if (isSeries) "" else runtime,
                alternativeTitles = listOfNotNull(
                    quality,
                    season,
                    episodes?.let { "$it EP" },
                    if (isSeries) null else runtime.takeIf { it.isNotBlank() },
                ).joinToString(" · "),
            )
        }.toList()

    // ------------------------------------------------------------------ http

    private data class Page(val body: String, val url: String)

    private suspend fun fetch(url: String, referer: String? = null): Page = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url)
            .header("User-Agent", USER_AGENT)
            .apply { if (referer != null) header("Referer", referer) }
            .build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code} for $url")
            Page(response.body?.string().orEmpty(), response.request.url.toString())
        }
    }

    private suspend fun post(url: String, form: FormBody, referer: String? = null): String = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url)
            .header("User-Agent", USER_AGENT)
            .apply { if (referer != null) header("Referer", referer) }
            .post(form)
            .build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code} for $url")
            response.body?.string().orEmpty()
        }
    }

    // ------------------------------------------------------------------ json

    private val moshi = Moshi.Builder().build()
    private val mapType = Types.newParameterizedType(Map::class.java, String::class.java, Any::class.java)
    private val mapAdapter = moshi.adapter<Map<String, Any?>>(mapType)

    private fun asMap(raw: String): Map<String, Any?> =
        mapAdapter.fromJson(raw) ?: emptyMap()

    private fun Map<*, *>.str(key: String): String? =
        this[key]?.toString()?.takeUnless { it == "null" }?.takeIf { it.isNotBlank() }

    // ------------------------------------------------------------------ listing cache (short-lived)

    private val listingCache = HashMap<String, Pair<Long, List<Anime>>>()
    private fun cached(key: String): List<Anime>? = synchronized(listingCache) {
        listingCache[key]?.takeIf { System.currentTimeMillis() - it.first < CACHE_MS }?.second
    }
    private fun remember(key: String, value: List<Anime>) = synchronized(listingCache) {
        listingCache[key] = System.currentTimeMillis() to value
    }

    companion object {
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Safari/537.36"
        const val SITE = "https://tv13.lk21official.cc"
        const val SERIES_SITE = "https://tv1.nontondrama.vip"
        const val SEARCH_API = "https://gudangvape.com"
        const val POSTER_BASE = "https://poster.assetsy.de/wp-content/uploads/"

        const val TYPE_MOVIE = "movie"
        const val TYPE_SERIES = "series"
        const val KIND_EPISODE = "ep"

        val GENRES = listOf(
            "action", "adventure", "animation", "biography", "comedy", "crime", "documentary", "drama",
            "family", "fantasy", "history", "horror", "musical", "mystery", "romance", "sci-fi", "sport",
            "thriller", "war", "western",
        )
        val COUNTRIES = listOf(
            "usa", "australia", "china", "france", "germany", "hong-kong", "india", "uk", "italy", "japan",
            "canada", "south-korea", "malaysia", "mexico", "philippines", "romania", "russia", "taiwan",
            "thailand",
        )

        private const val CACHE_MS = 60_000L
        private const val MAX_SERVERS = 4
        private val DOT_ALL = setOf(RegexOption.DOT_MATCHES_ALL)
        private val CARD = Regex("""<article.*?</article>""", DOT_ALL)

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .callTimeout(40, TimeUnit.SECONDS)
            .build()

        fun splitId(id: String): Pair<String, String> {
            val prefix = id.substringBefore(':', "").lowercase(Locale.ROOT)
            val kind = when (prefix) {
                TYPE_MOVIE, TYPE_SERIES, KIND_EPISODE -> prefix
                else -> TYPE_MOVIE
            }
            return kind to id.substringAfter(':', id)
        }

        private fun idFor(kind: String, slug: String) = "$kind:$slug"

        fun posterUrl(path: String): String = when {
            path.isBlank() -> ""
            path.startsWith("http") -> path
            else -> POSTER_BASE + path.trimStart('/')
        }

        // ---------------------------------------------------------- html helpers

        private val ISO_RUNTIME = Regex("""^PT(?:(\d+)H)?(?:(\d+)M)?""", RegexOption.IGNORE_CASE)

        /** "PT2H7M" -> "2j 7m"; anything unparseable stays blank. */
        fun isoRuntime(raw: String): String {
            val m = ISO_RUNTIME.find(raw.trim()) ?: return ""
            val h = m.groupValues[1].toIntOrNull() ?: 0
            val min = m.groupValues[2].toIntOrNull() ?: 0
            return listOfNotNull(
                h.takeIf { it > 0 }?.let { "${it}j" },
                min.takeIf { it > 0 }?.let { "${it}m" },
            ).joinToString(" ")
        }

        fun clean(text: String): String {
            val noTags = Regex("<[^>]+>").replace(text, " ")
            return unescape(noTags).replace(Regex("\\s+"), " ").trim()
        }

        private val NUMERIC_ENTITY = Regex("""&#(x?)([0-9a-fA-F]+);""")

        fun unescape(text: String): String = text
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&#039;", "'")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
            .replace(NUMERIC_ENTITY) { m ->
                val code = m.groupValues[2].toIntOrNull(if (m.groupValues[1].isNotEmpty()) 16 else 10)
                code?.let { String(Character.toChars(it)) } ?: m.value
            }

        private fun INFO_TAGS(html: String): List<String> {
            val block = Regex("""<div class="info-tag">(.*?)</div>""", DOT_ALL).find(html)?.groupValues?.get(1) ?: return emptyList()
            return Regex("""<span>(.*?)</span>""", DOT_ALL).findAll(block).map { clean(it.groupValues[1]) }.toList()
        }

        private fun labelled(html: String, label: String): String {
            val m = Regex("""<span>$label\s*: </span>(.*?)</p>""", DOT_ALL).find(html) ?: return ""
            return clean(m.groupValues[1])
        }
    }
}
