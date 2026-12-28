<p align="center">
  <img src="docs/images/gram_light.png" width="96" height="96" alt="Semplice gramophone app icon">
</p>
<p align="center"><img src="docs/images/semplice.svg" alt="Semplice · Local music for Android" width="100%"></p>

<p align="center"><strong>Pick a folder and put on a record. Listen offline, follow the lyrics and build your own collection.</strong></p>
<p align="center">Android 10+　·　v1.0.2-alpha　·　GPL-3.0-only</p>
<p align="center">
  <a href="https://github.com/hair-0/Semplice/releases"><b>Download APK</b></a> ·
  <a href="plugins/README.en.md">Built-in plugins</a> ·
  <a href="sdk/README.en.md">Build a plugin</a> ·
  <a href="CHANGELOG.md">Changelog</a> ·
  <a href="README.md">简体中文</a>
</p>

<p align="center">
  <a href="docs/images/v1/songs.png"><img src="docs/images/v1/songs.png" alt="Songs" width="31%"></a>
  <a href="docs/images/v1/player.png"><img src="docs/images/v1/player.png" alt="Vinyl player" width="31%"></a>
  <a href="docs/images/v1/lyrics.png"><img src="docs/images/v1/lyrics.png" alt="Synced lyrics" width="31%"></a>
</p>

> **Before upgrading**　v1.0.2-alpha (22) deletes playlists, smart playlists, daily recommendations and named queues, including their stored data. Track favorites, the current queue and audio files remain. Keep a backup exported from the previous version and its installer if you need those collections. See the [upgrade guide](docs/releases/v1.0.2-alpha.md).

## Play your first song

**Local releases** are grouped by version under `releases/` at the project root. The universal APK is `releases/v1.0.2-alpha/Semplice-1.0.2-alpha.apk`. Git checkouts exclude these local archives. See the [release instructions](docs/build.md#发布) to build them.

1. Pick a published APK from [Releases](https://github.com/hair-0/Semplice/releases). Most phones use `arm64-v8a`. If unsure, choose the universal build, such as `Semplice-1.0.2.apk`.
2. In Songs, tap the local library count and select a file or a music folder. Manage your folders under Settings → Permissions.
3. Play a track and tap the mini player. Tap the cover to switch between still artwork and vinyl. Open Playback for volume, speed and the sleep timer. Open Lyrics to import LRC files, adjust timing or display lyrics over other apps.

**Local playback works without an account or plugin permissions.** When moving devices, export a backup in Settings and copy the audio files separately. Keep the unencrypted backup private.

## Organize your library

- Browse albums, artists, folders and favorites. Reorder or remove tracks in the active queue.
- A three-second message shows the new playback mode. Set the thickness from 2 to 12 dp under **Settings → Appearance and themes → Player and navigation → Playback progress thickness**.

- Add the **Semplice player** widget to your home screen. Tap the gear to change its layout. Play and pause remain accessible at the smallest size.
- Hourly listening totals are opt-in and stored locally. Turn them off or clear them in **Settings → General → Listening data**. Historical days have no inferred hourly data.
- Edits stay in the player by default. To share edits with other players, choose to write tags and artwork to the original audio. Grant access to that file or its folder when prompted. No separate backup folder is required for audio tags or artwork.

## Open Explore

Semplice v1.0.2-alpha includes five [signed plugins](plugins/README.en.md). **Library health** 1.0.0 flags missing tags, artwork, lyrics, inaccessible files and potential duplicates. Tap a duplicate to compare file names, folders, lengths and audio quality on the device. The scan never deletes tracks. Open **Music folders** from an empty library or an access warning to add a folder or renew access. AI library, Batch workspace and Listening statistics ship at 1.0.3. AI statistics stays at 1.0.2. Compare editions by source in **AI library**, resume or undo work in **Batch workspace**, and compare periods or share reports from **Listening statistics** and **AI statistics**.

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

Plugins use the **Semplice JavaScript API**. Scripts for other players need porting. Start with the [tutorial](sdk/README.en.md), [template](sdk/template), [type definitions](sdk/semplice.d.ts) and [manifest schema](sdk/manifest.schema.json).

<details>
<summary>Architecture and build</summary>

```mermaid
flowchart LR
    F["Selected files"] --> L["Library"]
    L --> P["Queue"] --> M["Playback"]
    L --> C["Albums and favorites"]
    M --> Y["Synced and floating lyrics"]
```

```mermaid
flowchart LR
    J["JS / ZIP"] --> V["Validation and grants"] --> S["Isolated process"]
    S <-->|Scoped API| H["Player"]
    H --> D["Native Explore screens"]
```

[Build and test](docs/build.md) · [Contribute](CONTRIBUTING.md) · [Alpha verification](docs/verification-v1.0.2-alpha.md) · [Security](SECURITY.md)

</details>

The Android screenshots use original fixture recordings and [Emotional Piano](https://commons.wikimedia.org/wiki/File:Emotional_piano.wav) by triangelx (CC0). Demo music and examples stay outside the APK.

[GPL-3.0-only](LICENSE) · [Third-party notices](THIRD_PARTY_NOTICES.md)
