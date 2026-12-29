<p align="center">
  <img src="docs/images/gram_light.png" width="96" height="96" alt="Semplice gramophone app icon">
</p>
<p align="center"><img src="docs/images/semplice.svg" alt="Semplice · Local music for Android" width="100%"></p>

<p align="center"><strong>Pick a folder and put on a record. Listen offline, follow the lyrics and build your own collection.</strong></p>
<p align="center">Android 10+　·　v1.0.3-beta local trial　·　GPL-3.0-only</p>
<p align="center">
  <a href="https://github.com/hair-0/Semplice/releases/tag/v1.0.3-alpha"><b>Download v1.0.3-alpha APK</b></a> ·
  <a href="plugins/README.en.md">Built-in plugins</a> ·
  <a href="docs/releases/v1.0.3-alpha.md">v1.0.3-alpha guide (中文)</a> ·
  <a href="sdk/README.en.md">Build a plugin</a> ·
  <a href="CHANGELOG.md">Changelog</a> ·
  <a href="README.md">简体中文</a>
</p>

<p align="center">
  <a href="docs/images/v1/songs.png"><img src="docs/images/v1/songs.png" alt="Songs" width="31%"></a>
  <a href="docs/images/v1/player.png"><img src="docs/images/v1/player.png" alt="Vinyl player" width="31%"></a>
  <a href="docs/images/v1/lyrics.png"><img src="docs/images/v1/lyrics.png" alt="Synced lyrics" width="31%"></a>
</p>

> **Export a library backup before updating.** Install v1.0.2-beta (23) or v1.0.3-alpha (25) directly over v1.0.2 (21) to keep regular playlists, their order, stars and artwork. Skip v1.0.2-alpha (22). If you have already opened v1.0.2-alpha, upgrade and go to **Settings → Configuration backup → Exchange playlists → Restore only playlists from ZIP**. Recovery of deleted lists requires an earlier library backup or playlist file. Smart playlists, daily recommendations and named queues remain retired. [Upgrade guide in Chinese](docs/releases/v1.0.2-beta.md)

## Local v1.0.3-beta trial

This checkout targets build 26. The public GitHub prerelease remains alpha (25). For most phones, install `releases/v1.0.3-beta/Semplice-1.0.3-beta-arm64-v8a.apk` over your existing installation. See the [trial guide](docs/releases/v1.0.3-beta.md) and [verification record](docs/verification-v1.0.3-beta.md) in Chinese.

- Compare local edits, embedded tags and the system media index. Enable **Also rename the file** to preview a new name before writing tags. A matching LRC can be renamed separately.
- Photos remain visible behind playback controls and lyrics. A missing cover falls back to the theme color until artwork is available. Playlist subcategories use an accent underline. Explore has larger category labels.

## Play your first song

