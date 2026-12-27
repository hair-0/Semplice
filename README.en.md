<p align="center">
  <img src="docs/images/gram_light.png" width="96" height="96" alt="Semplice gramophone app icon">
</p>
<p align="center"><img src="docs/images/semplice.svg" alt="Semplice · Local music for Android" width="100%"></p>

<p align="center"><strong>Pick a folder and put on a record. Listen offline, follow the lyrics and build your own collection.</strong></p>
<p align="center">Android 10+　·　v1.0.2　·　GPL-3.0-only</p>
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

## Play your first song

**Local releases** are grouped by version under `releases/` at the project root. The universal APK is `releases/v1.0.2/Semplice-1.0.2.apk`. Git checkouts exclude these local archives. See the [release instructions](docs/build.md#发布) to build them.

1. Pick a published APK from [Releases](https://github.com/hair-0/Semplice/releases). Most phones use `arm64-v8a`. If unsure, choose the universal build, such as `Semplice-1.0.2.apk`.
2. In Songs, tap the local library count and select a file or a music folder. Manage your folders under Settings → Permissions.
3. Play a track and tap the mini player. Tap the cover to switch between still artwork and vinyl. Open Playback for volume, speed and the sleep timer. Open Lyrics to import LRC files, adjust timing or display lyrics over other apps.

**Local playback works without an account or plugin permissions.** When moving devices, export a backup in Settings and copy the audio files separately. Keep the unencrypted backup private.

## Open Explore

Semplice v1.0.2 includes four [official plugins](plugins/README.en.md) at plugin version 1.0.1. Use **AI library** to choose covers and edit lyrics, **Batch workspace** to process an album, **Listening statistics** for your top tracks and **AI statistics** for model usage.

**Each plugin starts enabled with no access.** Open it to review its signature, domains and permissions. Select the permissions you want and save, or cancel to decide later. Grant AI library access to your library and models before using its batch steps. Each statistics plugin starts recording only after you grant access, subject to your recording preferences.

Upgrading adds missing defaults once and preserves installed versions, permissions and settings. You can remove a plugin without having it reappear on restart.

<p align="center">
  <a href="docs/images/v1/library.png"><img src="docs/images/v1/library.png" alt="Album grid" width="31%"></a>
  <a href="plugins/docs/images/explore.png"><img src="plugins/docs/images/explore.png" alt="Explore with four bundled plugins awaiting permission review" width="31%"></a>
  <a href="plugins/docs/images/listening-statistics.png"><img src="plugins/docs/images/listening-statistics.png" alt="Listening trends for the last seven days" width="31%"></a>
</p>

1. Tap **+** in Explore. Choose a local ZIP or JS file without unzipping it, or use a public HTTPS download link such as the [permission-free example](https://raw.githubusercontent.com/hair-0/Semplice/v1.0.0/sdk/examples/hello-semplice.js).
2. For a private repository, sign in to GitHub in your phone browser. Download the individual ZIP under **Assets**, skipping **Source code**. Open or share the file with Semplice. Keep access tokens out of the app.
3. Check the author, version, signature, domains and permissions. Anyone can claim authorship of unsigned code. Install only code you trust. Use Plugin management to disable, revoke access, roll back or uninstall.

Player upgrades update recognized built-in packages while retaining settings, grants and disabled states. New permissions and domains require review. Uninstalled plugins stay removed until you choose **+ → Restore built-ins**.

Plugins use the **Semplice JavaScript API**. Scripts for other players need porting. Start with the [tutorial](sdk/README.en.md), [template](sdk/template), [type definitions](sdk/semplice.d.ts) and [manifest schema](sdk/manifest.schema.json).

<details>
<summary>Architecture and build</summary>

```mermaid
flowchart LR
    F["Selected files"] --> L["Library"]
    L --> P["Queue"] --> M["Playback"]
    L --> C["Albums and playlists"]
    M --> Y["Synced and floating lyrics"]
```

```mermaid
flowchart LR
    J["JS / ZIP"] --> V["Validation and grants"] --> S["Isolated process"]
    S <-->|Scoped API| H["Player"]
    H --> D["Native Explore screens"]
```

[Build and test](docs/build.md) · [Contribute](CONTRIBUTING.md) · [v1.0.2 verification](docs/verification-v1.0.2.md) · [Security](SECURITY.md)

</details>

The Android screenshots use original fixture recordings and [Emotional Piano](https://commons.wikimedia.org/wiki/File:Emotional_piano.wav) by triangelx (CC0). Demo music and examples stay outside the APK.

[GPL-3.0-only](LICENSE) · [Third-party notices](THIRD_PARTY_NOTICES.md)
