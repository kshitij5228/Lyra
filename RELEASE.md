# Releasing LYRA

LYRA (`app.lyra.music`) separates unsigned compilation, production configuration validation, out-of-band APK signing, direct update metadata signing, and optional Cloudflare Worker deployment.

## 1. Distribution Channels

Set `-PlyraDistribution=source|direct|play` at build time ([app/build.gradle.kts](app/build.gradle.kts)):

- **`source` (default):** Disables in-app update checks and strips `REQUEST_INSTALL_PACKAGES` from the generated manifest. Intended for local development and unchannelled source builds; **rejected** by `:app:validateReleaseConfiguration`.
- **`direct`:** Retains `REQUEST_INSTALL_PACKAGES` and verifies signed GitHub releases (`GitHubUpdateSource`). Requires explicit `-PlyraUpdateRepository=<owner>/<repo>` and `-PlyraUpdateMetadataKeys=<keyId>=<base64Raw32ByteEd25519Key>,...`. Defaults to empty trusted keys (`""`), failing closed until keys are deliberately supplied.
- **`play`:** Strips `REQUEST_INSTALL_PACKAGES`, forbids `-PlyraUpdateRepository`, and uses Google Play Core (`PlayUpdater`, flexible updates normally, immediate updates at priority `>= 4`).

## 2. Production Configuration Gate (`:app:validateReleaseConfiguration`)

Every release build task (`preReleaseBuild`, `assembleRelease`, `bundleRelease`, `packageRelease`) automatically depends on `:app:validateReleaseConfiguration`, which fails early unless:

1. `applicationId` and `namespace` both equal `app.lyra.music` (`lyraTestApplicationId` must not be set).
2. `-PlyraEnv=prod` and `-PlyraDistribution=direct|play` are **explicitly** supplied (never inherited from `dev` / `source` defaults).
3. `version.properties` defines valid positive `versionCode` and numeric `versionName` ([version.properties](version.properties)).
4. `android:usesCleartextTraffic="false"` remains present in `app/src/main/AndroidManifest.xml`, and `lyraNoInternet` is **not** set.
5. `lyraApiBaseUrl`, `lyraJamWsUrl`, and `lyraStatsEndpoint` are each empty or non-local `https://` / `wss://` URLs with no embedded credentials.
6. For `direct`: `REQUEST_INSTALL_PACKAGES` is present, `lyraUpdateRepository` matches `owner/repo`, and every entry in `lyraUpdateMetadataKeys` decodes to a 32-byte Ed25519 public key. For `play`: `REQUEST_INSTALL_PACKAGES` is absent and `lyraUpdateRepository` is empty.
7. Unless `-PlyraAllowUnsignedRelease=true` is set (and no `.signing/lyra-release.properties` exists), `.signing/lyra-release.properties` and its JKS keystore exist on disk with `keyAlias=lyra` and non-blank passwords.

## 3. Android APK Signing & Keystore Status

- **Expected local signing layout (gitignored):** `.signing/lyra-release.properties` referencing `.signing/lyra-release.jks` with `keyAlias=lyra`. [scripts/create-signing-key.ps1](scripts/create-signing-key.ps1) generates a 4096-bit RSA JKS (`CN=LYRA, OU=Android, O=LYRA`, alias `lyra`) if initializing a brand-new release identity for the first time.
- **Current Signing Keystore Status:** **No original signing keystore or `.signing/` directory is present in this checkout.** Signing identity continuity with any previously distributed APK has **not** been verified here. Do **not** silently generate a replacement key for an existing distribution channel — clients already installed require the matching signing certificate (or an update mediated via Google Play / existing signing lineage).
- **Local Release Packaging Helper:** [scripts/package-release.ps1](scripts/package-release.ps1) checks `app/build/outputs/apk/release/output-metadata.json` for `app.lyra.music` and target version, runs `apksigner verify --verbose --print-certs`, and writes `dist/LYRA-v<Version>.apk`, `.sha256`, and `LYRA-SIGNING-CERTIFICATE.txt`.

## 4. GitHub Actions Release Workflow

[.github/workflows/release-build.yml](.github/workflows/release-build.yml) triggers on protected version tags (`refs/tags/v[0-9]+(\.[0-9]+)*`) and `workflow_dispatch` (with `distribution` input `direct` or `play`, defaulting to `direct`, gated to `refs/tags/v*`):

1. **`build-unsigned` job (zero signing secrets):**
   - Checks out tag with `persist-credentials: false`, sets up JDK 21 + Android SDK `android-37.0` / `build-tools;36.0.0`.
   - Runs `./gradlew --no-daemon :app:testDebugUnitTest :app:lintDebug`.
   - Validates inputs and passes `-PlyraEnv=prod`, `-PlyraDistribution=...`, `-PlyraAllowUnsignedRelease=true` (plus `direct` update properties or optional backend URLs when configured) to `./gradlew --no-daemon ... :app:validateReleaseConfiguration` followed by `:app:assembleRelease`.
   - Verifies package `app.lyra.music` (`aapt dump badging`), `zipalign -c 4`, absence of `.signing/` or keystore/properties leaks inside the APK, and `scripts/check-ui-tokens.sh`. Uploads `lyra-unsigned-<run_id>`.
