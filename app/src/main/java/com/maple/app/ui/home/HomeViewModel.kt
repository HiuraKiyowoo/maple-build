package com.maple.app.ui.home

import com.maple.app.util.UiText
import com.maple.app.data.backup.BackupRepository
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.collectLatest
import com.maple.app.data.pickForYou
import com.maple.app.data.tasteWeights
import com.maple.app.data.Anime
import com.maple.app.data.AnimeRepository
import com.maple.app.data.LatestRelease
import com.maple.app.data.LibraryRepository
import com.maple.app.data.UpdateRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import com.maple.app.data.AppInstaller
import com.maple.app.data.local.SettingsStore
import com.maple.app.data.remote.NetworkStatus
import com.maple.app.data.local.ContentPreferenceEntity
import com.maple.app.data.local.WatchHistoryEntity
import com.maple.app.util.Day
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

data class HomeFeed(
    val popular: List<Anime> = emptyList(),
    val today: List<Anime> = emptyList(),
    val thisSeason: List<Anime> = emptyList(),
    /** Titles with a freshly released episode, newest first. */
    val latest: List<LatestRelease> = emptyList(),
    /** Editorial trending picks, rendered as landscape (16:9) cards. */
    val hot: List<Anime> = emptyList(),
    /** Titles newly added to the catalogue (not new episodes of existing ones). */
    val fresh: List<Anime> = emptyList(),
    /** Recommendations from the collection's genres; empty until there is something to learn from. */
    val forYou: List<Anime> = emptyList(),
    /** Oppadrama drama/series listing. */
    val oppaDrama: List<Anime> = emptyList(),
    /** Oppadrama film listing. */
    val oppaFilm: List<Anime> = emptyList(),
    /** LK21 horror films. */
    val horror: List<Anime> = emptyList(),
    val loading: Boolean = true,
    /** Pull-to-refresh in progress (its own indicator). */
    val refreshing: Boolean = false,
    /** Quiet background refresh while data is already on screen (the top-bar hairline). */
    val syncing: Boolean = false,
    /** What is on screen came from the disk cache, not yet confirmed by the network. */
    val stale: Boolean = false,
    val error: UiText? = null,
) {
    val hasData: Boolean get() = popular.isNotEmpty() || thisSeason.isNotEmpty() || latest.isNotEmpty() ||
        oppaDrama.isNotEmpty() || oppaFilm.isNotEmpty() || horror.isNotEmpty()
}

/** One row of the "Lanjutkan" shelf. */
sealed interface HomeContinue {
    val updatedAt: Long

    data class Anime(val entry: WatchHistoryEntity) : HomeContinue {
        override val updatedAt: Long get() = entry.updatedAt
    }
}

/** Releases from the user's collection since the previous Beranda visit. */
data class HomeUpdates(val anime: Int = 0) {
    val total: Int get() = anime
}

data class HomeUiState(
    val feed: HomeFeed = HomeFeed(),
    val continueItems: List<HomeContinue> = emptyList(),
    val updates: HomeUpdates = HomeUpdates(),
    /** Latest episode feed narrowed to the user's collection; personalises the top of Beranda. */
    val collectionLatest: List<LatestRelease> = emptyList(),
) {
    /** Most-watched titles airing this season; all-time popular only if the schedule is unavailable. */
    val hero: List<Anime> get() = feed.thisSeason.ifEmpty { feed.popular }
        .filter { it.poster.isNotBlank() }
        .sortedByDescending { it.views }
        .take(8)
}

