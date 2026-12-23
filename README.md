<div align="center">

<img src="design/lyra_symbol.svg" alt="LYRA logo" width="112" />

# LYRA

### **Listen Your Rhythm Anywhere**

<br />

<img src="docs/assets/main.png" alt="LYRA main showcase — Listen, Discover, Music Player, Search, and Shelf" width="100%" />

<br /><br />

LYRA is a native Android music player that brings Spotify, YouTube Music, and your local audio together in one listening experience.

<p>
  <img src="https://img.shields.io/badge/Android-8.0%2B-9A7336?style=for-the-badge&logo=android&logoColor=F5F0E7&labelColor=14161D" alt="Android 8.0+" />
  <img src="https://img.shields.io/badge/License-GPL--3.0-9A7336?style=for-the-badge&labelColor=14161D" alt="GPL-3.0 License" />
  <a href="https://github.com/kshitij5228/Lyra/releases">
    <img src="https://img.shields.io/badge/Releases-v1.3.2-9A7336?style=for-the-badge&logo=github&logoColor=F5F0E7&labelColor=14161D" alt="GitHub Releases" />
  </a>
</p>

[Features](#features) · [Local-First & Privacy](#local-first--privacy) · [Screenshots](#screenshots) · [Spotify Playlists](#spotify-integration--playlist-creation) · [Download](#download-lyra) · [Support](#support-lyra)

</div>

---

## Features

### Listen
- Personalized home screen tailored to your listening routine.
- Quick access to recently played tracks, pinned music, and Speed Dial picks.
- Mood mixes and curated picks for focused listening or discovery.

### Discover
- Browse music, artists, genres, moods, and new releases in one feed.
- Explore and play podcasts where supported.

### Search
- Search songs, albums, artists, and playlists with category filters.
- Results combine connected Spotify catalogues, YouTube Music, your device audio files, and optional user-configured add-ons.

### Shelf
- Organize your playlists, liked tracks, saved albums, and followed artists.
- Browse downloaded audio and local audio files stored on your phone.

### Music Player
- Full-screen playback experience with artwork-driven colors and Canvas visuals on supported tracks.
- Smooth scrubbing, queue management, shuffle, repeat modes, and sleep timer.
- Support for Google Cast devices on your network.

### Lyrics
- Synchronized song lyrics that follow playback automatically.
- Word-by-word highlighting when the selected lyrics provider supplies word-level timing, with line-by-line sync or plain lyrics otherwise.
- Manual timing offset adjustment and lyric sharing cards.

### Equalizer
- Adjust playback frequency bands using built-in or custom saved presets.
- Hardware audio effects including **Bass Boost**, **Virtualizer**, and **Loudness** (where supported by your device).

### Local Jam — Listen Together
- Create a local listening room or join an existing session with a friend.
- Invite others using a QR code or room code, or discover nearby rooms on the same network.
- Shared listening queue with host playback controls, participant sync/offset controls, and skip voting.
- **Network requirement:** Devices must be connected to the same Wi-Fi network or the host's mobile hotspot. Playback timing depends on local network conditions and device audio hardware, and small timing differences can still occur.

### Customization
- Switch between calibrated light and dark themes (**Graphite**, **Auric**, and **Obsidian Bronze**).
- Choose from multiple home-screen app icons (**LYRA**, **Ice Blue**, **Amethyst**, **Emerald**, and **Monochrome**).
- Customize playback behavior, queue options, lyrics providers, and library layout in English, Hindi, or Marathi.

### Downloads, History & Offline
- Save supported tracks and collections inside LYRA or export audio to a chosen phone folder for offline listening.
- Browse a clean **Listening History** timeline grouped by date with collapsible stacked-album cards, source filters, and search.
- Play local audio files scanned directly from your device, and switch on **Offline mode** to pause network requests.
- *Note:* Offline availability depends on the audio source and account capabilities; not every streaming source supports unrestricted downloads.

---

## Local-First & Privacy

**LYRA runs locally on your device — there is no LYRA cloud server, no cloud database, and none of your personal data is stored in the cloud.**

- **Stored on your device only:** Your app settings, local playlists, listening history, pins, search history, YouTube likes, lyrics offsets, and Equalizer presets stay strictly on your phone.
- **No tracking or analytics:** No Firebase Analytics, no telemetry, and no third-party ad SDKs.
- **Offline folder auto-backup:** Choose a folder on your device (such as `Documents/LYRA`) once, and LYRA keeps an offline `lyra-backup.json` copy that survives uninstalls and reinstalls — with zero passwords, tokens, or cloud uploads.
- **Direct connections only:** When you stream or sign in, LYRA talks directly to Spotify or YouTube Music from your phone (and Local Jam runs over your own Wi-Fi or mobile hotspot).

---

## Screenshots

<div align="center">

### Main Experience
*Listen, Discover, Search and organize your music in Shelf.*

<img src="docs/assets/4%20main%20tabs.png" alt="LYRA main tabs — Listen, Discover, Search, and Shelf" width="90%" />

<br /><br />

### Music Player Experience
*Playback controls, synchronized lyrics and audio customization.*

<img src="docs/assets/music%20player.png" alt="LYRA Music Player — Lyrics, Now Playing, and Equalizer" width="90%" />

<br /><br />

### Listen Together
*Create a Local Jam, invite friends and share the listening experience.*

<img src="docs/assets/jam.png" alt="LYRA Local Jam — Create or Join, Host a Room, and Join the Session" width="90%" />

<br /><br />

### Make LYRA Yours
*Customize themes, app icons and playback preferences.*

<img src="docs/assets/setting.png" alt="LYRA Settings and Appearance — Themes, App Icons, and Controls" width="90%" />

</div>

---

## Spotify Integration & Playlist Creation

When your Spotify account is connected to LYRA, playlists you create through LYRA can also be created in your Spotify account.

- **Supported playlist destinations:** When creating a new playlist, you can save it to your connected **Spotify** account (with optional public visibility and custom cover art), to a connected **YouTube Music** account, or keep it as a **device-only playlist**.
- **What stays synced vs. separate:** Actions you take directly on a Spotify playlist inside LYRA (creating a playlist, renaming it, changing visibility, uploading a cover, or adding/removing tracks) are sent to your connected Spotify account. LYRA does **not** perform automatic continuous two-way synchronization between Spotify, YouTube Music, and device-only playlists.
- **Requirements:** Creating or modifying Spotify playlists requires an active Spotify sign-in in LYRA; creating YouTube Music playlists requires a connected Google account in LYRA.

---

## Download LYRA

> **Latest Release:** **LYRA v1.3.2** is now available on [GitHub Releases](https://github.com/kshitij5228/Lyra/releases/tag/v1.3.2) (`LYRA-v1.3.2.apk`).

### How to Install

1. Open the [LYRA GitHub Releases](https://github.com/kshitij5228/Lyra/releases) page on your Android phone and select the latest stable release.
2. Expand the **Assets** section and download the `.apk` file (for example, `LYRA-v*.apk`).
   - **Important:** Download the `.apk` installer file only. **Source code (`.zip` / `.tar.gz`)** archives contain source files and cannot be installed on Android, and `.aab` bundles are not directly installable APKs.
3. Open the downloaded `.apk` file from your browser downloads or file manager.
4. If Android prompts you, enable **Install unknown apps** for that browser or file manager, then tap **Install**.
5. Once installation finishes, you can turn **Install unknown apps** back off in your phone's settings.

### Google Play Protect — Safe Installation Guidance

Android's **Google Play Protect** may check newly downloaded APKs before installation completes:

- If Android offers a **Scan app** option, choose **Scan app** and wait for the scan to finish rather than turning off Play Protect.
- If verification is temporarily pending, wait for it to complete before retrying.
- Do **not** permanently disable Google Play Protect, and **never bypass** a Play Protect warning if an APK is flagged as harmful.
- Only download LYRA from the verified official [GitHub Releases](https://github.com/kshitij5228/Lyra/releases) page. *(LYRA is distributed independently and has not undergone Play Protect approval.)*

---

## Support LYRA

Enjoying LYRA? Support its independent development. Your support helps keep the project growing.

<a href="https://buymeacoffee.com/kshitij5228">
  <img src="https://cdn.buymeacoffee.com/buttons/v2/default-yellow.png" alt="Buy Me A Coffee" height="48" />
</a>

---

## Credits & License

- **Author:** Kshitij Nakod
- **License:** Distributed under the GNU General Public License v3.0 — see [LICENSE](LICENSE).
- **Typography:** Uses **Plus Jakarta Sans**, **Newsreader**, and **JetBrains Mono** under the SIL Open Font License 1.1 — see [Third-Party Font Licenses](docs/licenses/THIRD_PARTY_FONT_LICENSES.md).
- **Additional Documentation:** [Architecture](ARCHITECTURE.md) · [Build Guide](BUILD.md) · [Release Guide](RELEASE.md) · [License](LICENSE)
