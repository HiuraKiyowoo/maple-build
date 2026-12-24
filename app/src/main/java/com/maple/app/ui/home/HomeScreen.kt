package com.maple.app.ui.home

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SystemUpdateAlt
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.maple.app.R
import com.maple.app.data.Anime
import com.maple.app.data.LatestRelease
import com.maple.app.data.UpdateRepository
import com.maple.app.data.local.WatchHistoryEntity
import com.maple.app.ui.components.ErrorState
import com.maple.app.ui.components.IconWithTooltip
import com.maple.app.ui.components.LocalNavBarPadding
import com.maple.app.ui.components.MapleSnackbarHost
import com.maple.app.ui.components.NetImage
import com.maple.app.ui.components.RefreshHairline
import com.maple.app.ui.components.SkeletonBox
import com.maple.app.ui.motion.Motion
import com.maple.app.ui.motion.OpenAnime
import com.maple.app.ui.settings.rememberRestoreFlow
import com.maple.app.ui.theme.PlusJakarta
import com.maple.app.util.mapleViewModel
import com.maple.app.util.typeLabel
import kotlinx.coroutines.launch

@Composable
fun HomeRoute(
    onAnimeClick: OpenAnime,
    onContinue: (WatchHistoryEntity) -> Unit,
    onSearch: () -> Unit,
    onSettings: () -> Unit,
    onSchedule: () -> Unit,
    onExplore: (genre: String?) -> Unit,
) {
    val vm: HomeViewModel = mapleViewModel { c, _ ->
        HomeViewModel(
            c.animeRepository, c.libraryRepository, c.updateRepository, c.settingsStore,
            c.networkStatus, c.backupRepository, c.appInstaller,
        )
    }
    val state by vm.state.collectAsStateWithLifecycle()
    val update by vm.update.collectAsStateWithLifecycle()
    val install by vm.install.collectAsStateWithLifecycle()
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { vm.onPermissionResult() }
    LaunchedEffect(install) {
        if (install is HomeViewModel.Install.NeedsPermission) vm.permissionIntent()?.let { permissionLauncher.launch(it) }
    }
    val favoriteIds by vm.favoriteIds.collectAsStateWithLifecycle()
    val showRestore by vm.showRestorePrompt.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.onOpened() }
    val animeList = rememberLazyListState()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val restore = rememberRestoreFlow(
        vm.backup,
        onRestored = { vm.dismissRestorePrompt() },
        onMessage = { message -> scope.launch { snackbar.showSnackbar(message) } },
    )
    Box(Modifier.fillMaxSize()) {
        HomeScreen(
            state = state,
            favoriteIds = favoriteIds,
            onToggleFavorite = vm::toggleFavorite,
            onRefresh = vm::refresh,
            update = update,
            install = install,
            onInstallUpdate = vm::installUpdate,
            onDismissUpdate = vm::dismissUpdate,
            showRestore = showRestore,
            onRestore = restore,
            onDismissRestore = { vm.dismissRestorePrompt() },
            onAnimeClick = onAnimeClick,
            onContinue = onContinue,
            onHideContinue = vm::hideFromContinue,
            onSearch = onSearch,
            onSettings = onSettings,
            onSchedule = onSchedule,
            onExplore = onExplore,
            listState = animeList,
        )
        MapleSnackbarHost(
            snackbar,
            Modifier.align(Alignment.BottomCenter).padding(bottom = LocalNavBarPadding.current),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeScreen(
    state: HomeUiState,
    favoriteIds: Set<String>,
    onToggleFavorite: (Anime) -> Unit,
    onRefresh: () -> Unit,
    update: UpdateRepository.UpdateInfo?,
    install: HomeViewModel.Install,
    onInstallUpdate: () -> Unit,
    onDismissUpdate: () -> Unit,
    showRestore: Boolean,
    onRestore: () -> Unit,
    onDismissRestore: () -> Unit,
    onAnimeClick: OpenAnime,
    onContinue: (WatchHistoryEntity) -> Unit,
    onHideContinue: (HomeContinue) -> Unit,
    onSearch: () -> Unit,
    onSettings: () -> Unit,
    onSchedule: () -> Unit,
    onExplore: (String?) -> Unit,
    listState: androidx.compose.foundation.lazy.LazyListState,
) {
    val feed = state.feed
    val bg = MaterialTheme.colorScheme.background
    var showUpdateSheet by remember { mutableStateOf(false) }

    val heroHeight = (LocalConfiguration.current.screenHeightDp * 0.44f).coerceIn(330f, 430f).dp
    val heroFadeTail = 64.dp
    val solid by remember {
        derivedStateOf {
            val i = listState.firstVisibleItemIndex
            val o = listState.firstVisibleItemScrollOffset
            i > 1 || (i == 1 && o > 64)
        }
    }

    val picks = remember(feed) {
        (feed.fresh + feed.hot + feed.latest.map { it.anime } + feed.popular)
            .distinctBy { it.id }
            .take(4)
    }
    val top20 = remember(feed) { feed.popular.take(20) }
    val latestSeries = remember(feed) { feed.latest.filter { it.anime.type.equals("Series", true) } }
    val latestFilm = remember(feed) { feed.latest.filter { !it.anime.type.equals("Series", true) } }
    val todayItems = remember(feed) { feed.today.ifEmpty { feed.thisSeason } }
    val ongoing = remember(feed) { feed.thisSeason.ifEmpty { feed.today }.take(5) }

    Box(Modifier.fillMaxSize()) {
        // Fixed hero: stays put while the feed below scrolls up and covers it.
        val heroAnime = state.hero.firstOrNull()
        Crossfade(feed.loading && heroAnime == null, animationSpec = tween(Motion.Medium), label = "hero") { loading ->
            if (loading) {
                SkeletonBox(Modifier.fillMaxWidth().height(heroHeight + heroFadeTail), RoundedCornerShape(0.dp))
            } else if (heroAnime != null) {
                HomeHero(heroAnime, Modifier.fillMaxWidth().height(heroHeight + heroFadeTail), tailPadding = heroFadeTail) { onAnimeClick(it, "home-hero") }
            } else {
                Spacer(Modifier.fillMaxWidth().height(heroHeight))
            }
        }

        PullToRefreshBox(isRefreshing = feed.refreshing, onRefresh = onRefresh, modifier = Modifier.fillMaxSize()) {
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(bottom = 24.dp + LocalNavBarPadding.current),
                modifier = Modifier.fillMaxSize(),
            ) {
                item(key = "heroSpacer") { Spacer(Modifier.fillMaxWidth().height(heroHeight)) }
                // The transparent leading edge makes a section fade in as it slides over the hero.
                item(key = "fade") {
                    Box(
                        Modifier.fillMaxWidth().height(64.dp).background(
                            Brush.verticalGradient(listOf(Color.Transparent, bg)),
                        ),
                    )
                }

                if (update != null) {
                    item(key = "updateBanner") {
                        FeedBlock { UpdateBanner(update, onClick = { showUpdateSheet = true }, onDismiss = onDismissUpdate) }
                    }
                }
                if (showRestore) {
                    item(key = "restoreBanner") { FeedBlock { RestoreBanner(onRestore, onDismissRestore) } }
                }
                if (state.updates.total > 0) {
                    item(key = "updatesSummary") { FeedBlock { UpdatesSummary(state.updates) } }
                }
                if (feed.error != null && feed.popular.isEmpty()) {
                    item(key = "error") { FeedBlock { ErrorState(feed.error, onRefresh) } }
                }

                if (picks.isNotEmpty()) {
                    item(key = "picks") {
                        FeedBlock {
                            HomeSection(stringResource(R.string.browse_home_picks), onSeeAll = { onExplore(null) }) {
                                PicksGrid(picks) { onAnimeClick(it, "home-picks") }
                            }
                        }
                    }
                }
                if (feed.hot.isNotEmpty()) {
                    item(key = "hot") {
                        FeedBlock {
                            HomeSection(stringResource(R.string.browse_home_hot), onSeeAll = { onExplore(null) }) {
                                WiseRow(feed.hot) { onAnimeClick(it, "home-hot") }
                            }
                        }
                    }
                }
                if (top20.isNotEmpty()) {
                    item(key = "top20") {
                        FeedBlock {
                            HomeSection(stringResource(R.string.browse_home_top20), onSeeAll = { onExplore(null) }) {
                                Top20Row(top20) { onAnimeClick(it, "home-top20") }
                            }
                        }
                    }
                }
                if (latestSeries.isNotEmpty()) {
                    item(key = "latestSeries") {
                        FeedBlock {
                            HomeSection(stringResource(R.string.browse_home_ep_series), onSeeAll = { onSchedule() }) {
                                ReleaseRow(latestSeries, badge = stringResource(R.string.common_new_upper)) { onAnimeClick(it, "home-latest-series") }
                            }
                        }
                    }
                }
                if (latestFilm.isNotEmpty()) {
                    item(key = "latestFilm") {
                        FeedBlock {
                            HomeSection(stringResource(R.string.browse_home_ep_film), onSeeAll = { onExplore(null) }) {
                                ReleaseRow(latestFilm, badge = stringResource(R.string.common_new_upper)) { onAnimeClick(it, "home-latest-film") }
                            }
                        }
                    }
                }
                if (todayItems.isNotEmpty()) {
                    item(key = "today") {
                        FeedBlock {
                            HomeSection(stringResource(R.string.browse_home_today), onSeeAll = { onSchedule() }) {
                                TodayRow(todayItems) { onAnimeClick(it, "home-today") }
                            }
                        }
                    }
                }
                if (feed.fresh.isNotEmpty()) {
                    item(key = "fresh") {
                        FeedBlock {
                            HomeSection(stringResource(R.string.browse_home_new_added), onSeeAll = { onExplore(null) }) {
                                FreshRow(feed.fresh) { onAnimeClick(it, "home-fresh") }
                            }
                        }
                    }
                }
                if (ongoing.isNotEmpty()) {
                    item(key = "ongoing") {
                        FeedBlock {
                            HomeSection(stringResource(R.string.browse_home_airing), onSeeAll = { onSchedule() }) {
                                FeatureGrid(ongoing, badge = stringResource(R.string.common_status_airing)) { onAnimeClick(it, "home-ongoing") }
                            }
                        }
                    }
                }
                if (feed.oppaDrama.isNotEmpty()) {
                    item(key = "oppaDrama") {
                        FeedBlock {
                            HomeSection(stringResource(R.string.browse_home_oppa_drama)) {
                                FeatureRow(feed.oppaDrama) { onAnimeClick(it, "home-oppa-drama") }
                            }
                        }
                    }
                }
                if (feed.oppaFilm.isNotEmpty()) {
                    item(key = "oppaFilm") {
                        FeedBlock {
                            HomeSection(stringResource(R.string.browse_home_oppa_film)) {
                                FeatureRow(feed.oppaFilm) { onAnimeClick(it, "home-oppa-film") }
                            }
                        }
                    }
                }
                if (feed.horror.isNotEmpty()) {
                    item(key = "horror") {
                        FeedBlock {
                            HomeSection(stringResource(R.string.browse_home_horror), onSeeAll = { onExplore("Horror") }) {
                                FeatureGrid(feed.horror, badge = stringResource(R.string.browse_home_horror)) { onAnimeClick(it, "home-horror") }
                            }
                        }
                    }
                }
            }

            HomeTopBar(
                solid = solid,
                syncing = feed.syncing,
                onSearch = onSearch,
                onSettings = onSettings,
            )
        }
    }

    if (showUpdateSheet && update != null) {
        UpdateSheet(update, install, onInstall = onInstallUpdate, onDismiss = { showUpdateSheet = false })
    }
}

@Composable
private fun FeedBlock(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background)) { content() }
}

