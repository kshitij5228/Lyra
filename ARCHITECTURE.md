# LYRA Architecture

Package / Application ID: `app.lyra.music` · Platform: Android (minSdk `26`, targetSdk `36`, compileSdk `37`) · Stack: Kotlin `2.3.20`, Jetpack Compose Material 3, AndroidX Media3 `1.11.1`, OkHttp `5.3.2`.

## 1. Application Entry & Navigation Shell

- **`LyraApplication`** ([LyraApplication.kt](app/src/main/java/app/lyra/music/LyraApplication.kt)): Initializes `DiagnosticLog` crash capture and `Timber` warning/error tree, `NetworkMonitor`, `YouTubeMusic`, `TrackMatcher`, `YouTubeAccount`, `JamPlaybackHooks`, `JamViewModel` session restoration, preloads `SettingsStore` / `AddonStore` / `AudioCache` / `DownloadCenter`, and configures Coil's image disk cache (`noBackupFilesDir/image-cache`) sharing `YouTubeMusic.http`.
- **`MainActivity` & `LyraAppShell`** ([MainActivity.kt](app/src/main/java/app/lyra/music/MainActivity.kt), [LyraAppShell.kt](app/src/main/java/app/lyra/music/ui/shell/LyraAppShell.kt)): Hosts Compose UI, theme system (`ui/theme/`), navigation bar (`LyraTab`: `LISTEN`, `DISCOVER`, `SEARCH`, `JAM`, `SHELF`), `LyraMiniPlayerDock`, and `LyraPlayerOverlayHost`.
- **`LyraNavigationGraph`** ([LyraNavigationGraph.kt](app/src/main/java/app/lyra/music/ui/navigation/LyraNavigationGraph.kt), [Screen.kt](app/src/main/java/app/lyra/music/ui/navigation/Screen.kt)): Routes between top-level tabs, entity detail screens (`PlaylistDetailScreen`, `AlbumDetailScreen`, `ArtistDetailScreen`, `PodcastDetailScreen`), utility screens (`HistoryScreen`, `AudioCacheScreen`, `ConvertScreen`, `AccountScreen`, `GoogleSignInScreen`, `LyraEqualizerScreen`), and modularized settings screens under `ui/screens/settings/` (`SettingsScreen`, `SettingsAppearanceAndLayout`, `SettingsAudioAndPlayback`, `SettingsLibraryAndStorage`, `SettingsPrivacyAndBackup`, `SettingsAccountScreen`, `AddonsSettings`).

## 2. Presentation Facades & UI Isolation

Screens and overlays consume typed, scoped state facades bundled by **`rememberLyraStudioFacades`** ([LyraStudioRegistry.kt](app/src/main/java/app/lyra/music/ui/state/LyraStudioRegistry.kt)) rather than accessing raw `LyraModel` or data stores directly:

| Facade | Backing Owner | Scope |
|---|---|---|
| `PlayerViewModelPlaybackFacade` | `PlayerViewModel` | Queue, playback controls, lyrics, pipeline diagnostics, downloads, canvas, sleep timer |
| `LyraModelDiscoveryFacade` | `LyraModel` | Home shelves/moods, YouTube Home/Explore, podcasts directory, multi-source search |
| `LyraModelLibraryFacade` | `LyraModel` | Spotify/YouTube/local library, playlists, favorites, history, pins |
| `LyraModelAccountAndSettingsFacade` | `LyraModel` | Account auth/status, settings, add-ons, messages, backup/diagnostics warmup |
| `EqualizerViewModelFacade` | `EqualizerViewModel` | Equalizer bands, presets, preamp, session attachment |
| `LyraJamViewModelFacade` | `LyraApplication.jamSession` (`JamViewModel`) | Shared lifecycle-aware Jam room UI state & actions |

