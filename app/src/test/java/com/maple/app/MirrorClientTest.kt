package com.maple.app

import com.maple.app.data.remote.MirrorClient
import com.maple.app.data.remote.MirrorPow
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class MirrorClientTest {

    private val mirror = MirrorClient(OkHttpClient())

    private val card = """
        <article class="item" itemscope itemtype="https://schema.org/Movie">
          <a href="https://tompkinsworkforceny.org/sewu-dino-3/" itemprop="url" rel="bookmark">
            <img width="152" height="228" src="https://tompkinsworkforceny.org/wp-content/uploads/sewu.webp" itemprop="image" />
          </a>
          <h2 class="entry-title" itemprop="headline">
            <a href="https://tompkinsworkforceny.org/sewu-dino-3/" itemprop="url" rel="bookmark">Sewu Dino</a>
          </h2>
          <div class="gmr-movie-on"><a href="https://tompkinsworkforceny.org/horror/" rel="category tag">Horror</a>, <a href="https://tompkinsworkforceny.org/mystery/" rel="category tag">Mystery</a></div>
        </article>
    """.trimIndent()

    @Test
    fun `cards map to mirror anime`() {
        val items = mirror.parseCards(card)
        assertEquals(1, items.size)
        val anime = items.first()
        assertEquals("mirror:sewu-dino-3", anime.id)
        assertEquals("Sewu Dino", anime.title)
        assertEquals("https://tompkinsworkforceny.org/wp-content/uploads/sewu.webp", anime.poster)
        assertEquals(listOf("Horror", "Mystery"), anime.genres)
        assertTrue(MirrorClient.isMirrorId(anime.id))
    }

    @Test
    fun `detail reads title poster year and genres`() {
        val html = """
            <h1 class="entry-title" itemprop="name">Sewu Dino</h1>
            <meta property="og:title" content="Nonton Sewu Dino Sub Indo - LK21 Layarkaca21" />
            <meta property="og:image" content="https://tompkinsworkforceny.org/wp-content/uploads/sewu-full.webp" />
            <div class="gmr-moviedata"><strong>Genre: </strong><a href="https://tompkinsworkforceny.org/horror/" rel="category tag">Horror</a>, <a href="https://tompkinsworkforceny.org/mystery/" rel="category tag">Mystery</a></div>
            <div class="gmr-moviedata"><strong>Tahun: </strong><a href="https://tompkinsworkforceny.org/year/2023/" rel="tag">2023</a></div>
        """.trimIndent()
        val anime = mirror.parseDetail(html, "sewu-dino-3")
        assertEquals("mirror:sewu-dino-3", anime.id)
        assertEquals("Sewu Dino", anime.title)
        assertEquals("https://tompkinsworkforceny.org/wp-content/uploads/sewu-full.webp", anime.poster)
        assertEquals("2023", anime.year)
        assertEquals(listOf("Horror", "Mystery"), anime.genres)
    }

    @Test
    fun `adult categories are recognised`() {
        assertTrue(MirrorClient.isAdultCategory("xtube"))
        assertTrue(MirrorClient.isAdultCategory("JAV"))
        assertTrue(MirrorClient.isAdultCategory("indo"))
        assertFalse(MirrorClient.isAdultCategory("Horror"))
        assertFalse(MirrorClient.isAdultCategory("Drama"))
    }

    @Test
    fun `base64url decodes both alphabets without padding`() {
        assertEquals("hello", String(MirrorClient.base64Url("aGVsbG8")))
        assertEquals("hello", String(MirrorClient.base64Url("aGVsbG8=")))
        // 0xFB 0xFF -> standard "+/8", url-safe "-_8"
        assertEquals(listOf(0xFB, 0xFF), MirrorClient.base64Url("-_8").map { it.toInt() and 0xff })
        assertEquals(listOf(0xFB, 0xFF), MirrorClient.base64Url("+/8").map { it.toInt() and 0xff })
    }

    private fun url(bytes: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    /** Builds a playback map whose version-selected key parts decrypt [plain] again. */
    private fun playback(version: Int, plain: String): Pair<Map<String, Any?>, String> {
        val parts = (0 until 30).map { i -> url(ByteArray(16) { (i * 7 + it).toByte() }) }
        val key = MirrorClient.base64Url(parts[version - 1]) + MirrorClient.base64Url(parts[30 - version])
        val iv = ByteArray(12) { (it + 1).toByte() }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        val payload = cipher.doFinal(plain.toByteArray())
        val map = mapOf(
            "algorithm" to "AES-256-GCM",
            "version" to version,
            "key_parts" to parts,
            "iv" to url(iv),
            "payload" to url(payload),
        )
        return map to plain
    }

    @Test
    fun `playback decrypts with the version selected key parts`() {
        for (version in listOf(1, 5, 30)) {
            val (map, plain) = playback(version, """{"sources":[{"url":"https://cdn.example/master.m3u8"}]}""")
            assertEquals(plain, mirror.decryptPlayback(map))
        }
    }

    @Test
    fun `numeric json values parse from doubles and strings`() {
        assertEquals(16, MirrorClient.intOf(16.0))
        assertEquals(16, MirrorClient.intOf("16"))
        assertEquals(1, MirrorClient.intOf(1))
        assertNull(MirrorClient.intOf(null))
    }

    @Test
    fun `hls mime is normalised for media3`() {
        assertEquals("application/x-mpegURL", MirrorClient.hlsMime("application/vnd.apple.mpegurl"))
        assertEquals("application/x-mpegURL", MirrorClient.hlsMime("application/x-mpegURL"))
        assertNull(MirrorClient.hlsMime("video/mp4"))
        assertNull(MirrorClient.hlsMime(null))
    }

    @Test
    fun `embed host is parsed`() {
        assertEquals("bun.p2pplay.pro", MirrorClient.hostOf("https://bun.p2pplay.pro/#1ldxz3"))
        assertEquals("bysezoxexe.com", MirrorClient.hostOf("https://bysezoxexe.com/e/abc/sewu-dino"))
    }

    @Test
    fun `uppercase iframe markup yields the embed url`() {
        val html = """<IFRAME SRC="https://morencius.com/embed/kbi8u9bnd6bw" FRAMEBORDER=0 WIDTH=640 HEIGHT=360 allowfullscreen></IFRAME>"""
        assertEquals(listOf("https://morencius.com/embed/kbi8u9bnd6bw"), MirrorClient.iframesOf(html))
    }

    @Test
    fun `packed player script unpacks`() {
        val packed = """eval(function(p,a,c,k,e,d){while(c--)if(k[c])p=p.replace(new RegExp('\\b'+c.toString(a)+'\\b','g'),k[c]);return p}('0 1("2");',3,3,'hello|world|alert'.split('|'),0,{}))"""
        assertEquals("""hello world("alert");""", MirrorClient.unpackPacked(packed))
    }

    @Test
    fun `packed stream urls prefer real cdn over hls4`() {
        val unpacked = """var links={"hls4":"/stream/abc/master.m3u8","hls3":"https://cdn3.example/master.txt","hls2":"https://cdn2.example/master.m3u8?t=x"}"""
        assertEquals(
            listOf(
                "https://cdn3.example/master.txt",
                "https://cdn2.example/master.m3u8?t=x",
                "https://morencius.com/stream/abc/master.m3u8",
            ),
            MirrorClient.packedStreamUrls(unpacked, "https://morencius.com"),
        )
    }

    @Test
    fun `decoy image playlist is detected`() {
        val real = "#EXTM3U\n#EXTINF:10,\nhttps://cdn.example/seg-1.ts\n"
        val decoy = "#EXTM3U\n#EXTINF:10,\nhttps://p16-ad-site-sign-sg.tiktokcdn.com/ad-site-i18n-sg/x.png\n"
        assertFalse(MirrorClient.isDecoyPlaylist(real))
        assertTrue(MirrorClient.isDecoyPlaylist(decoy))
    }

    /** Inverse of [MirrorClient.decodeJuicy], so the decoder is checked against a known config. */
    private fun encodeJuicy(config: String, salt: String = "edk"): String {
        val alphabet = "`%-+*$!_^="
        val saltValue = salt.map { it.code - 100 }.joinToString("").toInt()
        val digits = config.map { c -> (1000 + c.code + saltValue).toString().takeLast(4) }.joinToString("")
        val symbols = digits.map { alphabet[it - '0'] }.joinToString("")
        return Base64.getEncoder().encodeToString(symbols.toByteArray()) + salt
    }

    @Test
    fun `juicy payload decodes to the player config`() {
        val config = """var config = {"sources":{"type":"application/x-mpegURL","src":"https://zippy.example/stream/master.m3u8"}}"""
        assertEquals(config, MirrorClient.decodeJuicy(encodeJuicy(config)))
        assertEquals(config, MirrorClient.decodeJuicy(encodeJuicy(config, salt = "fde")))
    }

    @Test
    fun `base64url encoder matches standard URL alphabet without padding`() {
        assertEquals("aGVsbG8", MirrorClient.base64UrlEncode("hello".toByteArray()))
        assertEquals(listOf(0xFB, 0xFF), MirrorClient.base64UrlEncode(byteArrayOf(0xFB.toByte(), 0xFF.toByte())).let {
            MirrorClient.base64Url(it).map { b -> b.toInt() and 0xff }
        })
    }

    @Test
    fun `der ecdsa signature converts to fixed raw r and s`() {
        // SEQUENCE { INTEGER 1, INTEGER 0x80 } -> r = 1, s = 0x80, each left-padded to 32 bytes.
        val der = byteArrayOf(0x30, 6, 0x02, 1, 1, 0x02, 1, 0x80.toByte())
        val raw = MirrorClient.ecdsaDerToRaw(der)
        assertEquals(64, raw.size)
        assertEquals(1, raw[31].toInt())
        assertEquals(0x80, raw[63].toInt() and 0xff)
        assertEquals(0, raw[0].toInt())
        assertEquals(0, raw[32].toInt())
    }

    @Test
    fun `pow solution satisfies the difficulty`() = runBlocking {
        val solution = MirrorPow.solve("maple", 8)
        assertNotNull(solution)
        assertTrue(MirrorPow.leadingZeroBits("maple:$solution") >= 8)
    }
}
