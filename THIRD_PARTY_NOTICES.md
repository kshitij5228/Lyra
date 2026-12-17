# Third-Party Notices & Licenses (LYRA)

LYRA (`app.lyra.music`) is distributed under the **GNU General Public License v3.0** ([LICENSE](LICENSE)), subject to separate license terms for the third-party software components and bundled typefaces documented below.

Bundled SIL OFL 1.1 fonts, MIT-licensed source files, and runtime library dependencies retain their own copyright statements and licenses and are not relicensed under GPL-3.0.

Packaged APK copies of these notices reside in [`app/src/main/assets/licenses/`](app/src/main/assets/licenses/).

---

## 1. Mandatory Legal Notices — Source Components (MIT License)

### 1.1 Resona
- **Where used / adapted:** [`YouTubeClients.kt`](app/src/main/java/app/lyra/music/data/youtube/YouTubeClients.kt), [`YouTubeDecipher.kt`](app/src/main/java/app/lyra/music/data/youtube/YouTubeDecipher.kt), [`YouTubeMusic.kt`](app/src/main/java/app/lyra/music/data/youtube/YouTubeMusic.kt)
- **Copyright:** `Copyright (c) 2026 Code.Saksham`
- **Source:** <https://github.com/code-saksham-hash/Resona>
- **License:** MIT ([`MIT-Resona.txt`](app/src/main/assets/licenses/MIT-Resona.txt))

```text
MIT License

Copyright (c) 2026 Code.Saksham

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

### 1.2 yt-dlp-android
- **Where referenced / adapted:** Client list and signature / n-parameter transform logic in [`YouTubeClients.kt`](app/src/main/java/app/lyra/music/data/youtube/YouTubeClients.kt) and [`YouTubeDecipher.kt`](app/src/main/java/app/lyra/music/data/youtube/YouTubeDecipher.kt)
- **Copyright:** `Copyright (c) 2026 Hamzeh Lahwani`
- **License:** MIT ([`MIT-yt-dlp-android.txt`](app/src/main/assets/licenses/MIT-yt-dlp-android.txt))

```text
MIT License

Copyright (c) 2026 Hamzeh Lahwani

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

---

## 2. Mandatory Legal Notices — Bundled Typefaces (SIL OFL 1.1)

These Font Software files are bundled unmodified inside `app/src/main/res/font/`. Full SIL Open Font License 1.1 texts are distributed both in [`docs/licenses/`](docs/licenses/) and inside the Android package at [`app/src/main/assets/licenses/`](app/src/main/assets/licenses/).

| Bundled Resource | Copyright Notice | Reserved Font Name | Verbatim License |
|---|---|---|---|
| `plus_jakarta_sans.ttf` (`176,288` B) | `Copyright 2020 The Plus Jakarta Sans Project Authors (https://github.com/tokotype/PlusJakartaSans)` | None declared | [`OFL-PlusJakartaSans.txt`](app/src/main/assets/licenses/OFL-PlusJakartaSans.txt) / [`docs/licenses/OFL-PlusJakartaSans.txt`](docs/licenses/OFL-PlusJakartaSans.txt) |
| `newsreader.ttf` (`451,664` B) | `Copyright 2020 The Newsreader Project Authors (http://github.com/productiontype/Newsreader)` | None declared | [`OFL-Newsreader.txt`](app/src/main/assets/licenses/OFL-Newsreader.txt) / [`docs/licenses/OFL-Newsreader.txt`](docs/licenses/OFL-Newsreader.txt) |
| `jetbrains_mono.ttf` (`187,208` B) | `Copyright 2020 The JetBrains Mono Project Authors (https://github.com/JetBrains/JetBrainsMono)` | None declared | [`OFL-JetBrainsMono.txt`](app/src/main/assets/licenses/OFL-JetBrainsMono.txt) / [`docs/licenses/OFL-JetBrainsMono.txt`](docs/licenses/OFL-JetBrainsMono.txt) |

---

## 3. Mandatory Notices — Bundled Runtime Dependencies

Licenses below were verified from [`app/build.gradle.kts`](app/build.gradle.kts), resolved Gradle runtime dependencies, artifact POM metadata, and packaged JAR/APK notices:

### 3.1 LGPL v2.1+
- **`io.github.raphimc:jump3r:1.0.6`** — Java Unofficial MP3 EncodeR (Java port of LAME; <https://codeberg.org/RaphiMC/jump3r>). Licensed under **LGPL v2.1+** (<https://www.gnu.org/licenses/lgpl-2.1.txt>).

### 3.2 MIT License
- **`com.github.racra:smooth-corner-rect-android-compose:v1.0.0`** — `Copyright (c) 2021 Rodrigo Alves`. Licensed under **MIT License**.

### 3.3 BSD Licenses
- **`com.google.protobuf:protobuf-javalite:4.32.1`** — **BSD-3-Clause**.
- **libyuv** (referenced by **`androidx.camera:camera-core:1.5.2`**) — **BSD License** (<https://chromium.googlesource.com/libyuv/libyuv/+/refs/heads/main/README.chromium>).

### 3.4 Mozilla Public License 2.0 (MPL-2.0)
- **The Public Suffix List** (`assets/PublicSuffixDatabase.list`, bundled via OkHttp): subject to **MPL-2.0** (<https://mozilla.org/MPL/2.0/>) per `okhttp3/internal/publicsuffix/NOTICE`.

### 3.5 Apache License, Version 2.0
- **AndroidX & Jetpack:** `androidx.activity:activity-compose:1.11.0`, `androidx.camera:{camera-core,camera-camera2,camera-lifecycle,camera-view}:1.5.2`, `androidx.compose.material3:material3:1.5.0-beta02`, `androidx.compose.material:material-icons-extended:1.7.8`, `androidx.datastore:datastore-preferences:1.1.7`, `androidx.lifecycle:{lifecycle-viewmodel-compose,lifecycle-runtime-compose,lifecycle-process}:2.9.4`, `androidx.mediarouter:mediarouter:1.8.1`, `androidx.navigation:navigation-compose:2.9.8`, `androidx.palette:palette-ktx:1.0.0` (plus transitive `annotation` / `collection` APK `META-INF/*/LICENSE.txt`).
- **AndroidX Media3 (`1.11.1`):** `media3-exoplayer`, `media3-exoplayer-dash`, `media3-exoplayer-hls`, `media3-session`, `media3-datasource`, `media3-datasource-okhttp`, `media3-database`, `media3-transformer`, `media3-effect`.
- **Google / Material / Crypto / Serialization / Media / Utils:** `com.google.android.material:material:1.13.0`, `com.google.crypto.tink:tink-android:1.24.0`, `io.github.erdtman:java-json-canonicalization:1.1`, `com.google.zxing:core:3.5.3`, `com.squareup.okhttp3:okhttp:5.3.2` (and `okio`), `io.coil-kt:coil-compose:2.7.0`, `org.jetbrains.kotlin:kotlin-stdlib:2.3.20`, `org.jetbrains.kotlinx:kotlinx-collections-immutable:0.4.0`, `org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0`, `sh.calvin.reorderable:reorderable:3.1.0`, `com.jakewharton.timber:timber:5.0.1`, `gson`, `error_prone_annotations`.

### 3.6 Proprietary Google SDK Terms
- **`com.google.android.play:app-update:2.1.0` / `app-update-ktx:2.1.0`** — Play Core Software Development Kit Terms of Service (<https://developer.android.com/guide/playcore/license>).
- **`com.google.android.gms:play-services-cast-framework:22.1.0`** — Android Software Development Kit License (<https://developer.android.com/studio/terms.html>).

---

## 4. Upstream Provenance & Compatibility Notes (Non-Promotional)

- **Inherited GPL-3.0 codebase provenance:** See root [`NOTICE`](NOTICE) for the GPL-3.0 Section 5 modification and date notice covering inherited GPL-3.0 source files and December 2026 LYRA modifications.
- **Optional compatibility field:** [`AddonModels.kt`](app/src/main/java/app/lyra/music/data/addons/AddonModels.kt#L34) declares `@SerialName("bitchordAuth")` for JSON schema compatibility when parsing external add-on manifests; no BitChord source files were identified in the LYRA source tree.