High-frequency state (`playbackPositionMs`) is collected only inside leaf composables (`LyraMiniDockProgressFilament`, `LyraScrubber`, `LyraSignalStrip`, `LyraLyricsPane`) with lifecycle-aware `collectAsStateWithLifecycle()`. Player bottom sheets are organized across `LyraPlayerSheets.kt`, `LyraCastAndPipelineSheets.kt`, and `LyraLyricsSheets.kt`.

## 3. Domain & ViewModel Delegation

Large stateful ViewModels delegate cohesive non-Jam responsibilities into focused internal collaborators while keeping public signatures source-compatible:

- **`LyraModel`** ([LyraModel.kt](app/src/main/java/app/lyra/music/LyraModel.kt)): Owns `SpotifyPlayer`, `LocalLibrary`, `LocalPlaylistStore`, `ListeningHistoryStore`, `TasteFeedbackStore`, and `PinnedStore`, and delegates:
  - **`PlaylistTransferDelegate`** ([PlaylistTransferDelegate.kt](app/src/main/java/app/lyra/music/PlaylistTransferDelegate.kt)): Cross-service playlist conversion (`Spotify`/`YouTube Music`), CSV export/import, shared Spotify link resolution, and cover/thumbnail enrichment.
  - **`EditorialFeedDelegate`** ([EditorialFeedDelegate.kt](app/src/main/java/app/lyra/music/EditorialFeedDelegate.kt)): Home recommendations, Mixes Dial persistence, YouTube Home/Explore pagination, and podcast feeds.
  - **`SearchCoordinator`** ([SearchCoordinator.kt](app/src/main/java/app/lyra/music/SearchCoordinator.kt)): Multi-source search (`All`, `Spotify`, `YouTubeMusic`, `Local`, `Addons`), pagination, generation guards, and serialized `Discovery` state updates preserving `spotifyEnabled` and `addonsEnabled`.
- **`PlayerViewModel`** ([PlayerViewModel.kt](app/src/main/java/app/lyra/music/ui/viewmodel/PlayerViewModel.kt)): Exposes `StablePlayerState` and delegates:
  - **`PlayerMetadataAndPrefsDelegate`**: Track quality LRU tracking, debounced quality persistence, playlist sorting, track relations, and `ColorSchemeProcessor` artwork palettes.
  - **`PlayerQueueUndoDelegate`**: Search history persistence and queue/mini-player dismissal undo timers.
  - **`PlayerLyricsCoordinator`**: Track-change cancellation, progressive early/full provider lookup, manual search, imported lyrics, and persisted offsets.
  - **`PlayerDownloadCoordinator`**: Enqueue/cancel/remove downloads, SAF export forwarding, audio cache queries/limits, and catalog sizing.

## 4. Playback & Media Pipeline

- **Single Persistent Playback Engine:** **`LyraPlaybackService`** ([LyraPlaybackService.kt](app/src/main/java/app/lyra/music/playback/LyraPlaybackService.kt)) extends `MediaSessionService` and owns the **only** persistent Media3 `ExoPlayer` and `MediaSession` in the app. `SpotifyPlayer` connects over `MediaController` and manages internal queue windowing and Fisher-Yates shuffle with Media3 shuffle disabled.
- **Media Resolution (`LyraMediaSourceFactory`):** Resolves:
  1. `ytm://track/` (YouTube Music) and `ytm://match/` (Spotify tracks matched via `TrackMatcher`) using `YouTubeDataSource` with progressive byte-range requests and `AudioCache` / `ResilientLoadPolicy`.
  2. Local device audio URIs via `DefaultDataSource`.
  3. Unencrypted `addon://` and direct-source streams via `AddonMediaSource` (progressive, DASH, or HLS); encrypted/DRM manifests are refused and failing add-on streams fall back to the YouTube path at the same position.
