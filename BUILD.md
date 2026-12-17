# Building & Testing LYRA

## 1. Prerequisites

- **JDK:** JDK `21` (CI uses Temurin 21).
- **Android SDK:** Compile SDK Platform `37` (`platforms;android-37.0`), Build Tools `36.0.0`, Target SDK `36`, Min SDK `26`.
- **Gradle & Tooling (Wrapper-managed):** Gradle `9.5.0`, Android Gradle Plugin `9.2.1`, Kotlin `2.3.20`. Heap limits live in [gradle.properties](gradle.properties).
- **Node.js (optional, for `stats-api/` Worker):** Node.js `20+` (CI uses Node `22`) with `npm`.
- **SDK Location:** Set `ANDROID_HOME` (or `ANDROID_SDK_ROOT`), or set `sdk.dir=...` in gitignored `local.properties` at repo root.

## 2. Android Debug Build, Tests & Lint

Use the repository Gradle wrapper (`./gradlew` on macOS/Linux, `.\gradlew.bat` on Windows):

```powershell
# Windows PowerShell
.\gradlew.bat :app:assembleDebug
.\gradlew.bat :app:testDebugUnitTest
.\gradlew.bat :app:lintDebug
```

```sh
# macOS / Linux
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest
./gradlew :app:lintDebug
```

- **Debug APK output:** `app/build/outputs/apk/debug/app-debug.apk`.
- **App version source:** [version.properties](version.properties) (`versionName` numeric dotted `X.Y.Z`, positive integer `versionCode`).
- **Lint baseline:** `app/lint-baseline.xml` is enabled with `abortOnError = true` and `ignoreTestSources = true`. In CI, `:app:lintDebug` runs in its own Gradle invocation after build/test so heap usage stays isolated.

## 3. Shared UI Token Verification

Run the UI token guard whenever editing UI styles or components (runs on both Linux and Windows in `.github/workflows/build.yml`):

```powershell
powershell -ExecutionPolicy Bypass -File scripts\check-ui-tokens.ps1
```

```sh
bash scripts/check-ui-tokens.sh
```

Exceptions require explicit, documented review against `scripts/check-ui-tokens.allowlist`.

## 4. Gradle Build Properties

Configured in [app/build.gradle.kts](app/build.gradle.kts):

| Property | Values | Default | Notes |
|---|---|---|---|
| `-PlyraDistribution` | `source`, `direct`, `play` | `source` | `direct` retains `REQUEST_INSTALL_PACKAGES`; `source`/`play` strip it from the generated manifest |
| `-PlyraEnv` | `dev`, `prod` | `dev` | `prod` disables dev cleartext fallbacks and defaults API/WS URLs to `""` |
| `-PlyraUpdateRepository` | `owner/repo` | `""` | Valid only with `-PlyraDistribution=direct` |
| `-PlyraUpdateMetadataKeys` | `keyId=base64PubKey[,...]` | `""` | Comma-separated raw 32-byte Ed25519 public keys for `direct` builds |
| `-PlyraApiBaseUrl` | `https://...` (or LAN/loopback `http://` in `dev`) | `http://10.0.2.2:8787` (`dev` debug) / `""` (`prod` or release tasks) | Can also be set in `local.properties` (`lyraApiBaseUrl`) for non-release `dev` builds |
| `-PlyraJamWsUrl` | `wss://...` (or LAN/loopback `ws://` in `dev`) | `""` | When omitted with `-PlyraApiBaseUrl`, `BrandConfig` derives `wss://<host>/api/jam` |
| `-PlyraStatsEndpoint` | `""` or `https://<host>/api/presence` | `""` | Disabled by default |
| `-PlyraNoInternet` | present / absent | absent | Debug-only: sets `BuildConfig.FORCE_OFFLINE = true` and merges `src/noInternet/AndroidManifest.xml` |
| `-PlyraAbiSplits` | present / absent | absent | Emits per-ABI APKs (`arm64-v8a`, `armeabi-v7a`) plus universal APK |
| `-PlyraTestApplicationId` | package string | `app.lyra.music` | Side-by-side device testing only; rejected by `:app:validateReleaseConfiguration` |
| `-PlyraAllowUnsignedRelease` | `true` / `false` | `false` | Allows CI `build-unsigned` job to skip `.signing/lyra-release.properties` check before job 2 signs |

## 5. Worker API (`stats-api/`) Development & Tests

The Cloudflare Worker (`lyra-live`) is **inactive and undeployed by default**. To run its TypeScript check and Vitest/Node test suites locally:

```sh
cd stats-api
npm ci
npm run typecheck
npm test
```

To test a local Worker against an emulator or USB device without deploying:

```sh
cd stats-api
npx wrangler dev --var ALLOW_EPHEMERAL_DEV_SECRET:true --port 8787
```

- Emulator (`dev` default): `http://10.0.2.2:8787` reaches the host port automatically.
- Physical USB device: run `adb reverse tcp:8787 tcp:8787` and build with `-PlyraApiBaseUrl=http://127.0.0.1:8787`.

## 6. Troubleshooting

- **`SDK location not found`:** Set `ANDROID_HOME` or create `local.properties` containing `sdk.dir=C\:\\Path\\To\\Android\\Sdk`.
- **Missing Platform 37 or Build Tools `36.0.0`:** Install via Android Studio SDK Manager or `sdkmanager "platforms;android-37.0" "build-tools;36.0.0"`.
- **Windows PowerShell 5.1 errors on `&&`:** Windows PowerShell 5.1 does not support `&&`; chain commands with `;` and check `$LASTEXITCODE`. Run `check-ui-tokens.ps1` with `-ExecutionPolicy Bypass`.
- **`GitHub APK update feeds are only valid with lyraDistribution=direct`:** Remove `-PlyraUpdateRepository` unless also passing `-PlyraDistribution=direct`.
- **Cleartext HTTP/WS Gradle error on release tasks or `lyraEnv=prod`:** Release builds and `prod` forbid `http://` and `ws://`. Pass empty strings or valid non-local `https://` / `wss://` URLs.
- **Release validation failure (`validateReleaseConfiguration`):** Production release tasks require explicit `-PlyraEnv=prod`, `-PlyraDistribution=direct|play`, `app.lyra.music` identity, signing inputs (unless `-PlyraAllowUnsignedRelease=true`), and for `direct`, both `-PlyraUpdateRepository` and valid 32-byte `-PlyraUpdateMetadataKeys`. See [RELEASE.md](RELEASE.md).
