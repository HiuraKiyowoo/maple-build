package com.maple.app.data.remote

import com.maple.app.data.Anime
import com.maple.app.data.Episode
import com.maple.app.data.StreamSource
import com.maple.app.util.DebugLog
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.math.BigInteger
import java.net.URI
import java.net.URLEncoder
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Fallback catalogue: an LK21 mirror running WordPress/Muvipro. It is only consulted when the main source
 * returns no match (typically Indonesian films, which the main LK21 site refuses).
 *
 * Each post embeds a third-party player, and different posts use different ones: Byse (captcha proof-of-work,
 * then an AES-256-GCM encrypted playback payload), a juicycodes player whose config is an obfuscated inline
 * script, or a p2p player that resolves its code through a small JSON API. The mirror base URL is read from a
 * small remote config so a dead domain can be swapped without shipping a new APK.
 */
class MirrorClient(private val http: OkHttpClient) {

    // ------------------------------------------------------------------ catalogue

    /** Search on the mirror. IDs are `mirror:<slug>` so they never collide with the main source. */
    suspend fun search(query: String, page: Int = 0): List<Anime> {
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        val url = buildString {
            append(base()).append("/?s=").append(q)
            if (page > 0) append("&paged=").append(page + 1)
        }
        return parseCards(get(url)).filterNot { it.genres.any(::isAdultCategory) }.distinctBy { it.id }
    }

    suspend fun detail(id: String): Anime {
        val slug = slugOf(id)
        return parseDetail(get("${base()}/$slug/"), slug)
    }

    /** The mirror is a movie site: one title is one playable item. */
    fun episodes(anime: Anime) = listOf(
        Episode(
            id = anime.id,
            number = "1",
            title = anime.title,
            thumbnail = anime.poster,
        ),
    )

    // ------------------------------------------------------------------ playback

    /** Resolves the HLS sources behind whichever player the mirror post embeds. */
    suspend fun streams(id: String): List<StreamSource> {
        val slug = slugOf(id)
        val pageUrl = "${base()}/$slug/"
        val cached = cachedPage(slug)
        val html = cached ?: get(pageUrl).also { rememberPage(slug, it) }
        val iframes = iframesOf(html)
        DebugLog.log("mirror", "streams id=$id url=$pageUrl cached=${cached != null} html=${html.length} iframes=$iframes")
        if (iframes.isEmpty()) throw IOException("no player for $id")
        var failure: IOException? = null
        for (iframe in iframes) {
            try {
                val sources = resolveIframe(iframe, pageUrl)
                if (sources.isNotEmpty()) return sources
            } catch (e: IOException) {
                DebugLog.log("mirror", "iframe gagal $iframe: ${e.message}")
                failure = e
            }
        }
        throw failure ?: IOException("no stream for $id")
    }

    /** A post can embed several players; each host resolves its own way. */
    private suspend fun resolveIframe(iframe: String, referer: String): List<StreamSource> {
        val host = hostOf(iframe)
        DebugLog.log("mirror", "resolve iframe=$iframe host=$host")
        if (host.endsWith(BYSE_HOST)) {
            val code = BYSE_CODE.find(iframe)?.groupValues?.get(1)
                ?: throw IOException("no video code for $iframe")
            return resolveByse(code, iframe)
        }
        val embed = get(iframe, referer = referer)
        if (embed.contains(JUICY_MARKER)) return resolveJuicy(embed, host)
        if (embed.contains(PACKED_MARKER)) resolvePacked(embed, iframe)?.let { return it }
        resolveP2p(iframe)?.let { return it }
        throw IOException("unsupported player: $host")
    }

    /**
     * Older VidHide-style embeds ship a JW Player config inside a Dean Edwards packer
     * (`eval(function(p,a,c,k,e,d)...`). Unpacking it exposes the HLS links: hls3/hls2 are the real
     * CDN playlists, while hls4 is sometimes a decoy playlist of ad images on tiktokcdn. Probe the
     * candidates in preference order and skip anything that is not a real HLS playlist.
     */
    internal suspend fun resolvePacked(embed: String, embedUrl: String): List<StreamSource>? {
        val script = PACKED.find(embed)?.value ?: return null
        val unpacked = unpackPacked(script)
        val scheme = embedUrl.substringBefore("://", "https")
        val origin = "$scheme://" + embedUrl.substringAfter("://").substringBefore('/')
        val candidates = packedStreamUrls(unpacked, origin)
        if (candidates.isEmpty()) return null
        val url = candidates.firstOrNull { looksLikeHls(it, embedUrl) } ?: candidates.first()
        DebugLog.log("packed", "embed=$embedUrl candidates=$candidates picked=$url")
        return listOf(
            StreamSource(
                url = url,
                quality = "Auto",
                server = hostOf(embedUrl),
                mime = "application/x-mpegURL",
            ),
        )
    }