- **Audio Effects, Cast & Offline Export:**
  - `EqualizerManager` and `EqualizerRuntime` manage audio effect ownership tied to active playback/service lifecycle; recoverable attach failures do not permanently disable future attachment, and `LyraPlaybackService.onDestroy()` releases service-owned effects.
  - `CastController` stops discovery and removes registered listeners during teardown to avoid duplicate sessions.
  - `DownloadCenter`, `AudioExportTransfer`, and `Mp3AudioTranscoder` handle background track downloads and MP3 SAF folder exports, alongside `AudioPipelineInspector` output route diagnostics.

## 5. Networking, Credential Protection & Storage

- **HTTP Lifecycle (`NetworkHttp.kt`):** Non-Jam HTTP clients share **`LyraHttpPool.baseClient`** (`OkHttpClient`) hooked to `NetworkMonitor.onConnectionsInvalidated`, use bounded body reads (`readBoundedBytes` / `readBoundedString`) rejecting oversized payloads (`ResponseTooLargeException`), and tie coroutine cancellation to OkHttp call cancellation.
- **Cryptography (`KeystoreCredentialCipher.kt`):** **`AndroidKeystoreCredentialCipher`** encrypts credentials and configs using Android Keystore AES-256-GCM with unique random IVs and fail-closed recovery (invalidated keys or corrupted ciphertext return null / purge unrecoverable state cleanly without plaintext fallback) across `SessionVault`, `YouTubeAccount`, and `AddonStore` (with idempotent migration from legacy plaintext add-on prefs).
- **Storage Integrity:** `LyricsDataStore` and `EqualizerRuntime` configure `ReplaceFileCorruptionHandler { emptyPreferences() }` on Preferences DataStore; `ListeningHistoryStore` recovers partial/corrupted trailing JSON lines and falls back cleanly with `.bak` backups; `AtomicFileStore` handles atomic writes.
- **Self-Update Verification (`update/`):** Direct updates use `GitHubRelease`, `SignedUpdateManifestVerifier` (detached Ed25519 signature over RFC 8785 canonical JSON, `64 KiB` max), `TrustedUpdateRedirectPolicy` (HTTPS GitHub hosts, max 5 hops), rollback floor enforcement (`minimumVersionCode` kept separate from installed-version `ReleaseNotes` access), SHA-256 + package + signer verification. Play builds delegate to `PlayUpdater`.

## 6. Jam & Cloudflare Boundary (Implemented vs. Dormant)

```text
Android Client (app.lyra.music)
 ├── Local Jam [ACTIVE / DEFAULT]
 │    ├── LocalJamDiscovery / LocalJamQrCodec (CameraX + ZXing QR)
 │    ├── LocalJamHostService + LocalJamHttpServer + LocalJamRoomEngine
 │    ├── LocalJamBackendClient + LocalJamTls (pinned LAN HTTPS/WSS)
 │    └── JamSyncEngine + JamSessionStore + JamRepository + JamViewModel + JamPlaybackHooks
 └── Cloud Jam Client [OPT-IN / DORMANT BY DEFAULT]
      └── BrandConfig (LYRA_API_BASE_URL="", LYRA_JAM_WS_URL="" unless explicitly built)
           └── Optional Cloudflare Worker (`stats-api/`, undeployed)
                ├── JamRoom Durable Object (SQLite, WebSocket Hibernation v2)
                ├── JamLimiter Durable Object (CF-Connecting-IP rate limiting)
                └── LiveCounter Durable Object (legacy presence, ENABLE_LEGACY_PRESENCE="false")
```

- **Currently Active & Implemented:** Peer-to-peer Local Network Jam runs strictly on LAN/hotspot with zero external servers. *(Note: Local Jam code is currently frozen while architecture phases complete; real-device sync refinements remain deferred until Jam is explicitly reopened.)*
- **Preserved Future Plan (Inactive / Undeployed):** The Cloudflare Worker in `stats-api/` (`lyra-live`) and its Android `JamBackendClient` / `BrandConfig` hooks are fully implemented and unit-tested (`28/28`), but **dormant and undeployed** (`apiBaseUrl = ""` in release/prod builds unless `-PlyraApiBaseUrl` is explicitly supplied).
