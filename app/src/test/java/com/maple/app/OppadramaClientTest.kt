package com.maple.app

import com.maple.app.data.remote.OppadramaClient
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class OppadramaClientTest {
    private val client = OppadramaClient(OkHttpClient())

    private fun b64(text: String) = Base64.getEncoder().encodeToString(text.toByteArray())

    private val searchHtml = """
        <div class="listupd">
        <article class="bs" itemscope="itemscope" itemtype="http://schema.org/CreativeWork">
          <div class="bsx">
            <a href="https://v3.oppadrama.cc/five-friends-2024/" itemprop="url" title="Five Friends (2024)" class="tip">
              <div class="limit">
                <div class="typez Movie">Movie</div>
                <div class="bt"><span class="epx">Completed</span></div>
                <img src="https://i2.wp.com/v3.oppadrama.cc/wp-content/uploads/five.jpg" itemprop="image" />
              </div>
              <div class="tt"><h2 itemprop="headline">Five Friends (2024)</h2></div>
            </a>
          </div>
        </article>
        <article class="bs">
          <a href="https://v3.oppadrama.cc/mayfair-witches-season-3/" itemprop="url">
            <div class="typez Drama">Drama</div>
            <span class="epx">Ongoing</span>
            <img data-src="https://i2.wp.com/v3.oppadrama.cc/wp-content/uploads/mayfair.jpg" />
            <h2 itemprop="headline">Mayfair Witches Season 3</h2>
          </a>
        </article>
        </div>
    """.trimIndent()

    @Test fun `search cards map to prefixed anime`() {
        val items = client.parseCards(searchHtml)
        assertEquals(2, items.size)
        val movie = items[0]
        assertEquals("oppa:five-friends-2024", movie.id)
        assertEquals("Five Friends (2024)", movie.title)
        assertEquals("Movie", movie.type)
        assertEquals("2024", movie.year)
        assertEquals("Completed", movie.status)
        assertEquals("https://i2.wp.com/v3.oppadrama.cc/wp-content/uploads/five.jpg", movie.poster)
        val series = items[1]
        assertEquals("oppa:mayfair-witches-season-3", series.id)
        assertEquals("Series", series.type)
        assertEquals("Ongoing", series.status)
        assertTrue(OppadramaClient.isOppadramaId(series.id))
        assertFalse(OppadramaClient.isOppadramaEpisodeId(series.id))
    }

    private val detailHtml = """
        <h1 class="entry-title" itemprop="name">Five Friends (2024)</h1>
        <meta property="og:image" content="https://v3.oppadrama.cc/wp-content/uploads/five.jpg" />
        <meta itemprop="ratingValue" content="6.6">
        <span><b>Status:</b> Completed</span>
        <span><b>Dirilis:</b> 04 Jul 2024</span>
        <span><b>Durasi:</b> 112 min</span>
        <span><b>Tipe:</b> Movie</span>
        <span><b>Artis:</b> <a href="https://v3.oppadrama.cc/cast/bayu-skak/" rel="tag">Bayu Skak</a>, <a href="https://v3.oppadrama.cc/cast/keisya-levronka/" rel="tag">Keisya Levronka</a></span>
        <div class="genxed"><a href="https://v3.oppadrama.cc/genres/comedy/" rel="tag">Comedy</a> <a href="https://v3.oppadrama.cc/genres/horror/" rel="tag">Horror</a></div>
        <div class="bixbox synp">
          <div class="entry-content" itemprop="description">
            <p>Lima pendaki menjelajahi gunung.</p>
            <p><em><strong>Judul Lainnya:</strong> Sekawan Limo</em></p>
          </div>
        </div>
        <div class="eplister">
          <div class="ephead"><div class="eph-num">Episode</div></div>
          <ul>
            <li data-index="0">
              <a href="https://v3.oppadrama.cc/movie-five-friends-2024-webdl/">
                <div class="epl-num">WEBDL</div>
                <div class="epl-title">Movie Five Friends (2024) WEBDL</div>
                <div class="epl-date">April 17, 2026</div>
              </a>
            </li>
          </ul>
        </div>
    """.trimIndent()

    @Test fun `detail and episodes parse movie post`() {
        val anime = client.parseDetail(detailHtml, "five-friends-2024")
        assertEquals("oppa:five-friends-2024", anime.id)
        assertEquals("Five Friends (2024)", anime.title)
        assertEquals("Movie", anime.type)
        assertEquals("Completed", anime.status)
        assertEquals("2024", anime.year)
        assertEquals("112 min", anime.duration)
        assertEquals(6.6, anime.rating, 0.001)
        assertEquals(listOf("Comedy", "Horror"), anime.genres)
        assertEquals(listOf("Bayu Skak", "Keisya Levronka"), anime.cast)
        assertEquals("Sekawan Limo", anime.alternativeTitles)
        assertEquals("Lima pendaki menjelajahi gunung.", anime.synopsis)

        val episodes = client.parseEpisodes(detailHtml, anime)
        assertEquals(1, episodes.size)
        assertEquals("oppa-ep:movie-five-friends-2024-webdl", episodes[0].id)
        assertEquals("1", episodes[0].number)
        assertEquals("April 17, 2026", episodes[0].releaseDate)
        assertTrue(OppadramaClient.isOppadramaEpisodeId(episodes[0].id))
    }

    private val episodeHtml = """
        <div id="embed_holder"><div class="player-embed" id="pembed">[TurboVIP id='69e1252a8aecc']</div></div>
        <select class="mirror" name="mirror">
          <option value="">Pilih Server</option>
          <option value="${b64("[TurboVIP id='69e1252a8aecc']")}">TurboVIP</option>
          <option value="${b64("""<iframe src="https://embedorigin.cc/e/ub85akefvkmx/" frameborder="0"></iframe>""")}">StreamOrigin</option>
          <option value="${b64("""<iframe src="https://morencius.com/v/ep1wcp6gsnso"></iframe>""")}">FileLions</option>
        </select>
    """.trimIndent()

    @Test fun `player options decode iframe and turbovip targets`() {
        val options = client.parsePlayerOptions(episodeHtml)
        assertEquals(3, options.size)
        assertEquals("TurboVIP", options[0].name)
        val targets = client.playerTargets(episodeHtml)
        assertEquals(
            listOf("https://embedorigin.cc/e/ub85akefvkmx/", "https://morencius.com/v/ep1wcp6gsnso"),
            targets.filter { it.iframe.isNotBlank() }.map { it.iframe },
        )
        assertEquals(listOf("69e1252a8aecc"), targets.filter { it.turboId.isNotBlank() }.map { it.turboId })
    }

    @Test fun `so-play reads nested data and top-level error`() {
        val play = client.parseSoPlay(
            """<script id="so-play" type="application/json">{"data":{"ad":"tok","view":"vw","hls":"https:\/\/cdn.example\/master.m3u8","mp4":""}}</script>""",
        )
        assertEquals("tok", play?.ad)
        assertEquals("vw", play?.view)
        assertEquals(listOf("https://cdn.example/master.m3u8"), play?.sources()?.map { it.url })
        val expired = client.parseSoPlay(
            """<script id="so-play" type="application/json">{"error":"This link has expired, please reload the page"}</script>""",
        )
        assertEquals("This link has expired, please reload the page", expired?.error)
        assertTrue(expired?.sources().orEmpty().isEmpty())
    }
}
