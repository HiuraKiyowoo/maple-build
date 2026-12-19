# Maple Agent Guide

Maple (`com.maple.app`) is an ad-free Android streaming app for movies and series, built with Kotlin,
Jetpack Compose (Material 3), Room and Media3 ExoPlayer.

- **Min SDK**: 24 (Android 7.0+)
- **Compile / Target SDK**: 37
- **Java**: 17
- **Locales**: Indonesian (`id`), Malay (`ms`), English (`en`), Chinese Simplified (`zh`)

---

## 1. Architecture & Core Seams

### Manual DI (`AppContainer`)
No Dagger/Hilt. Every dependency is a singleton inside `AppContainer`
(`app/src/main/java/com/maple/app/MapleApp.kt`).
- In Compose: `LocalAppContainer.current` or `(LocalContext.current.applicationContext as MapleApp).container`.
- Process-wide scope: `container.appScope` (`SupervisorJob() + Dispatchers.IO`) for work that outlives screens.

### Data Layer
- **Local persistence (`MapleDatabase`)**: Room, version 1, `maple.db`. DAOs for favourites, watch history,
  search history, downloads, daily watch stats, content preferences, source stats, profile, quests,
  collection lists, saved filters and playback bookmarks.
- **Preferences (`SettingsStore`)**: DataStore for theme, video/download quality, network rules,
  mature-content switch and backup rules.
- **Network (`Lk21Client`)**: OkHttp + regex/JSON parsing of the LK21 sites:
  - movies: `https://tv13.lk21official.cc`
  - series: `https://tv1.nontondrama.vip`
  - search JSON: `https://gudangvape.com/search.php?s=<q>&page=<n>` (needs a Referer)
  - stream chain: detail page iframe → `videonode.de/api.php` → `playcdn.de/verify/<slug>` → m3u8
  IDs are type-prefixed: `movie:<slug>`, `series:<slug>`, `ep:<slug>`.
- **Repository (`AnimeRepository`)**: wraps `Lk21Client` for the UI (explore, search, home shelves,
  schedule, detail, episodes, stream) and keeps a small in-memory cache.
- **Cache-first HTTP**: `apiCacheClient` adds a 50 MB disk cache, `NetworkStatus` and a force-cache
  interceptor so listings stay readable offline.

### Media
- `PlaybackHolder` + `PlaybackService` run Media3 with an OkHttp data source (LK21 User-Agent).
- `MiniPlayer` keeps audio alive across screens; `ExternalPlayer` hands a stream to another app.

### Backups
- `BackupCodec` (JSON), `BackupMerge` (conflict rules), `BackupRepository` (SAF folder, daily worker)
  and `QrFrames` (animated QR transfer, prefix `MPL1:`).

---

## 2. Screens

- **Home** (`ui/home`): hero picks, continue watching, latest releases, popular row, genre shortcuts.
- **Explore** (`ui/explore`): search, type/genre/status filters, sort, paged poster grid.
- **Detail** (`ui/detail`): header, stats, genres, synopsis, info, trailer, episodes with range
  picker/search, similar titles, related seasons, personal rating, downloads.
- **Player** (`ui/player`): Media3 surface, qualities/servers, speed, gestures, OP mark skip,
  sleep timer, bookmarks, next/previous episode, PiP.
- **Schedule** (`ui/schedule`): ongoing-series listing per day tab.
- **Library** (`ui/library`): history, favourites, custom lists, downloads, multi-select.
- **Settings** (`ui/settings`): theme, player, downloads, notifications, backup, data deletion, legal.
- **Stats / Profile** (`ui/stats`, `ui/profile`): watch summary, level, quests, borders.

Navigation lives in `ui/navigation/MapleNavHost.kt`; routes and extras in `Routes` / `LaunchTarget`.

---

## 3. Build & Verify

```sh
/opt/gradle-9.8.2/bin/gradle :app:compileDebugKotlin --offline
/opt/gradle-9.8.2/bin/gradle :app:assembleDebug --offline
/opt/gradle-9.8.2/bin/gradle :app:testDebugUnitTest --offline
```

CI lives in `.github/workflows/` (`build.yml`, `rakit-apk.yml`, `release.yml`). Release signing uses
the `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD` and `KEY_ALIAS` secrets.

---

## 4. Conventions

- Keep the existing Material 3 look and the four-locale string parity (`values`, `values-en`,
  `values-ms`, `values-zh-rCN`); `StringsCompletenessTest` enforces it.
- UI text comes from `strings.xml` (or `UiText` when resolved later against the app locale).
- New network calls go through `Lk21Client` (and the shared OkHttp client), never a bare URL.
- Keep GPL-3.0 headers/NOTICE attribution intact.
