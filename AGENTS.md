# Working in this repository

## Core Rules & Playback Architecture

- Work on the current branch. Do not create branches or worktrees unless asked. Preserve all existing modified and untracked files, and never run destructive Git commands (`git clean`, `git reset`, `git restore`).
- Never rename the project back to Melo; preserve `LYRA` branding, application ID `app.lyra.music`, and namespace `app.lyra.music`.
- LYRA carries no Spotify native runtime and runs on every Android ABI. Spotify is the metadata source (catalogue, library, playlists); every Spotify track plays through its YouTube Music match. Do not reintroduce the Orbit engine, the Spotify HLS path or Widevine.
- The client uses the native Android protocols. Do not substitute Spotify for Developers OAuth, the Web API, App Remote, a playback WebView or a dependency on the installed Spotify app.
- The Android client constants in network messages are those of the analysed package. They are not a developer app registration.
- Preserve **one** persistent Media3 `ExoPlayer` and `MediaSession` owned by `LyraPlaybackService`. Shuffle reorders the queue inside `SpotifyPlayer`; Media3's own shuffle mode stays off.
- YouTube Music tracks use `ytm://track/` addresses and Spotify tracks use `ytm://match/` addresses (resolved by `TrackMatcher`), both read by `YouTubeDataSource` (progressive, byte ranges). `LyraMediaSourceFactory` knows only this path, local files and, as the one addition, add-on streams (`addon://` rows, and YouTube-queued tracks when Direct Source Stream is on; plain files, DASH or HLS, read through `AddonMediaSource`). Add-on streams never get a DRM session: encrypted answers are refused, and a failing add-on stream falls back to the YouTube path at the same position.

## Layering & Domain Boundaries

- Compose screens and overlays should consume the typed facades in `ui/state/` (`LyraStudioFacades`: `PlayerViewModelPlaybackFacade`, `LyraModelDiscoveryFacade`, `LyraModelLibraryFacade`, `LyraModelAccountAndSettingsFacade`, `EqualizerViewModelFacade`, `LyraJamViewModelFacade`) rather than reaching directly into `LyraModel` or data stores.
- Respect Phase 3–4 extractions when modifying domain or player logic: `PlaylistTransferDelegate`, `EditorialFeedDelegate`, `SearchCoordinator` (serialized `Discovery` state updates), `PlayerMetadataAndPrefsDelegate`, `PlayerQueueUndoDelegate`, `PlayerLyricsCoordinator`, `PlayerDownloadCoordinator`, `AudioExportTransfer`, and `AudioPipelineInspector`.
- Non-Jam HTTP clients use `LyraHttpPool` bounded reads (`readBoundedBytes` / `readBoundedString`) and cooperative cancellation; sensitive credentials use `AndroidKeystoreCredentialCipher` (AES-256-GCM) with fail-closed recovery; `DiagnosticLog.scrub()` redacts URLs, query parameters, room codes, IPs/ports, and credentials.

## Protected Subsystems (Frozen / Inactive)

- **Absolute Jam Freeze:** Do not modify, refactor, or extract Jam implementations (`JamViewModel`, `LocalJamRoomEngine`, `LocalJamHttpServer`, `LocalJamBackendClient`, `LocalJamDiscovery`, `LocalJamHostService`, `LocalJamTls`, `LocalJamQrCodec`, `JamSyncEngine`, `JamSessionStore`, `JamRepository`, `JamBackendClient`, `JamPlaybackHooks`, `LyraJamScreen`, `LyraJamFacade`, or Jam tests) unless the user explicitly authorizes Jam work.
- **Cloudflare Preservation:** Preserve `stats-api/` (`lyra-live` Worker, Durable Objects `JamRoom`, `JamLimiter`, `LiveCounter`, migrations `v1`/`v2`, config, and tests). Keep Cloudflare inactive, opt-in, and undeployed unless explicitly authorized.

## Verification, Localization & Release Discipline

- Everything in the repository is written in English. The app ships English (default), Hindi, and Marathi strings.
- A moving position, the `PLAYING` state or a full buffer does not prove there is sound. New audio tests must check the decoded signal after seeks and across track transitions.
- Keep three things apart: contracts checked statically, tests with doubles, and successes against the real services. Playlist writes use Playlist4 over HTTP (`playlist/v2/.../changes`); call them working only after a run against a real account (`SpotifyPlaylistWriteTest`).
- Never invent GitHub repository URLs (`<GITHUB_REPOSITORY_URL_PENDING>`), secret values, or test results. Never commit, push, tag, publish, deploy, or generate/replace signing keys unless explicitly asked.
- Standard verification commands (see [BUILD.md](BUILD.md)):
  - Android: `.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:lintDebug` (or `./gradlew` on Linux/macOS)
  - UI tokens: `powershell -ExecutionPolicy Bypass -File scripts\check-ui-tokens.ps1` (or `bash scripts/check-ui-tokens.sh`)
  - Worker (`stats-api/`): `npm run typecheck && npm test`
