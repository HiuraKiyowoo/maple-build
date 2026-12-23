package com.maple.app.ui.player

import com.maple.app.data.ProfileRepository
import com.maple.app.data.ProfileRules
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import androidx.lifecycle.SavedStateHandle
import com.maple.app.data.SeasonEntry
import com.maple.app.ui.detail.nextInFranchise
import com.maple.app.ui.detail.watchOrder
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import android.net.Uri
import com.maple.app.data.Anime
import com.maple.app.data.DownloadItem
import com.maple.app.data.DownloadRepository
import com.maple.app.data.SourceReliability
import com.maple.app.data.reliabilityKey
import com.maple.app.data.smartOrder
import com.maple.app.data.AnimeRepository
import com.maple.app.data.Episode
import com.maple.app.data.LibraryRepository
import com.maple.app.data.OpMark
import com.maple.app.data.nextLowerThan
import com.maple.app.data.StreamSource
import com.maple.app.data.local.AppSettings
import com.maple.app.data.local.PlaybackBookmarkEntity
import com.maple.app.data.local.SettingsStore
import com.maple.app.data.local.VideoResize
import com.maple.app.R
import com.maple.app.util.DebugLog
import com.maple.app.util.UiText
import com.maple.app.util.formatDuration
import com.maple.app.util.friendlyText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

