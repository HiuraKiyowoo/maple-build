package com.maple.app

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import okio.Path.Companion.toOkioPath
import com.maple.app.data.AnimeRepository
import com.maple.app.data.DownloadRepository
import com.maple.app.data.LibraryRepository
import com.maple.app.data.CollectionListRepository
import com.maple.app.data.ProfileRepository
import com.maple.app.data.local.MapleDatabase
import com.maple.app.data.local.SettingsStore
import com.maple.app.data.backup.BackupRepository
import com.maple.app.data.backup.BackupWorker
import com.maple.app.data.remote.Lk21Client
import com.maple.app.data.remote.MirrorClient
import com.maple.app.data.remote.OppadramaClient
import com.maple.app.data.remote.NetworkStatus
import com.maple.app.data.remote.apiCacheClient
import com.maple.app.data.AppInstaller
import com.maple.app.data.UpdateRepository
import com.maple.app.data.notify.EpisodeNotifyWorker
import com.maple.app.data.notify.ReleaseNotifyWorker
import com.maple.app.data.notify.AppUpdateWorker
import com.maple.app.playback.PlaybackHolder
import com.maple.app.util.DebugLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import com.maple.app.widget.HomeSurfaces
import okhttp3.Cache
import okhttp3.OkHttpClient

// Code contributor: Andra
/** Manual DI: one instance of each dependency for the whole process. */
class AppContainer(private val app: Application) {
    /** Browser-like UA for the LK21 sites, their CDNs and the player hosts. */
    val httpClient: OkHttpClient = Lk21Client.defaultClient().newBuilder()
        .addInterceptor { chain ->
            chain.proceed(chain.request().newBuilder().header("User-Agent", Lk21Client.USER_AGENT).build())
        }
        .build()

    /** Connectivity plus "showing cached data since"; drives the offline indicators. */
    val networkStatus = NetworkStatus().also { it.start(app) }

    /** API client with the disk cache: a listing stays readable when the site is unreachable. */
    private val apiHttpClient = apiCacheClient(
        httpClient,
        runCatching { Cache(app.cacheDir.resolve("api_cache"), 50L * 1024 * 1024) }.getOrNull(),
        networkStatus,
    )

    private val database = MapleDatabase.create(app)
    val settingsStore = SettingsStore(app)
    val libraryRepository = LibraryRepository(database)
    val collectionListRepository = CollectionListRepository(database)
    val profileRepository = ProfileRepository(database)

    val animeRepository = AnimeRepository(
        Lk21Client(apiHttpClient),
        MirrorClient(apiHttpClient),
        OppadramaClient(apiHttpClient),
        mature = { settingsStore.matureContent.first() },
    )

    /** For writes that must outlive the screen that started them (e.g. saving progress on exit). */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val downloadRepository = DownloadRepository(app, database.downloadDao(), animeRepository, appScope, settingsStore)

    /** Re-renders the "Lanjutkan" shortcut and widget after history changes. */
    fun refreshHomeSurfaces() {
        appScope.launch { HomeSurfaces.refresh(app, libraryRepository) }
    }

    /** In-app update checker against GitHub Releases. */
    val updateRepository = UpdateRepository(settingsStore)

    /** Video requests reuse the UA; the player host needs nothing else. */
    val videoHttpClient: OkHttpClient = httpClient

    /** Downloads a release APK and opens the system installer, so updating needs no browser. */
    val appInstaller by lazy { AppInstaller(app, videoHttpClient) }

    val playbackHolder by lazy { PlaybackHolder(app, videoHttpClient) }
    val miniPlayer by lazy { com.maple.app.playback.MiniPlayer() }

    /** Coil's client: same UA as the API, which the poster CDN expects. */
    val imageHttpClient: OkHttpClient = httpClient

    /** Daily backup file in a folder the user picked; survives an uninstall. */
    val backupRepository by lazy { BackupRepository(app, libraryRepository, settingsStore) }
}

class MapleApp : Application(), SingletonImageLoader.Factory {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        DebugLog.init(this)
        catatCrash()
        container = AppContainer(this)
        EpisodeNotifyWorker.schedule(this)
        ReleaseNotifyWorker.schedule(this)
        AppUpdateWorker.schedule(this)
        container.appScope.launch {
            val backup = container.settingsStore.backup.first()
            if (backup.treeUri != null && backup.auto) BackupWorker.schedule(this@MapleApp)
        }
    }

    /**
     * Penangkap crash: menulis stack trace ke folder Download lewat MediaStore (tanpa izin
     * penyimpanan), supaya berkasnya bisa dilihat dan dikirim tanpa logcat maupun root.
     */
    private fun catatCrash() {
        val lama = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val isi = buildString {
                    appendLine("=== ${java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date())} ===")
                    appendLine("thread: ${thread.name}")
                    appendLine(error.stackTraceToString())
                    appendLine()
                }
                if (android.os.Build.VERSION.SDK_INT >= 29) {
                    val nilai = android.content.ContentValues().apply {
                        put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, "maple-crash.txt")
                        put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                        put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS)
                    }
                    val uri = contentResolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, nilai)
                    if (uri != null) contentResolver.openOutputStream(uri)?.use { it.write(isi.toByteArray()) }
                } else {
                    java.io.File(getExternalFilesDir(null) ?: filesDir, "crash.txt").appendText(isi)
                }
            }
            lama?.uncaughtException(thread, error)
        }
    }

    // Coil 3 ignores HTTP cache headers by default, matching the old respectCacheHeaders(false).
    override fun newImageLoader(context: PlatformContext): ImageLoader = ImageLoader.Builder(context)
        .components { add(OkHttpNetworkFetcherFactory(callFactory = { container.imageHttpClient })) }
        .memoryCache { MemoryCache.Builder().maxSizePercent(context, 0.25).build() }
        .diskCache {
            DiskCache.Builder()
                .directory(cacheDir.resolve("image_cache").toOkioPath())
                .maxSizeBytes(256L * 1024 * 1024)
                .build()
        }
        .crossfade(true)
        .build()
}