2. **`sign-verified-artifact` job (waits for GitHub Environment `release` approval):**
   - Downloads `lyra-unsigned-<run_id>` (does not check out source or run Gradle).
   - Decodes keystore into `$RUNNER_TEMP` (`chmod 600` with `EXIT` cleanup trap), enforces `LYRA_RELEASE_KEY_ALIAS == "lyra"`, runs `zipalign -f 4` + `zipalign -c 4` + `apksigner sign` + `apksigner verify --verbose` + `aapt` check, and uploads `lyra-signed-<run_id>` (`signed/LYRA-<tag>.apk`). Does not publish GitHub Releases or deploy Cloudflare.

### Required GitHub Settings (Exact Names — Zero Secret Values in Repo)

- **Repository Variables (`vars.*`, Settings → Secrets and variables → Actions → Variables):**
  - `LYRA_DISTRIBUTION` (`direct` or `play`; defaults to `direct` if unset)
  - `LYRA_UPDATE_REPOSITORY` (`owner/repo`; defaults to `${GITHUB_REPOSITORY}` for `direct`)
  - `LYRA_UPDATE_METADATA_KEYS` (**required single-line** `keyId=<base64PubKey>,...` when `distribution=direct`)
  - `LYRA_API_BASE_URL` (optional `https://...` Worker URL)
  - `LYRA_JAM_WS_URL` (optional `wss://...` override)
  - `LYRA_STATS_ENDPOINT` (optional `https://.../api/presence`)
- **Environment Secrets (`secrets.*`, Settings → Environments → `release`):**
  - `LYRA_RELEASE_KEYSTORE_BASE64`
  - `LYRA_RELEASE_STORE_PASSWORD`
  - `LYRA_RELEASE_KEY_ALIAS` (enforced equal to `lyra`)
  - `LYRA_RELEASE_KEY_PASSWORD`
- **Recommended Repository Controls:** Restrict `v*` tag creation/deletion via tag rulesets, protect the release branch with PR review + CI checks from [build.yml](.github/workflows/build.yml), keep `release` environment restricted to protected `v*` tags with independent reviewer approval, and never store signing secrets at repository or organization scope.

## 5. Direct Update Manifest & Ed25519 Key Management

Direct self-updates ship one `LYRA-v<versionName>.update.json` asset (`<= 64 KiB`) alongside `LYRA-v<versionName>.apk`. Verification (`SignedUpdateManifestVerifier` using Tink Ed25519 + `java-json-canonicalization` RFC 8785) removes `"signature"` from the JSON object, canonicalizes the remaining payload per RFC 8785, and verifies the detached Base64 Ed25519 signature fail-closed against compiled `UPDATE_METADATA_KEYS`. GitHub release body text and unauthenticated checksums are ignored.

Schema fields:
`formatVersion` (`1`), `product` (`"LYRA"`), `packageId` (`"app.lyra.music"`), `channel` (`"direct"`), `versionCode`, `versionName`, `apkAssetName`, `apkDownloadUrl`, `apkSha256` (64 lowercase hex chars), `apkSize`, `minimumVersionCode` (anti-rollback floor for update candidates; installed-version `ReleaseNotes` lookups remain separately accessible), `mandatory`, `releaseNotes`, `keyId`, `issuedAt`, `expiresAt`, `signature`.

Key rules:
- Generate and keep the Ed25519 private key strictly offline (never pass private keys through Gradle, CI, or `local.properties`).
- **Rotation:** First ship an APK signed with the existing Android certificate that compiles both old and new `keyId` public keys; switch manifest signing to the new key only after that app build ships, then drop the old key in a later update.
- **Revocation:** Ship an app update removing the compromised `keyId`; manifests themselves cannot add or revoke trusted keys.

## 6. Optional Cloudflare Jam Worker Deployment (`stats-api/`)

Cloudflare infrastructure (`stats-api/`, Worker `lyra-live`) is **preserved inactive and undeployed** by default. Only deploy with explicit owner authorization:

1. **Bindings & Migrations ([stats-api/wrangler.toml](stats-api/wrangler.toml)):** Uses Workers Free-compatible SQLite Durable Objects (`JAM_ROOMS` → `JamRoom`, `JAM_LIMITER` → `JamLimiter`, `LIVE` → `LiveCounter`) under migrations `v1` (`LiveCounter`) and `v2` (`JamRoom`, `JamLimiter`), with `ENABLE_LEGACY_PRESENCE = "false"`.
2. **Required Worker Secret (Cloudflare encrypted, never in Git):**
   - `JAM_TOKEN_SECRET`: minimum 32 random characters (`openssl` / Node `crypto.randomBytes(32).toString('hex')` piped into `npx wrangler secret put JAM_TOKEN_SECRET`). Keep `ALLOW_EPHEMERAL_DEV_SECRET` unset in production so Worker startup fails closed if absent.
   - `HASH_SECRET`: minimum 32 random characters required only if `ENABLE_LEGACY_PRESENCE` is explicitly enabled.
3. **Deploy & Verify:** `cd stats-api`, verify `npm ci && npm run typecheck && npm test`, run `npx wrangler deploy`, check `GET https://<worker>.workers.dev/healthz`, and pass `-PlyraApiBaseUrl=https://<worker>.workers.dev` to production release builds (`BrandConfig` derives `wss://<host>/api/jam`).