/** Hero matches the preview: poster centred over a blurred copy, gradient scrim, badge + title + meta. */
@Composable
private fun HomeHero(anime: Anime, modifier: Modifier = Modifier, tailPadding: Dp = 0.dp, onClick: (Anime) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val res = LocalContext.current.resources
    val art = anime.poster.ifBlank { anime.cover }
    Box(modifier.clipToBounds().clickable { onClick(anime) }) {
        NetImage(art, Modifier.fillMaxSize().blur(18.dp, BlurredEdgeTreatment.Rectangle), null)
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.25f)))
        NetImage(art, Modifier.fillMaxHeight().fillMaxWidth(0.76f).align(Alignment.Center), anime.title)
        Box(
            Modifier.fillMaxSize().background(
                Brush.horizontalGradient(
                    0f to colors.background.copy(alpha = 0.92f),
                    0.52f to colors.background.copy(alpha = 0.16f),
                    1f to colors.background.copy(alpha = 0.52f),
                ),
            ),
        )
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    0f to colors.background.copy(alpha = 0.68f),
                    0.30f to Color.Transparent,
                    0.66f to colors.background.copy(alpha = 0.10f),
                    1f to colors.background,
                ),
            ),
        )
        Column(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 14.dp + tailPadding),
        ) {
            val badge = anime.genres.firstOrNull()?.takeIf { it.isNotBlank() }
                ?: typeLabel(res, anime.type).takeIf { it.isNotBlank() }
            if (badge != null) {
                Text(
                    badge,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.ExtraBold,
                    color = colors.onPrimary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(3.dp))
                        .background(colors.primary)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
                Spacer(Modifier.height(8.dp))
            }
            Text(
                anime.title,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.ExtraBold,
                color = Color.White,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val meta = listOf(
                anime.displayYear,
                typeLabel(res, anime.type),
                if (anime.isOngoing) stringResource(R.string.common_status_airing) else null,
                if (anime.rating > 0.0) "★ " + String.format(java.util.Locale.US, "%.1f", anime.rating) else null,
            ).filter { !it.isNullOrBlank() }.joinToString(" · ")
            if (meta.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(meta, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.72f))
            }
        }
    }
}

