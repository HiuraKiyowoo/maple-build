package com.maple.app.ui.home

import com.maple.app.R
import com.maple.app.ui.components.LiveDot
import com.maple.app.ui.components.HeroCardShape
import com.maple.app.ui.components.ListCardShape
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import com.maple.app.util.typeLabel
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.ui.res.stringResource
import com.maple.app.ui.settings.rememberRestoreFlow
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material.icons.rounded.Restore
import com.maple.app.ui.components.MapleSnackbarHost
import com.maple.app.ui.components.IconWithTooltip
import androidx.compose.foundation.layout.heightIn
import com.maple.app.ui.components.LocalNavBarPadding
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.Spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SystemUpdateAlt
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.maple.app.ui.theme.PlusJakarta
import com.maple.app.ui.components.ImageScrim
import com.maple.app.ui.components.Pill
import com.maple.app.ui.components.TagChip
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.collect
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.LocalIndication
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import com.maple.app.ui.motion.Motion
import com.maple.app.ui.motion.sharedPosterKey
import com.maple.app.ui.motion.sharedKey
import com.maple.app.ui.motion.pressScale
import com.maple.app.ui.motion.OpenAnime
import com.maple.app.data.Anime
import com.maple.app.data.UpdateRepository
import com.maple.app.data.local.WatchHistoryEntity
import com.maple.app.ui.components.ContinueWatchingCard
import com.maple.app.ui.components.ErrorState
import com.maple.app.ui.components.NetImage
import com.maple.app.ui.components.RefreshHairline
import com.maple.app.ui.components.PosterRow
import com.maple.app.ui.components.SectionHeader
import com.maple.app.ui.components.SkeletonBox
import com.maple.app.util.airTime
import com.maple.app.util.compactNumber
import com.maple.app.util.relativeTime
import com.maple.app.util.mapleViewModel
import kotlinx.coroutines.delay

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
            todayLabel = stringResource(vm.today.full),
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

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun HomeScreen(
    state: HomeUiState,
    favoriteIds: Set<String>,
    onToggleFavorite: (Anime) -> Unit,
    todayLabel: String,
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
    var showUpdateSheet by remember { mutableStateOf(false) }

    // The bar turns tonal once the hero card has mostly slid underneath it.
    val density = LocalDensity.current
    val solidThresholdPx = with(density) { (heroCardHeightDp(density.fontScale) * 0.6f).dp.toPx() }
    val solid by remember(solidThresholdPx) {
        derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > solidThresholdPx }
    }

    PullToRefreshBox(isRefreshing = feed.refreshing, onRefresh = onRefresh, modifier = Modifier.fillMaxSize()) {
        LazyColumn(state = listState, contentPadding = PaddingValues(bottom = 24.dp + LocalNavBarPadding.current), modifier = Modifier.fillMaxSize()) {
            item(key = "hero") {
                val heroLoading = feed.loading && state.hero.isEmpty()
                Crossfade(heroLoading, animationSpec = tween(Motion.Medium), label = "hero") { loading ->
                    if (loading) {
                        SkeletonBox(
                            Modifier.padding(top = heroClearance()).padding(horizontal = 20.dp)
                                .fillMaxWidth().height(heroCardHeightDp(LocalDensity.current.fontScale).dp),
                            shape = HeroCardShape,
                        )
                    } else if (state.hero.isNotEmpty()) {
                        HeroPager(state.hero, favoriteIds, onToggleFavorite) { onAnimeClick(it, "home-hero") }
                    } else {
                        Spacer(Modifier.windowInsetsTopHeight(WindowInsets.statusBars).height(72.dp))
                    }
                }
            }

            // Below the hero, not under the status bar where the edge-to-edge hero starts.
            if (update != null) {
                item(key = "updateBanner") {
                    UpdateBanner(update, onClick = { showUpdateSheet = true }, onDismiss = onDismissUpdate)
                }
            }

            if (showRestore) {
                item(key = "restoreBanner") { RestoreBanner(onRestore, onDismissRestore) }
            }

            if (state.updates.total > 0) {
                item(key = "updatesSummary") { UpdatesSummary(state.updates) }
            }

            if (feed.error != null && feed.popular.isEmpty()) {
                item { ErrorState(feed.error, onRefresh) }
            }

            if (state.continueItems.isNotEmpty()) {
                item(key = "cw") {
                    Section(stringResource(R.string.browse_home_continue)) {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 20.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            items(
                                state.continueItems,
                                key = { item -> "a-" + (item as HomeContinue.Anime).entry.episodeId },
                            ) { item ->
                                when (item) {
                                    is HomeContinue.Anime -> ContinueWatchingCard(
                                        item.entry,
                                        onClick = { onContinue(item.entry) },
                                        sharedOrigin = "home-cw",
                                        onHide = { onHideContinue(item) },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (state.collectionLatest.isNotEmpty()) {
                item(key = "collectionLatest") {
                    Section(stringResource(R.string.ux_collection_updates)) {
                        PosterRow(
                            state.collectionLatest.map { it.anime },
                            loading = false,
                            onClick = { onAnimeClick(it, "home-collection") },
                            origin = "home-collection",
                            caption = { a -> state.collectionLatest.firstOrNull { it.anime.id == a.id }?.episodeLabel },
                        )
                    }
                }
            }

            if (feed.loading || feed.latest.isNotEmpty()) {
                item(key = "latest") {
                    Section(stringResource(R.string.browse_home_latest)) {
                        val releases = remember(feed.latest) { feed.latest.associateBy { it.anime.id } }
                        val res = LocalContext.current.resources
                        PosterRow(feed.latest.map { it.anime }, feed.loading, { onAnimeClick(it, "home-latest") }, origin = "home-latest", isNew = { true }, caption = { a ->
                            releases[a.id]?.let { r ->
                                listOf(r.episodeLabel.trim(), relativeTime(res, r.updatedAt))
                                    .filter { it.isNotBlank() }
                                    .joinToString(" · ")
                                    .ifBlank { null }
                            }
                        })
                    }
                }
            }

            if (feed.hot.isNotEmpty()) {
                item(key = "hot") {
                    Section(
                        stringResource(R.string.browse_home_hot),
                        subtitle = stringResource(R.string.browse_home_hot_subtitle),
                    ) {
                        WideCardRow(feed.hot) { onAnimeClick(it, "home-hot") }
                    }
                }
            }

            if (feed.loading || feed.today.isNotEmpty()) {
                item(key = "today") {
                    Section(stringResource(R.string.browse_home_today), subtitle = todayLabel, onSeeAll = onSchedule) {
                        val releaseFmt = stringResource(R.string.browse_release_at, "%1\$s")
                        PosterRow(feed.today, feed.loading, { onAnimeClick(it, "home-today") }, origin = "home-today", caption = { a ->
                            a.nextAirTime.takeIf { it.isNotBlank() }?.let { releaseFmt.format(airTime(it)) }
                        })
                    }
                }
            }

            if (feed.forYou.isNotEmpty()) {
                item(key = "forYou") {
                    Section(
                        stringResource(R.string.browse_home_for_you),
                        subtitle = stringResource(R.string.browse_home_for_you_subtitle),
                    ) {
                        WideCardRow(feed.forYou) { onAnimeClick(it, "home-for-you") }
                    }
                }
            }

            if (feed.loading || feed.thisSeason.isNotEmpty()) {
                item(key = "season") {
                    Section(stringResource(R.string.browse_home_airing), subtitle = stringResource(R.string.browse_home_airing_subtitle)) {
                        val seasonRes = LocalContext.current.resources
                        val viewsFmt = stringResource(R.string.browse_views, "%1\$s")
                        PosterRow(
                            feed.thisSeason, feed.loading, { onAnimeClick(it, "home-season") },
                            origin = "home-season", caption = { viewsFmt.format(compactNumber(seasonRes, it.views)) },
                        )
                    }
                }
            }

            item(key = "popular") {
                Section(stringResource(R.string.common_sort_popular), subtitle = stringResource(R.string.browse_home_popular_subtitle), onSeeAll = { onExplore(null) }) {
                    val top = feed.popular.take(10)
                    if (top.isEmpty()) {
                        PosterRow(top, feed.loading, { onAnimeClick(it, "home-popular") })
                    } else {
                        RankedRow(top, { onAnimeClick(it, "home-popular") }, origin = "home-popular")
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

    if (showUpdateSheet && update != null) {
        UpdateSheet(update, install, onInstall = onInstallUpdate, onDismiss = { showUpdateSheet = false })
    }
}

/** Status bar + the floating top bar (56dp) + 8dp of breathing room above the hero card. */
@Composable
private fun heroClearance(): Dp = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 64.dp

/** Tonal update banner: a primaryContainer card, whole card taps through to the release notes. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun UpdateBanner(info: UpdateRepository.UpdateInfo, onClick: () -> Unit, onDismiss: () -> Unit) {
    Surface(
        onClick = onClick,
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.padding(horizontal = 20.dp).padding(top = 16.dp),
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
        modifier = Modifier.padding(horizontal = 20.dp).padding(top = 16.dp),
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
        modifier = Modifier.padding(horizontal = 20.dp).padding(top = 16.dp),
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

/** One feed section: emphasized shared header, 20dp rhythm between sections, 12dp down to the row. */
@Composable
private fun Section(
    title: String,
    subtitle: String? = null,
    onSeeAll: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Column(Modifier.padding(top = 20.dp)) {
        SectionHeader(title, subtitle = subtitle, onSeeAll = onSeeAll)
        Spacer(Modifier.height(12.dp))
        content()
    }
}

/** Floating M3 top bar: transparent over the surface at rest, tonal surfaceContainer once scrolled. */
@Composable
fun HomeTopBar(solid: Boolean, syncing: Boolean, onSearch: () -> Unit, onSettings: () -> Unit) {
    val bg by animateColorAsState(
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
        // Nama aplikasi. Dulu dua potong "lembut"+"stream" (warna aksen + warna teks); sekarang satu kata
        // dengan potongan pertama beraksen supaya gaya dua-warna itu tetap terasa.
        Text("Ka", style = style, color = MaterialTheme.colorScheme.primary)
        Text("hoon", style = style, color = if (onDark) Color.White else MaterialTheme.colorScheme.onSurface)
    }
}


/** The API's images are small: decode one tiny and blur it, so the stretched backdrop never shows its pixels. */
@Composable
private fun AmbientBackdrop(url: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    AsyncImage(
        // Own cache key, so this tiny bitmap never stands in for the sharp poster. Below Android 12 blur is a no-op; the upscale still softens it.
        model = remember(url) { ImageRequest.Builder(context).data(url).size(64).memoryCacheKey("$url#ambient").crossfade(250).build() },
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh).blur(36.dp, BlurredEdgeTreatment.Rectangle),
    )
}

/**
 * Trending card: the 16:9 cover as a banner with the title's 2:3 portrait poster inset at its
 * bottom-left, then type/year and the title beside the poster. Both posters the backend ships
 * (`image_cover` + `image_poster`) are used on one card, so no second row is needed.
 */
@Composable
private fun WideCardRow(items: List<Anime>, onClick: (Anime) -> Unit) {
    val res = LocalContext.current.resources
    LazyRow(
        contentPadding = PaddingValues(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(items, key = { it.id }) { anime ->
            Column(
                Modifier
                    .width(300.dp)
                    .clickable { onClick(anime) }
                    .semantics(mergeDescendants = true) { contentDescription = anime.title },
            ) {
                Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(ListCardShape)) {
                    NetImage(anime.cover.ifBlank { anime.poster }, Modifier.fillMaxSize(), null)
                    Box(
                        Modifier.fillMaxSize().background(
                            Brush.verticalGradient(0.55f to Color.Transparent, 1f to ImageScrim.copy(alpha = 0.55f)),
                        ),
                    )
                    if (anime.isOngoing) {
                        Row(
                            Modifier
                                .align(Alignment.TopStart)
                                .padding(7.dp)
                                .clip(RoundedCornerShape(50))
                                .background(ImageScrim.copy(alpha = 0.78f))
                                .padding(start = 6.dp, end = 7.dp, top = 3.dp, bottom = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            LiveDot()
                            Spacer(Modifier.width(4.dp))
                            Text(
                                stringResource(R.string.common_status_airing),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                            )
                        }
                    }
                }
                // Fixed row height: the 126.dp poster is centred on the banner's bottom edge (half in,
                // half out) via offset, which does not change layout size, so the row stays compact.
                Row(Modifier.fillMaxWidth().height(78.dp)) {
                    NetImage(
                        anime.poster,
                        Modifier
                            .padding(start = 10.dp)
                            .offset(y = (-63).dp)
                            .width(84.dp)
                            .aspectRatio(2f / 3f)
                            .clip(ListCardShape),
                        null,
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.padding(top = 8.dp, end = 4.dp)) {
                        val meta = listOf(typeLabel(res, anime.type), anime.year)
                            .filter { it.isNotBlank() }
                            .joinToString(" · ")
                        if (meta.isNotBlank()) {
                            Text(
                                meta,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            anime.title,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/** Featured carousel: large rounded tonal cards that peek past the edges, auto-advancing every 6s. */
@Composable
fun HeroPager(items: List<Anime>, favoriteIds: Set<String>, onToggleFavorite: (Anime) -> Unit, onOpen: (Anime) -> Unit) {
    val pager = rememberPagerState { items.size }
    LaunchedEffect(pager, items.size) {
        while (items.size > 1) {
            delay(6_000)
            if (!pager.isScrollInProgress) pager.animateScrollToPage((pager.currentPage + 1) % items.size)
        }
    }
    Column(Modifier.padding(top = heroClearance())) {
        HorizontalPager(
            state = pager,
            modifier = Modifier.fillMaxWidth().height(heroCardHeightDp(LocalDensity.current.fontScale).dp),
            contentPadding = PaddingValues(horizontal = 20.dp),
            pageSpacing = 12.dp,
            beyondViewportPageCount = 1,
        ) { page ->
            HeroCard(items[page], page, favoriteIds, onToggleFavorite, onOpen)
        }
        Row(
            Modifier.align(Alignment.CenterHorizontally).padding(top = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            repeat(items.size) { i ->
                val selected = pager.currentPage == i
                val w by animateDpAsState(
                    if (selected) 20.dp else 6.dp,
                    spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMediumLow),
                    label = "dot",
                )
                Box(
                    Modifier
                        .height(6.dp)
                        .width(w)
                        .clip(CircleShape)
                        .background(
                            if (selected) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.outlineVariant,
                        ),
                )
            }
        }
    }
}

/** One hero card: blurred artwork under a tonal scrim, portrait poster + emphasized title + pill metadata + actions. */
@Composable
private fun HeroCard(
    anime: Anime,
    page: Int,
    favoriteIds: Set<String>,
    onToggleFavorite: (Anime) -> Unit,
    onOpen: (Anime) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val container = colors.surfaceContainerLow
    val press = remember { MutableInteractionSource() }
    Surface(
        color = container,
        shape = HeroCardShape,
        modifier = Modifier.fillMaxSize(),
    ) {
        Box(Modifier.fillMaxSize()) {
            AmbientBackdrop(anime.poster, Modifier.fillMaxSize())
            // Tonal scrim: artwork up top, the text block sits on the surface tone below it.
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(
                        0f to colors.scrim.copy(alpha = 0.35f),
                        0.25f to container.copy(alpha = 0.92f),
                        0.6f to container,
                        1f to container,
                    ),
                ),
            )
            Row(
                Modifier.fillMaxSize().padding(16.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                // Same size and shape as the detail header poster, so the shared flight lands cleanly.
                NetImage(
                    anime.poster,
                    Modifier
                        .width(116.dp)
                        .aspectRatio(2f / 3f)
                        .pressScale(press)
                        .sharedKey(sharedPosterKey(anime.id, "home-hero"))
                        .shadow(16.dp, MaterialTheme.shapes.medium)
                        .clip(MaterialTheme.shapes.medium)
                        .clickable(interactionSource = press, indication = null) { onOpen(anime) },
                    anime.title,
                )
                Column(Modifier.weight(1f).padding(start = 16.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Pill(
                            stringResource(R.string.browse_hero_rank, page + 1),
                            container = colors.primary,
                            content = colors.onPrimary,
                        )
                        val kind = listOf(anime.type.takeIf { it.isNotBlank() }?.let { typeLabel(LocalContext.current.resources, it) }.orEmpty(), anime.displayYear).filter { it.isNotBlank() }.joinToString(" · ")
                        if (kind.isNotBlank()) {
                            Pill(kind, Modifier.weight(1f, fill = false))
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        anime.title,
                        style = MaterialTheme.typography.headlineSmall,
                        color = colors.onSurface,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        listOf(stringResource(R.string.browse_views, compactNumber(LocalContext.current.resources, anime.views))).plus(anime.genres.take(2)).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Button(
                            onClick = { onOpen(anime) },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                        ) {
                            Icon(Icons.Rounded.PlayArrow, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.browse_watch), style = MaterialTheme.typography.labelLarge)
                        }
                        Spacer(Modifier.width(8.dp))
                        val favorite = anime.id in favoriteIds
                        FilledTonalIconButton(
                            onClick = { onToggleFavorite(anime) },
                            modifier = Modifier.size(48.dp),
                            colors = if (favorite) {
                                IconButtonDefaults.filledTonalIconButtonColors(
                                    containerColor = colors.primaryContainer,
                                    contentColor = colors.onPrimaryContainer,
                                )
                            } else {
                                IconButtonDefaults.filledTonalIconButtonColors()
                            },
                        ) {
                            Icon(
                                if (favorite) Icons.Rounded.Check else Icons.Rounded.Add,
                                if (favorite) stringResource(R.string.browse_remove_from_library) else stringResource(R.string.browse_add_to_library),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Top-10 row: big outlined rank numbers peeking out from behind each poster. */
@Composable
private fun RankedRow(items: List<Anime>, onClick: (Anime) -> Unit, origin: String) {
    Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        val res = LocalContext.current.resources
        items.forEachIndexed { index, anime ->
            val press = remember { MutableInteractionSource() }
            Row(
                Modifier
                    .fillMaxWidth()
                    .pressScale(press)
                    .clip(ListCardShape)
                    .clickable(interactionSource = press, indication = LocalIndication.current) { onClick(anime) }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "${index + 1}",
                    style = TextStyle(
                        fontFamily = PlusJakarta,
                        fontSize = 26.sp,
                        lineHeight = 26.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = (-0.04).em,
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                    modifier = Modifier.width(30.dp),
                )
                NetImage(
                    anime.poster,
                    Modifier
                        .width(58.dp)
                        .height(84.dp)
                        .sharedKey(sharedPosterKey(anime.id, origin))
                        .clip(ListCardShape),
                    anime.title,
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        anime.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val meta = listOf(
                        typeLabel(res, anime.type).takeIf { it.isNotBlank() },
                        anime.displayYear.takeIf { it.isNotBlank() },
                        if (anime.isOngoing) stringResource(R.string.common_status_airing) else null,
                    ).filterNotNull().joinToString(" · ")
                    if (meta.isNotBlank()) {
                        Text(
                            meta,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                    if (anime.views > 0) {
                        Text(
                            stringResource(R.string.browse_views, compactNumber(res, anime.views)),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                    if (anime.genres.isNotEmpty()) {
                        Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            anime.genres.take(2).forEach { g -> TagChip(g, onClick = { onClick(anime) }, compact = true) }
                        }
                    }
                }
            }
        }
    }
}