Most phones use `Semplice-1.0.3-alpha-arm64-v8a.apk`. For other devices, use the universal `Semplice-1.0.3-alpha.apk`. [Build instructions](docs/build.md#发布)

1. [Download the published v1.0.3-alpha](https://github.com/hair-0/Semplice/releases/tag/v1.0.3-alpha). If unsure, choose the universal build.
2. In Songs, tap the local library count and select a file or a music folder. Manage your folders under Settings → Permissions.
3. Play a track and tap the mini player. Tap the cover to open **Cover display** and choose still artwork or vinyl. Open Playback for volume, speed and the sleep timer. Open Lyrics to import LRC files, adjust timing or display lyrics over other apps.

**Local playback works without an account or plugin permissions.** When moving devices, export a backup in Settings and copy the audio files separately. Keep the unencrypted backup private.

## Try the v1.0.3-alpha appearance settings

- If text shows through menus, open **Settings → Appearance and themes → Player and navigation → Pop-up panels**. Preview opacity and blur before applying. Panels stay at least 96% opaque when blur is unavailable.
- In the player, tap the cover and choose **Playback background**. All three layouts share a light and a dark background. Each can follow the global background, use the current cover, show a custom background or display a solid color.
- Under **Appearance and themes**, open **Theme presets** to preview every page or **Page appearance** to edit one. Review changes to a page or to the shared background setting, then tap **Apply**.
- Selected bubbles show white text and icons. Hold to reveal the accent color on a clear background. Each row of Library categories has its own rounded outline, and longer buttons keep a continuous border.

## Organize your library

- Open **Library → Playlists** to create or star a playlist, change its cover or order, and add or remove tracks in bulk. Manage the current playback queue separately.
- Go to **Settings → Configuration backup → Transfer your library** and include **Playlists, favorites and order**. Select **Custom covers and portraits** to keep playlist images too. **Exchange playlists** imports and exports M3U and M3U8 files.
- A three-second message shows the new playback mode. Set the thickness from 2 to 12 dp under **Settings → Appearance and themes → Player and navigation → Playback progress thickness**.
- The mini player fills with the accent color as the track plays. Lists scroll behind both floating bars. Hold and drag the navigation bubble to switch pages.
- New photo backgrounds keep their original colors. Existing photos retain manual adjustments. Choose **Restore original colors** for full visibility and zero blur.
- Add the **Semplice player** widget to your home screen. Tap the gear to change its layout. Play and pause remain accessible at the smallest size.
- Hourly listening totals are opt-in and stored locally. Turn them off or clear them in **Settings → General → Listening data**. Historical days have no inferred hourly data.
- Edits stay in the player by default. To share edits with other players, choose to write tags and artwork to the original audio. Grant access to that file or its folder when prompted. No separate backup folder is required for audio tags or artwork.

## Open Explore

Use the view button at the top right to switch between list and card layouts. Semplice remembers your choice. The player includes five [signed plugins](plugins/README.en.md).

- **AI library** 1.0.5 compares releases by source and lets you retry an artwork preview. Saving reuses the verified preview image.
- **Batch workspace** 1.0.4 can resume or undo reviewed steps. **Listening statistics** 1.0.3 and **AI statistics** 1.0.2 support period comparisons, interactive charts and report sharing.
- **Library health** 1.0.0 flags missing tags, artwork, lyrics, inaccessible files and possible duplicates. Compare filenames, folders, lengths and audio quality before making changes. The scan never deletes tracks. Open **Music folders** to add a folder or renew access.

**Each plugin starts enabled with no access.** Open it to review its signature, domains and permissions. Clear any preselected permissions you do not want and save, or cancel to decide later. Grant AI library access to your library and models before using its batch steps. Each statistics plugin starts recording only after you grant access, subject to your recording preferences.

Library health is added once on upgrade. You can remove a plugin without having it reappear on restart.

<p align="center">
  <a href="docs/images/v1/library.png"><img src="docs/images/v1/library.png" alt="Album grid" width="31%"></a>
  <a href="plugins/docs/images/explore.png"><img src="plugins/docs/images/explore.png" alt="Explore and the first-use permission review" width="31%"></a>
  <a href="plugins/docs/images/listening-statistics-ring.png"><img src="plugins/docs/images/listening-statistics-ring.png" alt="Listening time by track for the last seven days" width="31%"></a>
</p>

1. Tap **+** in Explore. Choose one or more intact ZIP or JS files and review each package, or use a public HTTPS download link such as the [permission-free example](https://raw.githubusercontent.com/hair-0/Semplice/v1.0.0/sdk/examples/hello-semplice.js).
2. For a private repository, sign in to GitHub in your phone browser. Download the individual ZIP under **Assets**, skipping **Source code**. Open or share the file with Semplice. Keep access tokens out of the app.
3. Check the author, version, signature, domains and permissions. Anyone can claim authorship of unsigned code. Install only code you trust. Use Plugin management to disable, revoke access, roll back or uninstall.

The plugin update center can compare an external package with the installed version and save a release page for later. Player upgrades update recognized built-in packages while retaining settings, grants and disabled states. New permissions and domains require review. Uninstalled plugins stay removed until you choose **+ → Restore built-ins**.

When importing lyrics with a compatible external plugin, confirm the target track. The default saves lyrics in Semplice for immediate use. To share them with other players, choose the separate LRC action and check where the file was saved. For media subject to sign-in, verification, authorization or regional restrictions, check the source site.

Plugins use the **Semplice JavaScript API**. Scripts for other players need porting. Start with the [tutorial](sdk/README.en.md), [template](sdk/template), [type definitions](sdk/semplice.d.ts) and [manifest schema](sdk/manifest.schema.json).

<details>
<summary>Architecture and build</summary>

```mermaid
flowchart LR
    F["Selected files"] --> L["Library"]
    L --> P["Queue"] --> M["Playback"]
    L --> C["Albums, playlists and favorites"]
    M --> Y["Synced and floating lyrics"]
```

```mermaid
flowchart LR
    J["JS / ZIP"] --> V["Validation and grants"] --> S["Isolated process"]
    S <-->|Scoped API| H["Player"]
    H --> D["Native Explore screens"]
```

[Build and test](docs/build.md) · [Contribute](CONTRIBUTING.md) · [v1.0.3-alpha verification](docs/verification-v1.0.3-alpha.md) · [Beta verification](docs/verification-v1.0.2-beta.md) · [Security](SECURITY.md)

</details>

The Android screenshots use original fixture recordings and [Emotional Piano](https://commons.wikimedia.org/wiki/File:Emotional_piano.wav) by triangelx (CC0). Demo music and examples stay outside the APK.

[GPL-3.0-only](LICENSE) · [Third-party notices](THIRD_PARTY_NOTICES.md)