data class PlayerUiState(
    val anime: Anime? = null,
    val episode: Episode,
    val sources: List<StreamSource> = emptyList(),
    val source: StreamSource? = null,
    /** Best source according to local reliability; the sheet labels it as recommended. */
    val recommended: StreamSource? = null,
    /** Position to seek to once the current source is prepared. */
    val startPositionMs: Long = 0,
    val loading: Boolean = true,
    val error: UiText? = null,
    val next: Episode? = null,
    val previous: Episode? = null,
    /** Episodes of the current page, for the portrait episode strip. */
    val nearby: List<Episode> = emptyList(),
    /** Playing a downloaded file; no network needed. */
    val offline: Boolean = false,
    /** One-shot message for the snackbar (download started/failed). */
    val message: UiText? = null,
    /** The franchise entry after this one ("S2" after "S1"), offered when the last episode ends. */
    val nextSeason: SeasonEntry? = null,
)

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerViewModel(
    private val repo: AnimeRepository,
    private val library: LibraryRepository,
    private val downloads: DownloadRepository,
    private val settingsStore: SettingsStore,
    private val appScope: CoroutineScope,
    /** Whether the active network is metered (mobile data), for the mobile-data quality setting. */
    private val isMetered: () -> Boolean,
    saved: SavedStateHandle,
    /** Updates the "Lanjutkan" shortcut and widget once the user leaves an episode. */
    private val refreshHomeSurfaces: () -> Unit = {},
    private val profile: ProfileRepository? = null,
) : ViewModel() {

    private val animeId: String = checkNotNull(saved["animeId"])

    private val _state = MutableStateFlow(
        PlayerUiState(
            anime = repo.cachedAnime(animeId),
            episode = Episode(
                id = checkNotNull(saved["episodeId"]),
                number = saved.get<String>("number").orEmpty(),
                title = "Episode ${saved.get<String>("number").orEmpty()}",
                // Shown in the video area until the first frame, so the tapped thumbnail has somewhere to land.
                thumbnail = saved.get<String>("thumb").orEmpty(),
            ),
        ),
    )
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    /** New level numbers, shown as a snackbar while watching. */
    val levelUps: Flow<Int> = profile?.levelUps ?: emptyFlow()

    val settings: StateFlow<AppSettings> =
        settingsStore.settings.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    /** Download state of whatever episode is on screen. */
    val download: StateFlow<DownloadItem?> = _state.map { it.episode.id }.distinctUntilChanged()
        .flatMapLatest { downloads.forEpisode(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** The user's opening mark for this anime, shared by all its episodes. */
    val opMark: StateFlow<OpMark?> =
        settingsStore.opMark(animeId).stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Bookmark moments of the episode on screen, ordered by playback position. */
    val bookmarks: StateFlow<List<PlaybackBookmarkEntity>> = _state.map { it.episode.id }.distinctUntilChanged()
        .flatMapLatest { library.bookmarksForEpisode(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** True once the one-line "tandai momen" hint has been shown on this install. */
    val bookmarkHintShown: StateFlow<Boolean> =
        settingsStore.bookmarkHintShown.stateIn(viewModelScope, SharingStarted.Eagerly, true)

    fun dismissBookmarkHint() {
        viewModelScope.launch { settingsStore.dismissBookmarkHint() }
    }

    /** Saves the current position as a "momen menarik" with an optional short label. */
    fun saveBookmark(positionMs: Long, label: String) {
        val s = _state.value
        val anime = s.anime ?: return
        val cover = s.episode.thumbnail.ifBlank { anime.cover.ifBlank { anime.poster } }
        viewModelScope.launch {
            library.addBookmark("ANIME", anime.id, s.episode.id, positionMs, label, cover)
            postMessage(UiText(R.string.watch_bookmark_saved, listOf(formatDuration(positionMs))))
        }
    }

    fun deleteBookmark(id: Long) {
        viewModelScope.launch {
            library.deleteBookmark(id)
            postMessage(UiText(R.string.watch_bookmark_deleted))
        }
    }

    private var loadJob: Job? = null

    /** Height the user picked by hand in this player session; kept for the following episodes. */
    private var sessionHeight: Int? = null

    /** Sources of the current episode that already failed, so fallback never loops. */
    private val failedUrls = mutableSetOf<String>()

    /** Wall clock when the current source started preparing, for local Smart Source startup stats. */
    private var sourceStartedAt = 0L
    private var sourceSuccessRecordedFor: String? = null

    init {
        // The franchise list (for "Tonton selanjutnya") comes with the detail; it also fills in a missing anime.
        viewModelScope.launch {
            repo.detailWithSeasons(animeId).onSuccess { d ->
                _state.update {
                    it.copy(anime = it.anime ?: d.anime, nextSeason = nextInFranchise(animeId, watchOrder(d.anime, d.seasons)))
                }
            }
        }
        play(_state.value.episode)
    }

    fun play(episode: Episode) {
        loadJob?.cancel()
        failedUrls.clear()
        _state.update {
            it.copy(
                episode = episode, sources = emptyList(), source = null, recommended = null, loading = true, error = null,
                next = null, previous = null, offline = false,
            )
        }
        loadJob = viewModelScope.launch {
            val resumeAt = library.savedPosition(episode.id)
            if (playOffline(episode, resumeAt)) return@launch
            val stream = repo.stream(episode.id).getOrElse { e ->
                DebugLog.log("player", "stream gagal ep=${episode.id}: ${e.javaClass.simpleName}: ${e.message}")
                _state.update { it.copy(loading = false, error = e.friendlyText()) }
                return@launch
            }
            if (stream.sources.isEmpty()) {
                DebugLog.log("player", "tanpa sumber ep=${episode.id}")
                _state.update { it.copy(loading = false, error = UiText(R.string.watch_err_no_source)) }
                return@launch
            }
            val merged = stream.episode?.let { info ->
                episode.copy(
                    title = info.title.ifBlank { episode.title },
                    thumbnail = info.thumbnail.ifBlank { episode.thumbnail },
                    number = episode.number.ifBlank { info.number },
                )
            } ?: episode
            val preferred = preferredHeight(settings.first(), isMetered(), sessionHeight)
            val stats = runCatching {
                library.sourceStats().associate { it.sourceKey to SourceReliability(it.successes, it.failures, it.startupTotalMs) }
            }.getOrDefault(emptyMap())
            val ranked = stream.sources.smartOrder(preferred, stats)
            DebugLog.log(
                "player",
                "pilih ep=${episode.id} preferred=${preferred}p ranked=" +
                    ranked.joinToString(" | ") { "${it.server}/${it.quality} ${it.url}" },
            )
            _state.update {
                it.copy(
                    episode = merged,
                    sources = ranked,
                    source = ranked.first(),
                    recommended = ranked.first(),
                    startPositionMs = resumeAt,
                    loading = false,
                )
            }
            sourceStartedAt = System.currentTimeMillis()
            sourceSuccessRecordedFor = null
            loadNeighbours(merged)
        }
    }

    /** Plays the downloaded file when there is one. Returns false to fall back to streaming. */
    private suspend fun playOffline(episode: Episode, resumeAt: Long): Boolean {
        val saved = downloads.completed(episode.id) ?: return false
        val e = saved.entity
        val local = StreamSource(
            // Episodes moved to a picked folder are content:// documents; the rest are files in the app folder.
            if (e.filePath.startsWith("content://")) e.filePath else Uri.fromFile(File(e.filePath)).toString(), e.quality, "",
        )
        _state.update {
            it.copy(
                // Offline there may be no detail response, so rebuild the essentials from the download row.
                anime = it.anime ?: Anime(e.animeId, e.animeTitle, poster = e.animePoster),
                episode = episode.copy(
                    number = episode.number.ifBlank { e.episodeNumber },
                    title = e.episodeTitle.ifBlank { episode.title },
                    thumbnail = episode.thumbnail.ifBlank { e.episodeThumbnail },
                ),
                sources = listOf(local),
                source = local,
                recommended = local,
                startPositionMs = resumeAt,
                loading = false,
                offline = true,
            )
        }
        loadNeighbours(_state.value.episode)
        return true
    }

    fun downloadCurrent(source: StreamSource) {
        val s = _state.value
        val anime = s.anime ?: return
        viewModelScope.launch {
            val wifiOnly = settings.value.downloadWifiOnly
            downloads.enqueue(anime, s.episode, source, wifiOnly)
                .onSuccess { postMessage(if (wifiOnly) UiText(R.string.watch_msg_download_wifi) else UiText(R.string.watch_msg_download_started, listOf(source.quality))) }
                .onFailure { postMessage(UiText(R.string.common_download_failed, listOf(it.friendlyText()))) }
        }
    }

    fun deleteDownload() {
        val id = _state.value.episode.id
        viewModelScope.launch {
            downloads.delete(id)
            postMessage(UiText(R.string.watch_msg_download_deleted))
        }
    }

    private fun postMessage(text: UiText) = _state.update { it.copy(message = text) }
    fun messageShown() = _state.update { it.copy(message = null) }

    private suspend fun loadNeighbours(episode: Episode) {
        val next = repo.adjacentEpisode(animeId, episode, newer = true)
        val prev = repo.adjacentEpisode(animeId, episode, newer = false)
        val page = repo.pageOf(animeId, episode.id)
        val nearby = page?.let { repo.episodePage(animeId, it).getOrNull() }?.sortedBy { it.sortKey }.orEmpty()
        if (_state.value.episode.id == episode.id) {
            _state.update { it.copy(next = next, previous = prev, nearby = nearby) }
        }
    }

    fun selectSource(source: StreamSource, currentPositionMs: Long) {
        if (source.height > 0) sessionHeight = source.height
        sourceStartedAt = System.currentTimeMillis()
        sourceSuccessRecordedFor = null
        _state.update { it.copy(source = source, startPositionMs = currentPositionMs) }
    }

    /** Called on the first rendered frame: the source proved it works, so Smart Source learns from it. */
    fun onSourceStarted() {
        val s = _state.value
        if (s.offline) return
        val source = s.source ?: return
        if (sourceSuccessRecordedFor == source.url) return
        sourceSuccessRecordedFor = source.url
        val elapsed = if (sourceStartedAt > 0) System.currentTimeMillis() - sourceStartedAt else 0
        appScope.launch { runCatching { library.recordSourceOutcome(source.reliabilityKey(), success = true, startupMs = elapsed) } }
    }

    /** Remembers a failed source so the next episode prefers a working alternative. */
    private fun recordSourceFailure(source: StreamSource) {
        if (_state.value.offline) return
        appScope.launch { runCatching { library.recordSourceOutcome(source.reliabilityKey(), success = false) } }
    }

    /**
     * Switches to the next lower quality after a playback error. Returns false when playing offline
     * or when nothing lower is left, so the caller shows the error instead.
     */
    fun fallBack(positionMs: Long): Boolean {
        val s = _state.value
        val current = s.source ?: return false
        if (s.offline) return false
        failedUrls += current.url
        recordSourceFailure(current)
        val lower = s.sources.nextLowerThan(current, failedUrls)
        DebugLog.log("player", "fallback dari=${current.url} lower=${lower?.url}")
        if (lower == null) return false
        sourceStartedAt = System.currentTimeMillis()
        sourceSuccessRecordedFor = null
        _state.update {
            it.copy(
                source = lower,
                recommended = lower,
                startPositionMs = positionMs,
                message = UiText(R.string.watch_msg_quality_fallback, listOf(current.quality, lower.quality)),
            )
        }
        return true
    }

    fun markOpStart(positionMs: Long) = saveOpMark(markOp(opMark.value, positionMs, isStart = true))
    fun markOpEnd(positionMs: Long) = saveOpMark(markOp(opMark.value, positionMs, isStart = false))
    fun setVideoResize(mode: VideoResize) {
        viewModelScope.launch { settingsStore.setVideoResize(mode) }
    }

    fun clearOpMark() {
        viewModelScope.launch { settingsStore.clearOpMark(animeId) }
    }

    private fun saveOpMark(mark: OpMark) {
        viewModelScope.launch { settingsStore.setOpMark(animeId, mark) }
    }

    fun playNext() {
        _state.value.next?.let(::play)
    }

    fun playPrevious() {
        _state.value.previous?.let(::play)
    }

    fun retry() = play(_state.value.episode)

    fun saveProgress(positionMs: Long, durationMs: Long): Job? {
        val s = _state.value
        val anime = s.anime ?: return null
        // Ignore the first few seconds so merely opening an episode doesn't clutter history.
        if (durationMs <= 0 || positionMs < 5_000) return null
        return appScope.launch {
            library.saveProgress(anime, s.episode, positionMs, durationMs)
            // saveProgress runs every 5 s; the quest counts each episode id only once, so repeats are no-ops.
            if (ProfileRules.episodeWatched(positionMs, durationMs)) profile?.onEpisodeWatched(s.episode.id)
        }
    }

    /** Leaving the episode (stopped, ended): save, then let launcher surfaces show it. */
    fun onPlayerExit(positionMs: Long, durationMs: Long) {
        val save = saveProgress(positionMs, durationMs)
        appScope.launch {
            save?.join() // so the widget reads this episode, not the previous one
            refreshHomeSurfaces()
        }
    }

    /** Real playing time for statistics, independent of playback speed. */
    fun addWatchTime(ms: Long) {
        appScope.launch {
            library.addWatchTime(ms)
            profile?.recordWatch(ms)
        }
    }
}
