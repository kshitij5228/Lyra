# Third-Party Font Licenses (LYRA)

Verified on **2026-12-04** prior to bundling typography resources under `app/src/main/res/font/`.

| Bundled Resource | Font Family & Version Source | License | Reserved Font Name (RFN) | Copyright Notice | SHA-256 |
|---|---|---|---|---|---|
| `plus_jakarta_sans.ttf` (`176,288` B) | Plus Jakarta Sans Variable (`google/fonts/ofl/plusjakartasans/PlusJakartaSans[wght].ttf`) | **SIL OFL 1.1** ([OFL-PlusJakartaSans.txt](OFL-PlusJakartaSans.txt)) | None declared | `Copyright 2020 The Plus Jakarta Sans Project Authors (https://github.com/tokotype/PlusJakartaSans)` | `89b3fb38aa0d275d7a731d0d817a4f1622b316b4d7fbdedcf02ee9099ff68bc8` |
| `newsreader.ttf` (`451,664` B) | Newsreader Optical Size + Weight Variable (`google/fonts/ofl/newsreader/Newsreader[opsz,wght].ttf`) | **SIL OFL 1.1** ([OFL-Newsreader.txt](OFL-Newsreader.txt)) | None declared | `Copyright 2020 The Newsreader Project Authors (http://github.com/productiontype/Newsreader)` | `8a08d13f8a6c0d51be379a60af84f945f65369a67e509ee3c3bdcc421254d7c1` |
| `jetbrains_mono.ttf` (`187,208` B) | JetBrains Mono Variable (`google/fonts/ofl/jetbrainsmono/JetBrainsMono[wght].ttf`) | **SIL OFL 1.1** ([OFL-JetBrainsMono.txt](OFL-JetBrainsMono.txt)) | None declared | `Copyright 2020 The JetBrains Mono Project Authors (https://github.com/JetBrains/JetBrainsMono)` | `48715a42ec242c21e9f02692891e147d022299a52e48d5e413e1a942193ffeda` |

## GPL-3.0 Compatibility & Bundling Compliance

1. **Software License Boundary:** The LYRA Android application is distributed under **GNU General Public License v3.0** (`LICENSE`). Under FSF guidance for SIL Open Font License 1.1, unmodified OFL-1.1 font files bundled as discrete resource files (`app/src/main/res/font/*.ttf`) alongside software are permitted when their copyright statements and the full SIL OFL 1.1 license text remain preserved with the distribution and the fonts are not sold by themselves or relicensed out of OFL-1.1.
2. **Android Resource Packaging Note:** Android `aapt2` rejects plain `.txt` files inside `res/font/`; therefore verbatim `OFL-*.txt` license texts reside in `docs/licenses/` within the source distribution and are surfaced cleanly for attribution.
3. **Proprietary Font Status:** All legacy proprietary `.otf` font files and obsolete variable fonts have been removed; only the three verified SIL OFL 1.1 fonts above remain bundled under `app/src/main/res/font/`.