    /** Lower-priority probe client so a dead CDN does not hold the player on the loading screen. */
    private val probeHttp: OkHttpClient by lazy {
        http.newBuilder().callTimeout(8, TimeUnit.SECONDS).build()
    }

    /** True when [url] serves an HLS master/variant with real segments, not a decoy image playlist. */
    private suspend fun looksLikeHls(url: String, referer: String): Boolean = withContext(Dispatchers.IO) {
        fun fetch(target: String): String? = runCatching {
            val request = Request.Builder().url(target).header("Referer", referer).build()
            probeHttp.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val body = response.body ?: return@use null
                val out = StringBuilder()
                body.charStream().use { reader ->
                    val buffer = CharArray(1024)
                    while (out.length < 4096) {
                        val n = reader.read(buffer, 0, minOf(buffer.size, 4096 - out.length))
                        if (n < 0) break
                        out.append(buffer, 0, n)
                    }
                }
                out.toString()
            }
        }.getOrNull()

        val master = fetch(url) ?: return@withContext false
        if (!master.contains("#EXTM3U") || isDecoyPlaylist(master)) return@withContext false
        val next = master.lineSequence().map { it.trim() }
            .firstOrNull { it.isNotEmpty() && !it.startsWith("#") }
        if (next == null) return@withContext master.contains("#EXTINF")
        val variantUrl = runCatching { URI(url).resolve(next).toString() }.getOrNull()
            ?: return@withContext false
        val variant = fetch(variantUrl) ?: return@withContext false
        if (!variant.contains("#EXTM3U") || isDecoyPlaylist(variant)) return@withContext false
        variant.lineSequence().any { it.trim().isNotEmpty() && !it.trim().startsWith("#") }
    }

    /**
     * juicycodes embeds carry their player config as an obfuscated string: base64, then a symbol alphabet,
     * then 4-digit groups holding `charCode + salt`, where the salt comes from the last three characters.
     * Decoding yields a JS object literal whose `sources.src` is the HLS master playlist.
     */
    internal fun resolveJuicy(embed: String, host: String): List<StreamSource> {
        val call = JUICY_CALL.find(embed)?.groupValues?.get(1)
            ?: throw IOException("juicy: no payload")
        val payload = JUICY_PART.findAll(call).joinToString("") { it.groupValues[1] }
        val config = decodeJuicy(payload)
        val sources = runCatching { json(config.substring(config.indexOf('{'))) }.getOrNull()
            ?.get("sources") as? Map<*, *>
        val url = sources?.str("src") ?: JUICY_SRC.find(config)?.groupValues?.get(1)?.replace("\\/", "/")
            ?: throw IOException("juicy: no stream")
        val type = sources?.str("type") ?: JUICY_TYPE.find(config)?.groupValues?.get(1)
        DebugLog.log("juicy", "host=$host url=$url type=$type")
        return listOf(
            StreamSource(
                url = url,
                quality = "Auto",
                server = host,
                mime = hlsMime(type) ?: if (url.contains(".m3u8", true)) "application/x-mpegURL" else null,
            ),
        )
    }

    /** p2p players keep a short code in the URL fragment and resolve it to a stream through a JSON API. */
    private suspend fun resolveP2p(iframe: String): List<StreamSource>? {
        val host = hostOf(iframe)
        val code = iframe.substringAfter('#', "").trim()
        if (code.isEmpty()) return null
        val raw = runCatching {
            get(
                "https://$host/api/public/resolve?file1=$code&host=$host",
                extraHeaders = mapOf("X-Forwarded-Host" to host),
            )
        }.onFailure {
            DebugLog.log("p2p", "gagal host=$host code=$code: ${it.message}")
        }.getOrNull() ?: return null
        val url = json(raw).str("url")
        if (url == null) {
            DebugLog.log("p2p", "tanpa url host=$host code=$code body=${raw.take(200)}")
            return null
        }
        DebugLog.log("p2p", "ok host=$host code=$code url=$url")
        return listOf(
            StreamSource(
                url = url,
                quality = "Auto",
                server = host,
                mime = if (url.contains(".m3u8", true)) "application/x-mpegURL" else null,
            ),
        )
    }

    private suspend fun resolveByse(code: String, referer: String): List<StreamSource> {
        val api = BYSE_BASE
        // Byse rejects its API unless the call carries same-origin fetch metadata, then wants a
        // device attestation (P-256 challenge signature + browser fingerprint) before playback.
        val fingerprint = attestByse(api, referer)
        val captchaRaw = postJson(
            "$api/api/videos/$code/embed/captcha",
            mapAdapter.toJson(mapOf("fingerprint" to fingerprint)),
            referer,
        )
        val captcha = json(captchaRaw)
        val nonce = captcha.str("pow_nonce") ?: throw IOException("captcha: no nonce")
        val difficulty = intOf(captcha["pow_difficulty"]) ?: 0
        val powToken = captcha.str("pow_token") ?: throw IOException("captcha: no token")
        DebugLog.log("byse", "captcha code=$code difficulty=$difficulty nonce=${nonce.take(12)}")
        val solution = MirrorPow.solve(nonce, difficulty) ?: throw IOException("captcha: pow timed out")
        val verifyRaw = postJson(
            "$api/api/videos/$code/embed/captcha/verify",
            mapAdapter.toJson(
                mapOf(
                    "pow_token" to powToken,
                    "solution" to solution,
                    "fingerprint" to fingerprint,
                ),
            ),
            referer,
        )
        val verified = json(verifyRaw)
        val token = verified.str("token") ?: throw IOException("captcha: rejected")
        DebugLog.log("byse", "verify code=$code status=${verified.str("status")} reason=${verified.str("reason")}")
        val playbackRaw = postJson(
            "$api/api/videos/$code/embed/playback",
            mapAdapter.toJson(mapOf("fingerprint" to fingerprint)),
            referer,
            token,
        )
        val playback = json(playbackRaw)["playback"] as? Map<*, *> ?: throw IOException("playback: empty")
        val plain = decryptPlayback(playback.asStringMap())
        val sources = json(plain)["sources"] as? List<*> ?: return emptyList()
        DebugLog.log("byse", "playback code=$code plain=${plain.take(400)}")
        return sources.mapNotNull { row ->
            val m = row as? Map<*, *> ?: return@mapNotNull null
            val url = m.str("url") ?: return@mapNotNull null
            val height = (m["height"] as? Number)?.toInt() ?: 0
            val label = m.str("label") ?: if (height > 0) "${height}p" else "Auto"
            StreamSource(
                url = url,
                quality = label,
                server = "Byse",
                mime = hlsMime(m.str("mime_type")),
            )
        }.distinctBy { it.url }
    }

    /**
     * The playback payload is encrypted with a key assembled from two of the 30 key parts: the one at
     * `version - 1` and the one at `30 - version`. Payload and IV are base64url.
     */
    internal fun decryptPlayback(playback: Map<String, Any?>): String {
        val version = (playback["version"] as? Number)?.toInt()
            ?: playback["version"]?.toString()?.toIntOrNull()
            ?: 1
        val parts = playback["key_parts"] as? List<*> ?: throw IOException("playback: no key parts")
        val first = parts.getOrNull(version - 1)?.toString() ?: throw IOException("playback: key part ${version - 1}")
        val second = parts.getOrNull(30 - version)?.toString() ?: throw IOException("playback: key part ${30 - version}")
        val key = base64Url(first) + base64Url(second)
        if (key.size != 32) throw IOException("playback: bad key size ${key.size}")
        val iv = base64Url(playback["iv"]?.toString() ?: throw IOException("playback: no iv"))
        val payload = base64Url(playback["payload"]?.toString() ?: throw IOException("playback: no payload"))
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(payload), Charsets.UTF_8)
    }

    // ------------------------------------------------------------------ html parsing

    internal fun parseCards(html: String): List<Anime> = ARTICLE.findAll(html).mapNotNull { match ->
        val art = match.value
        val heading = CARD_HEADING.find(art)?.groupValues?.get(1) ?: return@mapNotNull null
        val href = HREF.find(heading)?.groupValues?.get(1) ?: return@mapNotNull null
        val title = Lk21Client.clean(heading.replace(HREF, "")).ifBlank { return@mapNotNull null }
        val poster = IMG.find(art)?.groupValues?.get(1).orEmpty()
        val genres = CATEGORY.findAll(art).map { Lk21Client.clean(it.groupValues[1]) }
            .filter { it.isNotBlank() }.toList()
        val slug = href.trimEnd('/').substringAfterLast('/')
        if (slug.isBlank()) return@mapNotNull null
        Anime(
            id = ID_PREFIX + slug,
            title = title,
            poster = poster,
            cover = poster,
            type = "Movie",
            genres = genres,
        )
    }.toList()

    internal fun parseDetail(html: String, slug: String): Anime {
        val title = H1.find(html)?.groupValues?.get(1)?.let(Lk21Client::clean)
            ?.takeIf { it.isNotBlank() }
            ?: OG_TITLE.find(html)?.groupValues?.get(1)?.let(Lk21Client::clean)
                ?.substringAfter("Nonton ")?.substringBefore(" Sub Indo")
                ?.takeIf { it.isNotBlank() }
            ?: slug.replace('-', ' ')
        val poster = OG_IMAGE.find(html)?.groupValues?.get(1).orEmpty()
        val year = YEAR_BLOCK.find(html)?.groupValues?.get(1)?.let { YEAR_LINK.find(it)?.groupValues?.get(1) }
            ?: AIRED_YEAR.find(html)?.groupValues?.get(1)
            ?: ""
        val genres = GENRE_BLOCK.find(html)?.groupValues?.get(1)
            ?.let { block -> CATEGORY.findAll(block).map { Lk21Client.clean(it.groupValues[1]) }.toList() }
            .orEmpty()
        return Anime(
            id = ID_PREFIX + slug,
            title = title,
            poster = poster,
            cover = poster,
            type = "Movie",
            year = year,
            airedStart = year,
            status = "Complete",
            genres = genres,
        )
    }

    // ------------------------------------------------------------------ http

    private suspend fun get(
        url: String,
        referer: String? = null,
        extraHeaders: Map<String, String> = emptyMap(),
    ): String = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url)
            .header("User-Agent", Lk21Client.USER_AGENT)
            .apply {
                if (referer != null) header("Referer", referer)
                extraHeaders.forEach { (name, value) -> header(name, value) }
            }
            .build()
        http.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                DebugLog.log("http", "GET $url -> ${response.code} ${body.take(300)}")
                throw IOException("HTTP ${response.code} for $url: ${body.take(160)}")
            }
            body
        }
    }

    /** Challenges and attests a throwaway P-256 device key, returning the fingerprint body field. */
    private suspend fun attestByse(api: String, referer: String): Map<String, Any?> {
        val challenge = json(postJson("$api/api/videos/access/challenge", null, referer))
        val nonce = challenge.str("nonce") ?: throw IOException("attest: no nonce")
        val challengeId = challenge.str("challenge_id") ?: throw IOException("attest: no challenge")
        val keys = KeyPairGenerator.getInstance("EC").apply {
            initialize(ECGenParameterSpec("secp256r1"))
        }.generateKeyPair()
        val der = Signature.getInstance("SHA256withECDSA").run {
            initSign(keys.private)
            update(nonce.toByteArray(Charsets.UTF_8))
            sign()
        }
        val publicKey = keys.public as ECPublicKey
        val publicJwk = mapOf(
            "kty" to "EC",
            "crv" to "P-256",
            "x" to base64UrlEncode(fixed32(publicKey.w.affineX)),
            "y" to base64UrlEncode(fixed32(publicKey.w.affineY)),
        )
        val random = SecureRandom()
        fun randomHash() = base64UrlEncode(ByteArray(32).also(random::nextBytes))
        val client = mapOf(
            "user_agent" to Lk21Client.USER_AGENT,
            "brand_full_versions" to listOf(
                mapOf("brand" to "Chromium", "version" to "126"),
                mapOf("brand" to "Not.A/Brand", "version" to "24"),
                mapOf("brand" to "Android WebView", "version" to "126"),
            ),
            "platform" to "Android",
            "pixel_ratio" to 2.625,
            "screen_width" to 1080,
            "screen_height" to 2340,
            "color_depth" to 24,
            "languages" to listOf("en-US", "en"),
            "timezone" to "Asia/Jakarta",
            "hardware_concurrency" to Runtime.getRuntime().availableProcessors(),
            "device_memory" to 4,
            "touch_points" to 5,
            "webgl_vendor" to "Qualcomm",
            "webgl_renderer" to "Adreno (TM) 640",
            "canvas_hash" to randomHash(),
            "audio_hash" to randomHash(),
            "webgl_params_hash" to randomHash(),
            "fonts_hash" to randomHash(),
            "codecs_hash" to randomHash(),
            "media_devices" to "ai1ao1vi1",
            "pointer_type" to "touch",
            "extra" to mapOf("vendor" to "Google Inc.", "appVersion" to Lk21Client.USER_AGENT),
        )
        val body = mapAdapter.toJson(
            mapOf(
                "viewer_id" to "",
                "device_id" to "",
                "challenge_id" to challengeId,
                "nonce" to nonce,
                "signature" to base64UrlEncode(ecdsaDerToRaw(der)),
                "public_key" to publicJwk,
                "client" to client,
                "storage" to emptyMap<String, Any?>(),
                "attributes" to mapOf("entropy" to "high"),
            ),
        )
        val attested = json(postJson("$api/api/videos/access/attest", body, referer))
        val token = attested.str("token") ?: throw IOException("attest: no token")
        DebugLog.log(
            "byse",
            "attest challenge=$challengeId confidence=${attested["confidence"]} viewer=${attested.str("viewer_id")}",
        )
        return mapOf(
            "token" to token,
            "viewer_id" to attested.str("viewer_id").orEmpty(),
            "device_id" to attested.str("device_id").orEmpty(),
            "confidence" to ((attested["confidence"] as? Number)?.toDouble() ?: 0.0),
        )
    }

    private suspend fun postJson(
        url: String,
        body: String?,
        referer: String?,
        captchaToken: String? = null,
    ): String = withContext(Dispatchers.IO) {
        val payload = body?.toRequestBody(JSON) ?: ByteArray(0).toRequestBody(null)
        val request = Request.Builder().url(url)
            .header("User-Agent", Lk21Client.USER_AGENT)
            .header("Accept", "*/*")
            .header("Accept-Language", "en-US,en;q=0.9")
            .header("Origin", BYSE_BASE)
            .header("Sec-Fetch-Site", "same-origin")
            .header("Sec-Fetch-Mode", "cors")
            .header("Sec-Fetch-Dest", "empty")
            .apply {
                if (body != null) header("Content-Type", "application/json")
                if (referer != null) header("Referer", referer)
                if (captchaToken != null) header("X-Captcha-Token", captchaToken)
            }
            .post(payload)
            .build()
        http.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                DebugLog.log("http", "POST $url -> ${response.code} ${text.take(300)}")
                throw IOException("HTTP ${response.code} for $url: ${text.take(160)}")
            }
            text
        }
    }

    // ------------------------------------------------------------------ config + cache

    private var baseCache: String? = null

    private suspend fun base(): String {
        baseCache?.let { return it }
        val remote = runCatching { get(CONFIG_URL) }.getOrNull()
            ?.let { MIRROR_BASE.find(it)?.groupValues?.get(1) }
        return (remote ?: DEFAULT_BASE).trim().trimEnd('/').also { baseCache = it }
    }

    private val pageCache = ConcurrentHashMap<String, Pair<Long, String>>()

    private fun cachedPage(slug: String): String? = pageCache[slug]
        ?.takeIf { System.currentTimeMillis() - it.first < PAGE_CACHE_MS }?.second

    private fun rememberPage(slug: String, html: String) {
        pageCache[slug] = System.currentTimeMillis() to html
    }

    // ------------------------------------------------------------------ json

    private val moshi = Moshi.Builder().build()
    private val mapType = Types.newParameterizedType(Map::class.java, String::class.java, Any::class.java)
    private val mapAdapter = moshi.adapter<Map<String, Any?>>(mapType)

    private fun json(raw: String): Map<String, Any?> = mapAdapter.fromJson(raw) ?: emptyMap()

    private fun Map<*, *>.asStringMap(): Map<String, Any?> =
        entries.mapNotNull { (k, v) -> (k as? String)?.let { it to v } }.toMap()

    private fun Map<*, *>.str(key: String): String? =
        this[key]?.toString()?.takeUnless { it == "null" }?.takeIf { it.isNotBlank() }

    companion object {
        const val ID_PREFIX = "mirror:"
        const val DEFAULT_BASE = "https://tompkinsworkforceny.org"
        const val CONFIG_URL = "https://raw.githubusercontent.com/HiuraKiyowoo/maple-build/main/mirror.json"
        const val BYSE_BASE = "https://bysezoxexe.com"

        private const val PAGE_CACHE_MS = 60_000L
        private val JSON = "application/json".toMediaType()

        /** Adult categories of the mirror; their posts carry no mature genre the app could filter on. */
        private val ADULT_CATEGORIES = setOf(
            "xtube", "jav", "indo", "film semi", "film-semi", "18+", "bokep",
        )

        internal fun isAdultCategory(label: String): Boolean =
            label.trim().lowercase() in ADULT_CATEGORIES

        /** Embed URLs of a post; the markup sometimes uses uppercase tags/attributes. */
        internal fun iframesOf(html: String): List<String> =
            IFRAME.findAll(html).map { it.groupValues[1] }.distinct().toList()

        /** Host of an embed URL, e.g. "bun.p2pplay.pro". */
        internal fun hostOf(url: String): String =
            url.substringAfter("://", url).substringBefore('/').substringBefore('?')

        /**
         * Decodes a juicycodes payload. The alphabet maps characters to digits; every four digits are
         * `1000 + charCode + salt` (the player takes them modulo 1000), and the salt is the last three
         * characters, each digit being `charCode - 100`.
         */
        internal fun decodeJuicy(payload: String): String {
            if (payload.length < 8) return ""
            val inner = String(base64Url(payload.dropLast(3)), Charsets.ISO_8859_1)
            val digits = buildString(inner.length) {
                for (ch in inner) {
                    val index = JUICY_ALPHABET.indexOf(ch)
                    if (index >= 0) append(index)
                }
            }
            val salt = payload.takeLast(3).map { it.code - 100 }.joinToString("").toIntOrNull() ?: 0
            return digits.chunked(4)
                .filter { it.length == 4 }
                .map { (it.toInt() % 1000 - salt).toChar() }
                .joinToString("")
        }

        private const val BYSE_HOST = "bysezoxexe.com"
        private const val PACKED_MARKER = "eval(function(p,a,c,k,e,d)"

        /** Real CDN playlists first; hls4 on this embed host is often a fake ad-image playlist. */
        internal fun packedStreamUrls(unpacked: String, origin: String): List<String> {
            val urls = listOf("hls3", "hls2", "hls4").mapNotNull { name ->
                Regex("""$name"\s*:\s*"([^"]+)"""").find(unpacked)?.groupValues?.get(1)
            }.map { if (it.startsWith("http")) it else origin + it }
            return (urls + listOfNotNull(M3U8.find(unpacked)?.value)).distinct()
        }

        internal fun isDecoyPlaylist(playlist: String): Boolean =
            playlist.contains("tiktokcdn.com/ad-site") || playlist.contains("//tiktokcdn.com/")
        private val JUICY_ALPHABET = "`%-+*$!_^="
        private const val JUICY_MARKER = "_juicycodes"
        private val JUICY_CALL = Regex("""_juicycodes\(([^)]*)\)""", RegexOption.DOT_MATCHES_ALL)
        private val JUICY_PART = Regex(""""([^"]*)"""")
        private val JUICY_SRC = Regex(""""src"\s*:\s*"([^"]+)"""")
        private val JUICY_TYPE = Regex(""""type"\s*:\s*"([^"]+)"""")

        /**
         * Media3 only recognises "application/x-mpegURL". Byse sends "application/vnd.apple.mpegurl", which
         * would make the player treat HLS as a progressive file and fail to parse it.
         */
        internal fun hlsMime(raw: String?): String? =
            raw?.takeIf { it.contains("mpegurl", true) }?.let { "application/x-mpegURL" }

        /** JSON numbers arrive from Moshi as Double ("16.0"), so plain toIntOrNull would lose them. */
        internal fun intOf(value: Any?): Int? = when (value) {
            is Number -> value.toInt()
            else -> value?.toString()?.toDoubleOrNull()?.toInt()
        }

        fun isMirrorId(id: String): Boolean =
            id.startsWith(ID_PREFIX, ignoreCase = true)

        internal fun slugOf(id: String): String = id.substringAfter(':').trim('/')

        private val ARTICLE = Regex("""<article.*?</article>""", RegexOption.DOT_MATCHES_ALL)
        private val CARD_HEADING = Regex(
            """<h2 class="entry-title"[^>]*>(.*?)</h2>""",
            RegexOption.DOT_MATCHES_ALL,
        )
        private val HREF = Regex("""href="([^"]+)"""")
        private val IMG = Regex("""<img[^>]+(?:data-src|src)="([^"]+)"""")
        private val CATEGORY = Regex("""rel="category tag"[^>]*>([^<]+)<""")
        private val H1 = Regex("""<h1[^>]*>(.*?)</h1>""", RegexOption.DOT_MATCHES_ALL)
        private val OG_TITLE = Regex("""<meta property="og:title" content="([^"]*)"""")
        private val OG_IMAGE = Regex("""<meta property="og:image" content="([^"]*)"""")
        private val GENRE_BLOCK = Regex("""<strong>Genre:\s*</strong>(.*?)</div>""", RegexOption.DOT_MATCHES_ALL)
        private val YEAR_BLOCK = Regex("""<strong>Tahun:\s*</strong>(.*?)</div>""", RegexOption.DOT_MATCHES_ALL)
        private val YEAR_LINK = Regex("""/year/(\d{4})/""")
        private val AIRED_YEAR = Regex("""itemprop="dateModified" datetime="(\d{4})""")
        private val IFRAME = Regex("""<iframe[^>]+src="([^"]+)"""", RegexOption.IGNORE_CASE)
        private val BYSE_CODE = Regex("""/e/([A-Za-z0-9]+)""")
        private val MIRROR_BASE = Regex("\"mirror_base\"\\s*:\\s*\"([^\"]+)\"")
        private val M3U8 = Regex("""https?://[^"'\s\\]+\.m3u8[^"'\s\\]*""")
        // Android's ICU regex rejects a bare "}" (the JVM accepts it), so it must be escaped.
        private val PACKED = Regex(
            """eval\(function\(p,a,c,k,e,d\).*?\}\('(.*?)',(\d+),(\d+),'(.*?)'\.split\('\|'\)""",
            RegexOption.DOT_MATCHES_ALL,
        )

        /**
         * Dean Edwards packer: the payload's tokens are indices in base [radix] into the dictionary, so
         * replacing them from the highest index down restores the original script.
         */
        internal fun unpackPacked(script: String): String {
            val m = PACKED.find(script) ?: return script
            var p = m.groupValues[1]
            val radix = m.groupValues[2].toIntOrNull() ?: 62
            var count = m.groupValues[3].toIntOrNull() ?: 0
            val words = m.groupValues[4].split('|')
            while (count-- > 0) {
                val word = words.getOrNull(count)
                if (!word.isNullOrEmpty()) {
                    p = p.replace(
                        Regex("\\b" + Regex.escape(count.toString(radix)) + "\\b"),
                        Regex.escapeReplacement(word),
                    )
                }
            }
            return p.replace("\\/", "/").replace("\\'", "'")
        }

        // ---------------------------------------------------------- base64url

        private val B64 = IntArray(128) { -1 }.also { table ->
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
                .forEachIndexed { i, c -> table[c.code] = i }
        }

        /** Lenient base64url (padding optional, standard alphabet accepted). */
        internal fun base64Url(text: String): ByteArray {
            val out = ByteArrayOutputStream()
            var buffer = 0
            var bits = 0
            for (ch in text.trim()) {
                if (ch == '=') break
                val v = when {
                    ch == '-' -> 62
                    ch == '_' -> 63
                    ch.code < 128 -> B64[ch.code]
                    else -> -1
                }
                if (v < 0) continue
                buffer = (buffer shl 6) or v
                bits += 6
                if (bits >= 8) {
                    bits -= 8
                    out.write((buffer shr bits) and 0xff)
                }
            }
            return out.toByteArray()
        }

        private const val B64URL = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

        /** Padding-free base64url, as used by WebCrypto exports and JWK coordinates. */
        internal fun base64UrlEncode(bytes: ByteArray): String {
            val out = StringBuilder(bytes.size * 4 / 3 + 4)
            var i = 0
            while (i < bytes.size) {
                val b0 = bytes[i++].toInt() and 0xff
                val b1 = if (i < bytes.size) bytes[i++].toInt() and 0xff else -1
                val b2 = if (i < bytes.size) bytes[i++].toInt() and 0xff else -1
                out.append(B64URL[b0 shr 2])
                out.append(B64URL[((b0 and 3) shl 4) or (if (b1 >= 0) b1 shr 4 else 0)])
                if (b1 >= 0) out.append(B64URL[((b1 and 15) shl 2) or (if (b2 >= 0) b2 shr 6 else 0)])
                if (b2 >= 0) out.append(B64URL[b2 and 63])
            }
            return out.toString()
        }

        /**
         * WebCrypto ECDSA signatures are fixed 32-byte r||s (IEEE P1363), while the JCA returns DER.
         * Strips the DER header and left-pads both integers to 64 bytes.
         */
        internal fun ecdsaDerToRaw(der: ByteArray): ByteArray {
            var pos = 0
            if (der.isEmpty() || der[pos++] != 0x30.toByte()) throw IOException("bad DER signature")
            pos += derHeaderLength(der, pos)
            val out = ByteArray(64)
            for (part in 0 until 2) {
                if (pos >= der.size || der[pos++] != 0x02.toByte()) throw IOException("bad DER integer")
                if (pos >= der.size) throw IOException("bad DER integer")
                val len = der[pos++].toInt() and 0xff
                if (len and 0x80 != 0 || pos + len > der.size) throw IOException("bad DER integer length")
                var start = pos
                val end = pos + len
                while (start < end - 1 && der[start] == 0.toByte()) start++
                val size = end - start
                if (size > 32) throw IOException("DER integer too long")
                System.arraycopy(der, start, out, part * 32 + (32 - size), size)
                pos = end
            }
            return out
        }

        private fun derHeaderLength(der: ByteArray, pos: Int): Int {
            val first = der[pos].toInt() and 0xff
            if (first and 0x80 == 0) return 1
            val count = first and 0x7f
            if (count == 0 || count > 2 || pos + 1 + count > der.size) throw IOException("bad DER length")
            var total = 0
            for (i in 0 until count) total = (total shl 8) or (der[pos + 1 + i].toInt() and 0xff)
            return 1 + count
        }

        private fun fixed32(value: BigInteger): ByteArray {
            val raw = value.toByteArray()
            val out = ByteArray(32)
            if (raw.size >= 32) System.arraycopy(raw, raw.size - 32, out, 0, 32)
            else System.arraycopy(raw, 0, out, 32 - raw.size, raw.size)
            return out
        }
    }
}

/**
 * Proof of work for the Byse captcha: find a counter whose hash has at least `difficulty` leading zero
 * bits. The hash is a small custom sponge (512-word table, two diffusion passes), ported from the site's
 * own bundle, so this is a faithful reimplementation and not SHA-256.
 */
internal object MirrorPow {
    private const val TABLE = 512
    private const val ROUNDS = 2
    private const val MIX_A = 2654435761L.toInt()
    private const val MIX_B = 2246822519L.toInt()

    suspend fun solve(nonce: String, difficulty: Int, timeoutMs: Long = 180_000): String? {
        if (difficulty <= 0) return "0"
        val prefix = nonce.toByteArray(Charsets.US_ASCII) + ':'.code.toByte()
        val workers = Runtime.getRuntime().availableProcessors().coerceIn(1, 8)
        val found = AtomicBoolean(false)
        val answer = AtomicInteger(-1)
        val deadline = System.currentTimeMillis() + timeoutMs
        coroutineScope {
            (0 until workers).map { worker ->
                async(Dispatchers.Default) {
                    val hasher = Hasher()
                    val buffer = ByteArray(prefix.size + 10)
                    prefix.copyInto(buffer)
                    var counter = worker
                    var spins = 0
                    while (!found.get()) {
                        if (spins++ and 63 == 0 && System.currentTimeMillis() > deadline) {
                            found.compareAndSet(false, true)
                            break
                        }
                        val length = prefix.size + writeCounter(buffer, prefix.size, counter)
                        if (hasher.leadingZeroBits(hasher.hash(buffer, length)) >= difficulty) {
                            if (found.compareAndSet(false, true)) answer.set(counter)
                            break
                        }
                        counter += workers
                    }
                }
            }.awaitAll()
        }
        return answer.get().takeIf { it >= 0 }?.toString()
    }

    /** Leading zero bits of `hash(input)`, exposed so tests can check solutions against the site's hash. */
    internal fun leadingZeroBits(input: String): Int {
        val hasher = Hasher()
        return hasher.leadingZeroBits(hasher.hash(input.toByteArray(Charsets.US_ASCII)))
    }

    /** Decimal digits of [value] written at [offset]; returns how many bytes were written. */
    private fun writeCounter(buffer: ByteArray, offset: Int, value: Int): Int {
        var v = value
        var digits = 1
        var probe = v
        while (probe >= 10) {
            probe /= 10
            digits++
        }
        var i = offset + digits - 1
        while (i >= offset) {
            buffer[i] = ('0'.code + v % 10).toByte()
            v /= 10
            i--
        }
        return digits
    }

    private class Hasher {
        private val state = IntArray(4)
        private val table = IntArray(TABLE)
        private val out = IntArray(8)

        fun hash(input: ByteArray, length: Int = input.size): IntArray {
            val e = state
            e[0] = 1779033703
            e[1] = 3144134277L.toInt()
            e[2] = 1013904242
            e[3] = 2773480762L.toInt()
            for (i in 0 until length) {
                e[0] += input[i].toInt() and 0xff
                e[0] = Integer.rotateLeft(e[0], 7)
                mix(e)
            }
            repeat(8) { mix(e) }
            for (i in 0 until TABLE) {
                mix(e)
                table[i] = e[0] xor e[2]
            }
            repeat(ROUNDS) {
                for (s in 0 until TABLE) {
                    val a = table[s] and (TABLE - 1)
                    var c = table[s] + table[a]
                    c = Integer.rotateLeft(c, 13)
                    c = c xor (table[(s + 1) and (TABLE - 1)] * MIX_A)
                    table[s] = c
                    e[0] = e[0] xor c
                    mix(e)
                }
            }
            val chunk = TABLE / 8
            for (i in 0 until 8) {
                mix(e)
                var s = e[0]
                val base = i * chunk
                for (c in 0 until chunk) {
                    val d = table[base + c]
                    s += d
                    s = Integer.rotateLeft(s, 5)
                    s = s xor (d * MIX_B)
                }
                out[i] = s xor e[2]
            }
            return out
        }

        private fun mix(t: IntArray) {
            t[0] += t[1]
            t[3] = Integer.rotateLeft(t[3] xor t[0], 16)
            t[2] += t[3]
            t[1] = Integer.rotateLeft(t[1] xor t[2], 12)
            t[0] += t[1]
            t[3] = Integer.rotateLeft(t[3] xor t[0], 8)
            t[2] += t[3]
            t[1] = Integer.rotateLeft(t[1] xor t[2], 7)
        }

        fun leadingZeroBits(words: IntArray): Int {
            var bits = 0
            for (w in words) {
                if (w == 0) {
                    bits += 32
                    continue
                }
                return bits + Integer.numberOfLeadingZeros(w)
            }
            return bits
        }
    }
}
