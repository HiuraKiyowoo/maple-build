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
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Fallback catalogue: an LK21 mirror running WordPress/Muvipro. It is only consulted when the main source
 * returns no match (typically Indonesian films, which the main LK21 site refuses).
 *
 * The mirror embeds a Byse player. Playback resolves through Byse's captcha (a proof-of-work), then an
 * AES-256-GCM encrypted playback payload that carries the HLS URL. The mirror base URL is read from a small
 * remote config so a dead domain can be swapped without shipping a new APK.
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

    /** Resolves the HLS sources behind the mirror's Byse iframe. */
    suspend fun streams(id: String): List<StreamSource> {
        val slug = slugOf(id)
        val html = cachedPage(slug) ?: get("${base()}/$slug/").also { rememberPage(slug, it) }
        val iframe = IFRAME.find(html)?.groupValues?.get(1)
            ?: throw IOException("no player for $id")
        val code = BYSE_CODE.find(iframe)?.groupValues?.get(1)
            ?: throw IOException("no video code for $id")
        return resolveByse(code, iframe)
    }

    private suspend fun resolveByse(code: String, referer: String): List<StreamSource> {
        val api = BYSE_BASE
        val captcha = json(postJson("$api/api/videos/$code/embed/captcha", "{}", referer))
        val nonce = captcha.str("pow_nonce") ?: throw IOException("captcha: no nonce")
        val difficulty = intOf(captcha["pow_difficulty"]) ?: 0
        val powToken = captcha.str("pow_token") ?: throw IOException("captcha: no token")
        val solution = MirrorPow.solve(nonce, difficulty) ?: throw IOException("captcha: pow timed out")
        val verified = json(
            postJson(
                "$api/api/videos/$code/embed/captcha/verify",
                mapAdapter.toJson(mapOf("pow_token" to powToken, "solution" to solution)),
                referer,
            ),
        )
        val token = verified.str("token") ?: throw IOException("captcha: rejected")
        val playback = json(
            postJson("$api/api/videos/$code/embed/playback", FINGERPRINT, referer, token),
        )["playback"] as? Map<*, *> ?: throw IOException("playback: empty")
        val plain = decryptPlayback(playback.asStringMap())
        val sources = json(plain)["sources"] as? List<*> ?: return emptyList()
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

    private suspend fun get(url: String, referer: String? = null): String = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url)
            .header("User-Agent", Lk21Client.USER_AGENT)
            .apply { if (referer != null) header("Referer", referer) }
            .build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code} for $url")
            response.body?.string().orEmpty()
        }
    }

    private suspend fun postJson(
        url: String,
        body: String,
        referer: String?,
        captchaToken: String? = null,
    ): String = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url)
            .header("User-Agent", Lk21Client.USER_AGENT)
            .header("Content-Type", "application/json")
            .apply {
                if (referer != null) header("Referer", referer)
                if (captchaToken != null) header("X-Captcha-Token", captchaToken)
            }
            .post(body.toRequestBody(JSON))
            .build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code} for $url")
            response.body?.string().orEmpty()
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
        private const val FINGERPRINT =
            """{"fingerprint":{"token":"","viewer_id":"","device_id":"","confidence":0}}"""

        /** Adult categories of the mirror; their posts carry no mature genre the app could filter on. */
        private val ADULT_CATEGORIES = setOf(
            "xtube", "jav", "indo", "film semi", "film-semi", "18+", "bokep",
        )

        internal fun isAdultCategory(label: String): Boolean =
            label.trim().lowercase() in ADULT_CATEGORIES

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
        private val IFRAME = Regex("""<iframe[^>]+src="([^"]+)"""")
        private val BYSE_CODE = Regex("""/e/([A-Za-z0-9]+)""")
        private val MIRROR_BASE = Regex("\"mirror_base\"\\s*:\\s*\"([^\"]+)\"")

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