class HomeViewModel(
    private val anime: AnimeRepository,
    private val library: LibraryRepository,
    private val updateRepository: UpdateRepository,
    private val settingsStore: SettingsStore,
    private val networkStatus: NetworkStatus,
    val backup: BackupRepository,
    private val installer: AppInstaller? = null,
) : ViewModel() {

    /** A fresh install (nothing watched or saved) gets one offer to restore a backup file. */
    val showRestorePrompt: StateFlow<Boolean> =
        combine(
            library.allHistory,
            library.favoriteList,
            settingsStore.backup,
        ) { history, animeFavorites, backup ->
            history.isEmpty() && animeFavorites.isEmpty() && !backup.promptDismissed
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    fun dismissRestorePrompt() = viewModelScope.launch { settingsStore.dismissBackupPrompt() }

    /** Long-press/close action on the Lanjutkan shelf. */
    fun hideFromContinue(item: HomeContinue) = viewModelScope.launch {
        when (item) {
            is HomeContinue.Anime -> library.hideAnimeFromContinue(item.entry.animeId)
        }
    }

    private val feed = MutableStateFlow(HomeFeed())

    /** Non-null when a newer GitHub release exists (checked at most once every 6 hours). */
    private val _update = MutableStateFlow<UpdateRepository.UpdateInfo?>(null)
    val update: StateFlow<UpdateRepository.UpdateInfo?> = _update.asStateFlow()

    val favoriteIds: StateFlow<Set<String>> = library.favoriteList
        .map { list -> list.mapTo(HashSet()) { it.animeId } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    fun toggleFavorite(anime: Anime) {
        viewModelScope.launch { library.setFavorite(anime, anime.id !in favoriteIds.value) }
    }

    /** Where the in-app update stands: idle, downloading (0..1, or -1 when the size is unknown), or failed. */
    sealed interface Install {
        data object Idle : Install
        data class Downloading(val progress: Float) : Install
        data object NeedsPermission : Install
        data object Failed : Install
    }

    private val _install = MutableStateFlow<Install>(Install.Idle)
    val install: StateFlow<Install> = _install.asStateFlow()
    private var installJob: Job? = null

    /** Downloads the update and opens the system installer; asks for the install permission first when missing. */
    fun installUpdate() {
        val installer = installer ?: return
        val url = _update.value?.apkUrl ?: return
        if (_install.value is Install.Downloading) return
        if (!installer.canInstall()) {
            _install.value = Install.NeedsPermission
            return
        }
        installJob = viewModelScope.launch {
            _install.value = Install.Downloading(0f)
            _install.value = try {
                val apk = installer.download(url) { p -> _install.value = Install.Downloading(p) }
                installer.install(apk)
                Install.Idle
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Install.Failed
            }
        }
    }

    fun permissionIntent() = installer?.installPermissionIntent()

    /** Back from the permission screen: try again when it was granted. */
    fun onPermissionResult() {
        if (installer?.canInstall() == true) {
            _install.value = Install.Idle
            installUpdate()
        }
    }

    /** Hides the update banner until the next release. */
    fun dismissUpdate() {
        _update.value?.let { info ->
            viewModelScope.launch { settingsStore.dismissUpdate(info.tag) }
        }
        _update.value = null
    }

    private val lastHomeOpen = MutableStateFlow<Long?>(null)

    /** Episode progress, minus titles the user hid from Lanjutkan. */
    private val continueItems = combine(
        library.continueWatching(30),
        library.titlePreferences(),
    ) { animeRows, prefs ->
        val hidden = prefs.filter { it.hiddenFromContinue }.mapTo(HashSet()) { it.key }
        animeRows
            .filter { ContentPreferenceEntity.anime(it.animeId) !in hidden }
            .map { HomeContinue.Anime(it) }
            .sortedByDescending { it.updatedAt }
            .take(15)
    }

    private data class LibrarySnapshot(
        val favoriteAnime: List<com.maple.app.data.local.FavoriteEntity>,
        val lastOpen: Long?,
    )

    private val librarySnapshot = combine(
        library.favoriteList,
        lastHomeOpen,
    ) { a, last -> LibrarySnapshot(a, last) }

    val state: StateFlow<HomeUiState> = combine(feed, continueItems, librarySnapshot) { f, cw, lib ->
        val animeIds = lib.favoriteAnime.mapTo(HashSet()) { it.animeId }
        val last = lib.lastOpen
        HomeUiState(
            feed = f,
            continueItems = cw,
            updates = HomeUpdates(
                anime = if (last == null) 0 else f.latest.count { it.anime.id in animeIds && updatedAtMs(it.updatedAt) > last },
            ),
            collectionLatest = f.latest.filter { it.anime.id in animeIds },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeUiState())

    val today: Day = Day.today()

    private val loader = HomeFeedLoader(anime, today)

    /** Called when Beranda actually appears, so the summary covers the time since the previous visit. */
    fun onOpened() = viewModelScope.launch {
        // Capture the previous visit before overwriting it; this drives the update summary.
        lastHomeOpen.value = settingsStore.lastHomeOpen()
        settingsStore.markHomeOpened()
    }

    init {
        // Rekomendasi: taste from favourites + watch history, personal picks first, general picks always fill
        // the row so a brand-new user still sees something. Metadata is fetched from the repository when the
        // cache does not have it, and the row recomputes whenever the collection or history changes.
        viewModelScope.launch {
            // Only the general source lists, so writing forYou back into feed cannot retrigger this loop.
            val generalPool = feed.map { Triple(it.popular, it.hot, it.thisSeason) }.distinctUntilChanged()
            combine(library.favoriteList, library.allHistory, generalPool) { favs, hist, general ->
                Triple(favs, hist, general)
            }.collectLatest { (favs, hist, general) ->
                val recentIds = hist.sortedByDescending { it.updatedAt }.map { it.animeId }.distinct().take(4)
                val watched = recentIds.mapNotNull { id ->
                    anime.cachedAnime(id) ?: anime.detail(id).getOrNull()?.also { anime.prime(it) }
                }
                val favGenres = favs.map { it.genres.split(',').map(String::trim).filter(String::isNotEmpty) }
                val taste = tasteWeights(favGenres, watched.map { it.genres })
                val exclude = favs.mapTo(HashSet()) { it.animeId }.apply { addAll(recentIds) }
                val seeds = (watched + favs.mapNotNull { anime.cachedAnime(it.animeId) })
                    .distinctBy { it.id }
                    .take(2)
                val personal = seeds.flatMap { anime.similarCandidates(it).getOrNull().orEmpty() }
                val (popular, hot, season) = general
                val generalList = popular + hot + season + feed.value.latest.map { it.anime }
                feed.update { it.copy(forYou = pickForYou(personal, generalList, taste, exclude)) }
            }
        }
    }

    init {
        viewModelScope.launch {
            // Last saved feed first, so Beranda draws at once; the network load below replaces it.
            val cached = loader.fetch(cacheOnly = true)
            feed.value.reduce(cached, fromCache = true, online = online())?.let { feed.value = it }
        }
        load(refreshing = false)
        viewModelScope.launch { _update.value = updateRepository.check() }
        viewModelScope.launch {
            networkStatus.state.map { it.online }.distinctUntilChanged().drop(1).filter { it }.collect {
                if (shouldAutoRefresh(feed.value)) load(refreshing = false)
            }
        }
        viewModelScope.launch {
            settingsStore.matureContent.distinctUntilChanged().drop(1).collect {
                // Rebuild the shelves immediately when the global content filter changes.
                load(refreshing = false)
            }
        }
    }

    /** Setelan filter konten 18+ — beranda memakainya untuk menampilkan sumber dewasa. */
    val matureContent: StateFlow<Boolean> = settingsStore.matureContent
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    fun refresh() {
        load(refreshing = true)
    }

    private fun online() = networkStatus.state.value.online

    private fun load(refreshing: Boolean) {
        feed.update {
            it.copy(loading = !refreshing && !it.hasData, refreshing = refreshing, syncing = !refreshing && it.hasData, error = null)
        }
        viewModelScope.launch {
            // The network is often not ready at cold start; retry quietly before showing an error.
            repeat(AUTO_RETRIES) { attempt ->
                val hitsBefore = networkStatus.cacheHits
                val result = loader.fetch(cacheOnly = false)
                val servedFromCache = networkStatus.cacheHits != hitsBefore
                val last = attempt == AUTO_RETRIES - 1
                if (result.error == null || last) {
                    feed.value.reduce(result, fromCache = false, online = online(), servedFromCache)?.let { feed.value = it }
                    // Cached answer while the network looks up (not ready yet at cold start): keep retrying for fresh data.
                    if (!servedFromCache || last || !online()) return@launch
                }
                delay(2_000L * (attempt + 1))
            }
        }
    }

    private companion object {
        const val AUTO_RETRIES = 3
    }
}

private fun updatedAtMs(raw: String): Long = runCatching {
    SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("Asia/Jakarta")
        isLenient = false
    }.parse(raw.trim())?.time ?: 0L
}.getOrDefault(0L)