@Composable
private fun HomeSection(
    title: String,
    onSeeAll: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(top = 24.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (onSeeAll != null) {
                Text(
                    stringResource(R.string.browse_home_see_all),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.clip(RoundedCornerShape(4.dp)).clickable { onSeeAll() }.padding(4.dp),
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        content()
    }
}

private val CardShape = RoundedCornerShape(3.dp)

@Composable
private fun Badge(text: String, modifier: Modifier = Modifier, rounded: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    Text(
        text,
        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, lineHeight = 12.sp),
        fontWeight = FontWeight.ExtraBold,
        color = colors.onPrimary,
        maxLines = 1,
        modifier = modifier
            .clip(if (rounded) RoundedCornerShape(3.dp) else RoundedCornerShape(bottomEnd = 4.dp))
            .background(colors.primary)
            .padding(horizontal = 6.dp, vertical = 3.dp),
    )
}

/** Landscape artwork card used across the home shelves. */
@Composable
private fun LandscapeCard(
    anime: Anime,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    aspect: Float = 16f / 10.8f,
    titleSize: Int = 16,
    badge: String? = null,
    cat: String? = null,
    ep: String? = null,
    rank: String? = null,
) {
    val res = LocalContext.current.resources
    val colors = MaterialTheme.colorScheme
    val catText = cat ?: run {
        val g = anime.genres.firstOrNull()
        if (!g.isNullOrBlank()) g else typeLabel(res, anime.type)
    }
    val epText = ep ?: listOf(anime.displayYear, anime.duration).firstOrNull { it.isNotBlank() }.orEmpty()
    Column(modifier.clickable { onClick() }) {
        Box(Modifier.fillMaxWidth().aspectRatio(aspect).clip(CardShape).background(colors.surfaceContainerHigh)) {
            NetImage(anime.cover.ifBlank { anime.poster }, Modifier.fillMaxSize(), anime.title)
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.18f),
                        0.5f to Color.Transparent,
                        1f to Color.Black.copy(alpha = 0.86f),
                    ),
                ),
            )
            if (rank != null) {
                Badge(rank, Modifier.align(Alignment.TopStart).padding(7.dp), rounded = true)
            } else if (!badge.isNullOrBlank()) {
                Badge(badge, Modifier.align(Alignment.TopStart))
            }
            Column(Modifier.align(Alignment.BottomStart).padding(horizontal = 9.dp, vertical = 7.dp)) {
                if (catText.isNotBlank()) {
                    Text(
                        catText,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        fontWeight = FontWeight.Bold,
                        color = colors.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (epText.isNotBlank()) {
                    Text(
                        epText,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            anime.title,
            style = MaterialTheme.typography.titleSmall.copy(fontSize = titleSize.sp),
            fontWeight = FontWeight.Bold,
            color = colors.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PicksGrid(items: List<Anime>, onClick: (Anime) -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        items.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { anime ->
                    LandscapeCard(
                        anime,
                        onClick = { onClick(anime) },
                        modifier = Modifier.weight(1f),
                        aspect = 16f / 9.6f,
                        titleSize = 15,
                        badge = stringResource(R.string.browse_home_picks),
                    )
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun WiseRow(items: List<Anime>, onClick: (Anime) -> Unit) {
    val w = (LocalConfiguration.current.screenWidthDp * 0.84f).dp
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(items, key = { it.id }) { anime ->
            LandscapeCard(
                anime,
                onClick = { onClick(anime) },
                modifier = Modifier.width(w),
                aspect = 16f / 9f,
                titleSize = 17,
                badge = stringResource(R.string.browse_home_hot),
            )
        }
    }
}

@Composable
private fun Top20Row(items: List<Anime>, onClick: (Anime) -> Unit) {
    val w = (LocalConfiguration.current.screenWidthDp * 0.68f).dp
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        itemsIndexed(items, key = { _, a -> a.id }) { index, anime ->
            LandscapeCard(
                anime,
                onClick = { onClick(anime) },
                modifier = Modifier.width(w),
                aspect = 16f / 10.8f,
                titleSize = 17,
                rank = "No. ${index + 1}",
            )
        }
    }
}

@Composable
private fun ReleaseRow(items: List<LatestRelease>, badge: String, onClick: (Anime) -> Unit) {
    val w = (LocalConfiguration.current.screenWidthDp * 0.68f).dp
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(items, key = { it.anime.id }) { release ->
            val a = release.anime
            LandscapeCard(
                a,
                onClick = { onClick(a) },
                modifier = Modifier.width(w),
                aspect = 16f / 10.8f,
                titleSize = 17,
                badge = badge,
                cat = a.genres.firstOrNull()?.takeIf { it.isNotBlank() } ?: typeLabel(LocalContext.current.resources, a.type),
                ep = release.episodeLabel.ifBlank { a.displayYear },
            )
        }
    }
}

@Composable
private fun FreshRow(items: List<Anime>, onClick: (Anime) -> Unit) {
    val w = (LocalConfiguration.current.screenWidthDp * 0.68f).dp
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(items, key = { it.id }) { anime ->
            LandscapeCard(
                anime,
                onClick = { onClick(anime) },
                modifier = Modifier.width(w),
                aspect = 16f / 10.8f,
                titleSize = 17,
                badge = stringResource(R.string.browse_home_new_added),
            )
        }
    }
}

@Composable
private fun FeatureRow(items: List<Anime>, onClick: (Anime) -> Unit) {
    val w = (LocalConfiguration.current.screenWidthDp * 0.68f).dp
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(items, key = { it.id }) { anime ->
            LandscapeCard(
                anime,
                onClick = { onClick(anime) },
                modifier = Modifier.width(w),
                aspect = 16f / 10.8f,
                titleSize = 17,
                cat = anime.genres.firstOrNull()?.takeIf { it.isNotBlank() } ?: typeLabel(LocalContext.current.resources, anime.type),
                ep = anime.displayYear.ifBlank { anime.status },
            )
        }
    }
}

/** Brand tile + portrait cards, like Viu's "Liburan bareng tvN Movies". */
@Composable
private fun TodayRow(items: List<Anime>, onClick: (Anime) -> Unit) {
    val w = (LocalConfiguration.current.screenWidthDp * 0.355f).dp
    val colors = MaterialTheme.colorScheme
    val res = LocalContext.current.resources
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "brand-tile") {
            Column(
                Modifier.width(w).aspectRatio(4f / 4.95f).clip(CardShape)
                    .background(Brush.linearGradient(listOf(colors.primary, colors.tertiary))),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    "maple",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.ExtraBold,
                    color = colors.onPrimary,
                    letterSpacing = (-0.03).em,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    stringResource(R.string.browse_home_today).uppercase(),
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp, letterSpacing = 1.2.sp),
                    fontWeight = FontWeight.ExtraBold,
                    color = colors.onPrimary.copy(alpha = 0.75f),
                )
            }
        }
        items(items, key = { it.id }) { anime ->
            Column(Modifier.width(w).clickable { onClick(anime) }) {
                Box(Modifier.fillMaxWidth().aspectRatio(4f / 4.95f).clip(CardShape).background(colors.surfaceContainerHigh)) {
                    NetImage(anime.poster.ifBlank { anime.cover }, Modifier.fillMaxSize(), anime.title)
                    Box(
                        Modifier.fillMaxSize().background(
                            Brush.verticalGradient(
                                0f to Color.Black.copy(alpha = 0.12f),
                                0.55f to Color.Transparent,
                                1f to Color.Black.copy(alpha = 0.80f),
                            ),
                        ),
                    )
                    Badge(
                        if (anime.isOngoing) stringResource(R.string.common_status_airing) else stringResource(R.string.browse_home_today),
                        Modifier.align(Alignment.TopStart),
                    )
                    Column(Modifier.align(Alignment.BottomStart).padding(7.dp)) {
                        val g = anime.genres.firstOrNull()?.takeIf { it.isNotBlank() } ?: typeLabel(res, anime.type)
                        if (g.isNotBlank()) {
                            Text(g, style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp), color = colors.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Text(
                            anime.displayYear.ifBlank { anime.status },
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    anime.title,
                    style = MaterialTheme.typography.titleSmall.copy(fontSize = 14.sp),
                    fontWeight = FontWeight.Bold,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** One big landscape card on top, then a 2x2 grid of smaller cards. */
@Composable
private fun FeatureGrid(items: List<Anime>, badge: String, onClick: (Anime) -> Unit) {
    val first = items.firstOrNull() ?: return
    val minis = items.drop(1).take(4)
    Column(Modifier.padding(horizontal = 16.dp)) {
        LandscapeCard(
            first,
            onClick = { onClick(first) },
            modifier = Modifier.fillMaxWidth(),
            aspect = 16f / 9.4f,
            titleSize = 17,
            badge = badge,
        )
        if (minis.isNotEmpty()) {
            Spacer(Modifier.height(14.dp))
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                minis.chunked(2).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        row.forEach { anime ->
                            LandscapeCard(
                                anime,
                                onClick = { onClick(anime) },
                                modifier = Modifier.weight(1f),
                                aspect = 16f / 10.2f,
                                titleSize = 13,
                                badge = badge,
                            )
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

/** Tonal update banner: a primaryContainer card, whole card taps through to the release notes. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun UpdateBanner(info: UpdateRepository.UpdateInfo, onClick: () -> Unit, onDismiss: () -> Unit) {
    Surface(
        onClick = onClick,
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.padding(horizontal = 16.dp).padding(top = 14.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.SystemUpdateAlt, null, modifier = Modifier.size(24.dp))
            Text(
                stringResource(R.string.browse_update_banner, info.tag.removePrefix("v")),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            IconButton(onClick = onDismiss) {
                Icon(Icons.Rounded.Close, stringResource(R.string.browse_update_dismiss_cd), modifier = Modifier.size(18.dp))
            }
        }
    }
}

/** Tonal "since last visit" summary card in the secondary container role. */
@Composable
private fun UpdatesSummary(updates: HomeUpdates) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.padding(horizontal = 16.dp).padding(top = 14.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Notifications, null, modifier = Modifier.size(24.dp))
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(stringResource(R.string.ux_since_last), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.ux_updates_summary, updates.total), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/** Tonal restore banner: tertiaryContainer card with a fully rounded filled-tonal action. */
@Composable
private fun RestoreBanner(onRestore: () -> Unit, onDismiss: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.padding(horizontal = 16.dp).padding(top = 14.dp),
    ) {
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Restore, null, modifier = Modifier.size(24.dp))
                Text(
                    stringResource(R.string.browse_restore_prompt),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, stringResource(R.string.browse_restore_dismiss_cd), modifier = Modifier.size(18.dp))
                }
                FilledTonalButton(onClick = onRestore, contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp)) {
                    Text(stringResource(R.string.browse_restore), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun UpdateSheet(info: UpdateRepository.UpdateInfo, install: HomeViewModel.Install, onInstall: () -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.SystemUpdateAlt, null, tint = MaterialTheme.colorScheme.primary)
                Text(info.title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(start = 10.dp))
            }
            Text(info.tag.removePrefix("v"), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Text(
                if (info.notes.isBlank()) AnnotatedString(stringResource(R.string.browse_update_no_notes)) else releaseNotesText(info.notes),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState()),
            )
            when (install) {
                is HomeViewModel.Install.Downloading -> {
                    Text(stringResource(R.string.browse_update_downloading), style = MaterialTheme.typography.labelLarge)
                    if (install.progress >= 0f) LinearProgressIndicator(progress = { install.progress }, modifier = Modifier.fillMaxWidth())
                    else LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                else -> {
                    if (install == HomeViewModel.Install.Failed) {
                        Text(stringResource(R.string.browse_update_failed), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                    Button(
                        onClick = onInstall,
                        enabled = info.apkUrl != null,
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(vertical = 12.dp),
                    ) {
                        Icon(Icons.Rounded.SystemUpdateAlt, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.browse_update_install))
                    }
                    Text(
                        stringResource(R.string.browse_update_install_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/** Floating M3 top bar: transparent over the surface at rest, tonal surfaceContainer once scrolled. */
@Composable
fun HomeTopBar(solid: Boolean, syncing: Boolean, onSearch: () -> Unit, onSettings: () -> Unit) {
    val bg by androidx.compose.animation.animateColorAsState(
        if (solid) MaterialTheme.colorScheme.surfaceContainer else Color.Transparent,
        tween(Motion.Medium, easing = Motion.Emphasized),
        label = "topbarBg",
    )
    Column(Modifier.background(bg)) {
        Row(
            Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(start = 20.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Wordmark()
            Spacer(Modifier.weight(1f))
            IconWithTooltip(stringResource(R.string.browse_search), Icons.Rounded.Search, onSearch, tint = MaterialTheme.colorScheme.onSurface)
            IconWithTooltip(stringResource(R.string.browse_settings), Icons.Rounded.Settings, onSettings, tint = MaterialTheme.colorScheme.onSurface)
        }
        RefreshHairline(syncing)
    }
}

@Composable
fun Wordmark(onDark: Boolean = false) {
    val style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.ExtraBold, fontSize = 21.sp, letterSpacing = (-0.03).em)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Ma", style = style, color = MaterialTheme.colorScheme.primary)
        Text("ple", style = style, color = if (onDark) Color.White else MaterialTheme.colorScheme.onSurface)
    }
}
