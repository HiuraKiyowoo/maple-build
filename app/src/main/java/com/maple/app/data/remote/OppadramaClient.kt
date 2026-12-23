package com.maple.app.data.remote

import com.maple.app.data.Anime
import com.maple.app.data.Episode
import com.maple.app.data.StreamSource
import com.maple.app.data.hasTitleMatchFor
import com.maple.app.data.rankByTitle
import com.maple.app.util.DebugLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/**
 * Third-source catalogue: Oppadrama (WordPress/Muvipro). It fills the gaps left by LK21 and the mirror,
 * especially Korean/foreign series and Indonesian films listed under their English titles.
 *
 * IDs: `oppa:<slug>` for a title page and `oppa-ep:<slug>` for a playable movie/episode post.
 */
class OppadramaClient(private val http: OkHttpClient) {

    private val helpers = MirrorClient(http)

    // ------------------------------------------------------------------ catalogue

    suspend fun search(query: String, page: Int = 0): List<Anime> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val seen = fetchSearch(q, page)
        if (seen.hasTitleMatchFor(q)) return seen.rankByTitle(q)
        if (page != 0) return emptyList()
        // Oppadrama often stores Indonesian films under an English title (Sekawan Limo -> Five Friends).
        // Quoted search only returns pages that actually mention the phrase, unlike the fuzzy normal search
        // which would happily answer "Paris in Bali" with "Emily in Paris".
        val quoted = fetchSearch("\"$q\"", 0)
        if (quoted.isNotEmpty()) return quoted
        return emptyList()
    }

    /** Catalogue listing by type ("Drama", "Movie", …), newest updates first. */
    suspend fun listing(type: String = "", page: Int = 0): List<Anime> {
        val t = URLEncoder.encode(type.trim(), "UTF-8")
        val url = buildString {
            append(SITE).append("/series/")
            if (page > 0) append("page/").append(page + 1).append("/")
            append("?")
            if (t.isNotBlank()) append("type=").append(t).append("&")
            append("order=update")
        }
        return parseCards(get(url)).distinctBy { it.id }
    }

    private suspend fun fetchSearch(query: String, page: Int): List<Anime> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val url = buildString {
            append(SITE).append("/?s=").append(encoded)
            if (page > 0) append("&paged=").append(page + 1)
        }
        return parseCards(get(url)).distinctBy { it.id }
    }

    suspend fun detail(id: String): Anime = load(slugOf(id)).anime

    suspend fun episodes(anime: Anime): List<Episode> = load(slugOf(anime.id)).episodes

    // ------------------------------------------------------------------ playback

    suspend fun streams(id: String): List<StreamSource> {
        var slug = slugOf(id)
        var pageUrl = "$SITE/$slug/"
        var html = get(pageUrl)
        if (parsePlayerOptions(html).isEmpty() && !html.contains("id=\"pembed\"")) {
            // A series landing page has no player of its own: use its first episode.
            val first = parseEpisodes(html, Anime(id = "oppa:$slug", title = slug))
                .firstOrNull() ?: throw IOException("no player for $id")
            slug = slugOf(first.id)
            pageUrl = "$SITE/$slug/"
            html = get(pageUrl)
        }
        val targets = playerTargets(html)
        DebugLog.log("oppa", "streams id=$id url=$pageUrl targets=${targets.map { it.label }}")
        if (targets.isEmpty()) throw IOException("no player for $id")

        val iframeTargets = targets.filter { it.iframe.isNotBlank() }
        val turboTargets = targets.filter { it.turboId.isNotBlank() }
        val resolved = coroutineScope {
            iframeTargets.map { target ->
                async {
                    runCatching { resolveIframe(target.iframe, pageUrl) }
                        .onFailure { if (it !is kotlinx.coroutines.CancellationException) {
                            DebugLog.log("oppa", "iframe gagal ${target.label} ${target.iframe}: ${it.message}")
                        } }
                        .getOrNull()
                }
            }.awaitAll()
        }.filterNotNull().flatten().distinctBy { it.url }
        if (resolved.isNotEmpty()) return resolved

        var failure: IOException? = null
        for (target in turboTargets) {
            try {
                val sources = resolveTurbo(target.turboId, pageUrl)
                if (sources.isNotEmpty()) return sources
            } catch (e: IOException) {
                DebugLog.log("oppa", "turbovip gagal ${target.turboId}: ${e.message}")
                failure = e
            }
        }
        throw failure ?: IOException("no stream for $id")
    }

    private suspend fun resolveIframe(iframe: String, referer: String): List<StreamSource> {
        val host = MirrorClient.hostOf(iframe)
        DebugLog.log("oppa", "resolve iframe=$iframe host=$host")
        if (host.contains("embedorigin.cc")) return resolveEmbedOrigin(iframe, referer)
        if (host.contains("icefile.biz.id")) throw IOException("icefile domain is dead")
        if (host.contains("abyss")) throw IOException("hydrax domain is dead")
        val embed = get(iframe, referer = referer)
        if (embed.contains("_juicycodes")) return helpers.resolveJuicy(embed, host)
        if (embed.contains("eval(function(p,a,c,k,e,d)")) {
            helpers.resolvePacked(embed, iframe)?.let { return it }
        }
        val direct = M3U8.find(embed)?.value?.replace("\\/", "/")
        if (direct != null) {
            return listOf(StreamSource(direct, "Auto", host, "application/x-mpegURL"))
        }
        throw IOException("unsupported player: $host")
    }

    private suspend fun resolveEmbedOrigin(iframe: String, referer: String): List<StreamSource> {
        val code = Regex("""/e/([A-Za-z0-9]+)""").find(iframe)?.groupValues?.get(1)
            ?: throw IOException("embedorigin: no code")
        val base = "https://embedorigin.cc/e/$code"
        val page = get(base, referer = referer)
        val first = parseSoPlay(page)
        first?.sources()?.takeIf { it.isNotEmpty() }?.let { return it }
        val ad = first?.ad.orEmpty()
        val view = first?.view.orEmpty()
        if (ad.isNotBlank()) {
            // The player only releases the HLS URL after a same-origin check-in beat.
            val session = "maple" + System.currentTimeMillis().toString(36)
            val body = buildString {
                append("{")
                append("\"session\":\"").append(session).append("\",")
                append("\"watched_sec\":0,")
                append("\"adblock\":false,")
                append("\"ref\":\"").append(jsonEscape(referer)).append("\",")
                append("\"pos\":0,\"len\":0,")
                append("\"view\":\"").append(jsonEscape(view)).append("\"}")
            }
            post("$ORIGIN/app/v1/play/$code/beat", body, referer = "$ORIGIN/e/$code")
            val url = buildString {
                append(base)
                append("?ref=").append(URLEncoder.encode(referer, "UTF-8"))
                append("&ad=").append(URLEncoder.encode(ad, "UTF-8"))
                append("&view=").append(URLEncoder.encode(view, "UTF-8"))
            }
            val second = get(url, referer = referer)
            val play = parseSoPlay(second)
            val sources = play?.sources().orEmpty()
            if (sources.isNotEmpty()) return sources
            throw IOException("embedorigin: ${play?.error ?: first?.error ?: "no stream"}")
        }
        throw IOException("embedorigin: ${first?.error ?: "no stream"}")
    }

    private suspend fun resolveTurbo(id: String, referer: String): List<StreamSource> {
        val html = get("https://emturbovid.com/t/$id", referer = referer)
        val url = Regex("""urlPlay\s*=\s*['"]([^'"]+)""").find(html)?.groupValues?.get(1)
            ?: throw IOException("turbovip: no urlPlay")
        return listOf(StreamSource(url, "Auto", "TurboVIP", "application/x-mpegURL"))
    }

    // ------------------------------------------------------------------ parsing

    internal fun parseCards(html: String): List<Anime> = ARTICLE.findAll(html).mapNotNull { match ->
        val art = match.value
        val heading = HEADLINE.find(art)?.groupValues?.get(1) ?: return@mapNotNull null
        val title = Lk21Client.clean(heading).ifBlank { return@mapNotNull null }
        val href = CARD_HREF.find(art)?.groupValues?.get(1)
            ?: HREF.find(art)?.groupValues?.get(1)
            ?: return@mapNotNull null
        val slug = href.trimEnd('/').substringAfterLast('/')
        if (slug.isBlank()) return@mapNotNull null
        val poster = POSTER.find(art)?.groupValues?.get(1).orEmpty()
        val type = CARD_TYPE.find(art)?.groupValues?.get(1)?.trim()?.let(::cleanCardType).orEmpty()
            .ifBlank { "Movie" }
        val status = CARD_STATUS.find(art)?.groupValues?.get(1)?.trim().orEmpty()
        val year = Regex("""\(((?:19|20)\d{2})\)""").find(title)?.groupValues?.get(1).orEmpty()
        Anime(
            id = ID_PREFIX + slug,
            title = title,
            poster = poster,
            cover = poster,
            type = type,
            year = year,
            airedStart = year,
            status = status,
        )
    }.toList()

    internal fun parseDetail(html: String, slug: String): Anime {
        val title = H1.find(html)?.groupValues?.get(1)?.let(Lk21Client::clean)
            ?.takeIf { it.isNotBlank() }
            ?: OG_TITLE.find(html)?.groupValues?.get(1)?.let(Lk21Client::clean)
                ?.substringBefore(" Subtitle Indonesia")
                ?.takeIf { it.isNotBlank() }
            ?: slug.replace('-', ' ')
        val poster = OG_IMAGE.find(html)?.groupValues?.get(1).orEmpty()
        val rows = episodeRows(html)
        val tipe = labelled(html, "Tipe")
        val isMovie = tipe.equals("Movie", true) ||
            (rows.size == 1 && rows.first().number.toIntOrNull() == null)
        val year = Regex("""\(((?:19|20)\d{2})\)""").find(title)?.groupValues?.get(1)
            ?: Regex("""\b(19|20)\d{2}\b""").find(labelled(html, "Dirilis"))?.value
            ?: ""
        val genresBlock = GENXED.find(html)?.groupValues?.get(1).orEmpty()
        val genres = TAG_LINK.findAll(genresBlock).map { Lk21Client.clean(it.groupValues[1]) }
            .filter { it.isNotBlank() }.distinct().toList()
        val synopsisBlock = SYNOPSIS.find(html)?.groupValues?.get(1).orEmpty()
        val synopsis = SYNOPSIS_P.find(synopsisBlock)?.groupValues?.get(1)?.let(Lk21Client::clean)
            ?.substringBefore("Judul Lainnya:")
            ?.trim()
            .orEmpty()
        val alt = ALT_TITLE.find(html)?.groupValues?.get(1)?.let(Lk21Client::clean).orEmpty()
        val castBlock = CAST_BLOCK.find(html)?.groupValues?.get(1).orEmpty()
        val cast = TAG_LINK.findAll(castBlock).map { Lk21Client.clean(it.groupValues[1]) }
            .filter { it.isNotBlank() }.toList()
        val rating = RATING.find(html)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
        val trailer = TRAILER.find(html)?.groupValues?.get(1).orEmpty()
        return Anime(
            id = ID_PREFIX + slug,
            title = title,
            synopsis = synopsis,
            alternativeTitles = alt,
            poster = poster,
            cover = poster,
            type = if (isMovie) "Movie" else "Series",
            year = year,
            airedStart = year,
            status = labelled(html, "Status").ifBlank { if (isMovie) "Completed" else "" },
            rating = rating,
            genres = genres,
            cast = cast,
            duration = labelled(html, "Durasi"),
            trailer = trailer,
        )
    }

    internal fun parseEpisodes(html: String, anime: Anime): List<Episode> =
        episodeRows(html).mapIndexed { index, row ->
            val numeric = row.number.toDoubleOrNull()
            val number = when {
                numeric != null -> if (numeric % 1.0 == 0.0) numeric.toInt().toString() else numeric.toString()
                anime.type == "Movie" -> "1"
                else -> (index + 1).toString()
            }
            Episode(
                id = EP_PREFIX + row.slug,
                number = number,
                title = row.title.ifBlank { anime.title },
                thumbnail = anime.poster,
                releaseDate = row.date,
            )
        }.sortedWith(compareBy<Episode> { it.sortKey }.thenBy { it.number })

    private data class EpisodeRow(
        val slug: String,
        val number: String,
        val title: String,
        val date: String,
    )

    private fun episodeRows(html: String): List<EpisodeRow> {
        val list = EPLISTER.find(html)?.groupValues?.get(1) ?: return emptyList()
        return LI.findAll(list).mapNotNull { m ->
            val li = m.value
            val href = HREF.find(li)?.groupValues?.get(1) ?: return@mapNotNull null
            val slug = href.trimEnd('/').substringAfterLast('/')
            if (slug.isBlank()) return@mapNotNull null
            EpisodeRow(
                slug = slug,
                number = EPL_NUM.find(li)?.groupValues?.get(1)?.let(Lk21Client::clean).orEmpty(),
                title = EPL_TITLE.find(li)?.groupValues?.get(1)?.let(Lk21Client::clean).orEmpty(),
                date = EPL_DATE.find(li)?.groupValues?.get(1)?.let(Lk21Client::clean).orEmpty(),
            )
        }.toList()
    }

    internal data class PlayerOption(val name: String, val html: String)

    internal fun parsePlayerOptions(html: String): List<PlayerOption> {
        val select = SELECT_MIRROR.find(html)?.value ?: return emptyList()
        return OPTION.findAll(select).mapNotNull { m ->
            val decoded = runCatching {
                String(MirrorClient.base64Url(m.groupValues[1]), Charsets.UTF_8)
            }.getOrNull() ?: return@mapNotNull null
            if (!decoded.contains("iframe", true) && !decoded.contains("http", true) &&
                !decoded.contains("TurboVIP", true)
            ) return@mapNotNull null
            PlayerOption(Lk21Client.clean(m.groupValues[2]), decoded)
        }.toList()
    }

    internal data class PlayerTarget(val label: String, val iframe: String = "", val turboId: String = "")

    internal fun playerTargets(html: String): List<PlayerTarget> {
        val out = mutableListOf<PlayerTarget>()
        val seenIframes = mutableSetOf<String>()
        val seenTurbo = mutableSetOf<String>()

        fun addDecoded(label: String, markup: String) {
            IFRAME.findAll(markup).forEach { match ->
                val url = match.groupValues[1].trim()
                if (url.isNotBlank() && seenIframes.add(url)) out += PlayerTarget(label, iframe = url)
            }
            TURBO.findAll(markup).forEach { match ->
                val id = match.groupValues[1].trim()
                if (id.isNotBlank() && seenTurbo.add(id)) out += PlayerTarget(label, turboId = id)
            }
        }

        parsePlayerOptions(html).forEach { addDecoded(it.name, it.html) }
        val primary = PEMBED.find(html)?.groupValues?.get(1).orEmpty()
        if (primary.isNotBlank()) addDecoded("TurboVIP", primary)
        return out
    }

    internal data class SoPlay(
        val hls: String,
        val mp4: String,
        val ad: String,
        val view: String,
        val error: String,
    ) {
        fun sources(): List<StreamSource> = buildList {
            if (hls.isNotBlank()) add(StreamSource(unescapeSlash(hls), "Auto", "Origin", "application/x-mpegURL"))
            if (mp4.isNotBlank()) add(StreamSource(unescapeSlash(mp4), "Auto", "Origin", null))
        }
    }

    internal fun parseSoPlay(html: String): SoPlay? {
        val script = SO_PLAY.find(html)?.groupValues?.get(1) ?: return null
        return SoPlay(
            hls = jsonField(script, "hls"),
            mp4 = jsonField(script, "mp4"),
            ad = jsonField(script, "ad"),
            view = jsonField(script, "view"),
            error = jsonField(script, "error"),
        )
    }

    // ------------------------------------------------------------------ http + cache

    private data class Loaded(val anime: Anime, val episodes: List<Episode>)

    private val pageCache = ConcurrentHashMap<String, Pair<Long, String>>()

    private suspend fun load(slug: String): Loaded {
        val now = System.currentTimeMillis()
        val cached = pageCache[slug]?.takeIf { now - it.first < PAGE_CACHE_MS }?.second
        val html = cached ?: get("$SITE/$slug/").also { pageCache[slug] = now to it }
        val anime = parseDetail(html, slug)
        return Loaded(anime, parseEpisodes(html, anime))
    }

    private suspend fun post(url: String, json: String, referer: String) {
        withContext(Dispatchers.IO) {
            val request = Request.Builder().url(url)
                .header("User-Agent", Lk21Client.USER_AGENT)
                .header("Referer", referer)
                .header("Origin", ORIGIN)
                .post(json.toRequestBody(JSON_MEDIA))
                .build()
            http.newCall(request).execute().use { response ->
                response.body?.string()
                if (!response.isSuccessful) {
                    DebugLog.log("http", "POST $url -> ${response.code}")
                    throw IOException("HTTP ${response.code} for $url")
                }
            }
        }
    }

    private suspend fun get(url: String, referer: String = "$SITE/"): String = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url)
            .header("User-Agent", Lk21Client.USER_AGENT)
            .header("Referer", referer)
            .build()
        http.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                DebugLog.log("http", "GET $url -> ${response.code} ${body.take(300)}")
                throw IOException("HTTP ${response.code} for $url")
            }
            body
        }
    }

    companion object {
        const val SITE = "https://v3.oppadrama.cc"
        const val ORIGIN = "https://embedorigin.cc"
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        const val ID_PREFIX = "oppa:"
        const val EP_PREFIX = "oppa-ep:"

        fun isOppadramaId(id: String): Boolean =
            id.startsWith(ID_PREFIX, ignoreCase = true) || id.startsWith(EP_PREFIX, ignoreCase = true)

        fun isOppadramaEpisodeId(id: String): Boolean =
            id.startsWith(EP_PREFIX, ignoreCase = true)

        internal fun slugOf(id: String): String =
            id.substringAfter(':').trim('/')

        private const val PAGE_CACHE_MS = 60_000L
        private val DOT_ALL = setOf(RegexOption.DOT_MATCHES_ALL)

        private val ARTICLE = Regex("""<article class="bs".*?</article>""", DOT_ALL)
        private val HEADLINE = Regex("""<h2[^>]*itemprop="headline"[^>]*>(.*?)</h2>""", DOT_ALL)
        private val CARD_HREF = Regex("""<a[^>]+href="([^"]+)"[^>]*itemprop="url"""")
        private val HREF = Regex("""href="([^"]+)"""")
        private val POSTER = Regex("""<img[^>]+(?:data-src|src)="([^"]+)"""")
        private val CARD_TYPE = Regex("""<div class="typez[^"]*">([^<]+)""")
        private val CARD_STATUS = Regex("""<span class="epx">([^<]+)""")
        private val H1 = Regex("""<h1[^>]*itemprop="name"[^>]*>(.*?)</h1>""", DOT_ALL)
        private val OG_TITLE = Regex("""<meta property="og:title" content="([^"]*)"""")
        private val OG_IMAGE = Regex("""<meta property="og:image" content="([^"]*)"""")
        private val GENXED = Regex("""<div class="genxed">(.*?)</div>""", DOT_ALL)
        private val TAG_LINK = Regex("""<a[^>]+rel="tag"[^>]*>(.*?)</a>""", DOT_ALL)
        private val SYNOPSIS = Regex(
            """<div class="entry-content"[^>]*>(.*?)</div>""",
            DOT_ALL,
        )
        private val SYNOPSIS_P = Regex("""<p>(.*?)</p>""", DOT_ALL)
        private val ALT_TITLE = Regex("""Judul Lainnya:\s*</strong>\s*(.*?)</em>""", DOT_ALL)
        private val CAST_BLOCK = Regex("""<b>Artis:</b>(.*?)</span>""", DOT_ALL)
        private val RATING = Regex("""itemprop="ratingValue" content="([\d.]+)"""")
        private val TRAILER = Regex("""<iframe[^>]+src="(https://www\.youtube\.com/embed/[^"]+)"""")
        private val EPLISTER = Regex("""<div class="eplister".*?<ul>(.*?)</ul>""", DOT_ALL)
        private val LI = Regex("""<li[^>]*>.*?</li>""", DOT_ALL)
        private val EPL_NUM = Regex("""class="epl-num">(.*?)</div>""", DOT_ALL)
        private val EPL_TITLE = Regex("""class="epl-title">(.*?)</div>""", DOT_ALL)
        private val EPL_DATE = Regex("""class="epl-date">(.*?)</div>""", DOT_ALL)
        private val SELECT_MIRROR = Regex("""<select[^>]*class="mirror"[^>]*>(.*?)</select>""", DOT_ALL)
        private val OPTION = Regex("""<option[^>]*value="([^"]+)"[^>]*>(.*?)</option>""", DOT_ALL)
        private val IFRAME = Regex("""<iframe[^>]+src=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        private val PEMBED = Regex("""id="pembed"[^>]*>(.*?)</div>""", DOT_ALL)
        private val TURBO = Regex("""\[TurboVIP[^\]]*id=['"]([^'"]+)['"]""", RegexOption.IGNORE_CASE)
        private val SO_PLAY = Regex(
            """<script id="so-play" type="application/json">(.*?)</script>""",
            DOT_ALL,
        )
        private val M3U8 = Regex("""https?://[^"'\s\\]+\.m3u8[^"'\s\\]*""")

        private fun unescapeSlash(text: String): String =
            text.replace("\\/", "/").replace("\\\"", "\"")

        private fun jsonField(script: String, name: String): String {
            val m = Regex("\"" + Regex.escape(name) + "\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"")
                .find(script) ?: return ""
            return unescapeSlash(m.groupValues[1])
        }

        private fun jsonEscape(text: String): String =
            text.replace("\\", "\\\\").replace("\"", "\\\"")

        private fun cleanCardType(raw: String): String = when (raw.trim().lowercase()) {
            "series", "drama", "tv" -> "Series"
            else -> raw.trim().replaceFirstChar { it.uppercase() }
        }

        private fun labelled(html: String, label: String): String {
            val m = Regex("""<b>${Regex.escape(label)}:</b>\s*([^<]*)""").find(html) ?: return ""
            return Lk21Client.clean(m.groupValues[1])
        }
    }
}
