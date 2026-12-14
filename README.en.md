<p align="center"><img src="docs/images/semplice.svg" alt="Semplice · Local music for Android" width="100%"></p>

<p align="center"><strong>Pick a folder and put on a record. Listen offline, follow the lyrics and build your own collection.</strong></p>
<p align="center">Android 10+　·　v1.0.0　·　GPL-3.0-only</p>
<p align="center">
  <a href="https://github.com/hair-0/Semplice/releases"><b>Download APK</b></a> ·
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

1. Pick a published APK from [Releases](https://github.com/hair-0/Semplice/releases). Most phones use `arm64-v8a`. If unsure, choose the universal `Semplice-1.0.0.apk`.
2. In Songs, tap the local library count and select a file or a music folder. Manage your folders under Settings → Permissions.
3. Play a track and tap the mini player. Tap the cover to switch between still artwork and vinyl. Open Playback for volume, speed and the sleep timer. Open Lyrics to import LRC files, adjust timing or display lyrics over other apps.

**Local playback works without an account or plugins.** When moving devices, export a backup in Settings and copy the audio files separately. Keep the unencrypted backup private.

## Add a tool

**The APK ships with zero plugins.** Explore offers an importer, plugin management and a developer guide.

<p align="center">
  <a href="docs/images/v1/library.png"><img src="docs/images/v1/library.png" alt="Album grid" width="31%"></a>
  <a href="docs/images/v1/explore.png"><img src="docs/images/v1/explore.png" alt="Explore on a new install" width="31%"></a>
  <a href="docs/images/v1/plugin-example.hello-semplice.png"><img src="docs/images/v1/plugin-example.hello-semplice.png" alt="Imported SDK example" width="31%"></a>
</p>

1. Read the [permission-free example](sdk/examples/hello-semplice.js). Go to Explore → Import plugin and choose a local `.js` or `.zip`, or paste the [direct HTTPS link](https://raw.githubusercontent.com/hair-0/Semplice/v1.0.0/sdk/examples/hello-semplice.js) and tap Review link.
2. Check the author, version, signature, domains and permissions. Anyone can claim authorship of unsigned code. Import only code you trust.
3. Open the example in Explore. Import a newer version with the same ID to update and retain settings. Use Settings → Plugin management to disable it, revoke access or roll back one version.

Plugins use the **Semplice JavaScript API** and have independent release cycles. Scripts for other players need porting. Start with the [tutorial](sdk/README.en.md), [template](sdk/template), [type definitions](sdk/semplice.d.ts) and [manifest schema](sdk/manifest.schema.json).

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

[Build and test](docs/build.md) · [Contribute](CONTRIBUTING.md) · [Verification](docs/verification-v1.0.0.md) · [Security](SECURITY.md)

</details>

The Android screenshots use original fixture recordings and [Emotional Piano](https://commons.wikimedia.org/wiki/File:Emotional_piano.wav) by triangelx (CC0). Demo music and examples stay outside the APK.

[GPL-3.0-only](LICENSE) · [Third-party notices](THIRD_PARTY_NOTICES.md)
