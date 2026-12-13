<p align="center"><img src="docs/images/semplice.svg" alt="Semplice · A local music player for Android" width="100%"></p>
<p align="center">A local music player for Android 10 and later</p>
<p align="center"><a href="https://github.com/hair-0/Semplice/releases">Releases</a> · <a href="README.md">简体中文</a> · <a href="CHANGELOG.md">Changelog</a> · <a href="LICENSE">GPL-3.0-only</a></p>

<p align="center">
  <a href="docs/images/epsilon/songs.png"><img src="docs/images/epsilon/songs.png" alt="Songs" width="31%"></a>
  <a href="docs/images/epsilon/player.png"><img src="docs/images/epsilon/player.png" alt="Vinyl player" width="31%"></a>
  <a href="docs/images/epsilon/lyrics.png"><img src="docs/images/epsilon/lyrics.png" alt="Lyrics and readings" width="31%"></a>
</p>
<p align="center"><sub>Orchid theme · Original demo recordings and <a href="https://commons.wikimedia.org/wiki/File:Emotional_piano.wav">Emotional Piano</a> by triangelx (CC0)</sub></p>

<details>
<summary>See Albums and Explore</summary>

<p align="center">
  <a href="docs/images/epsilon/library.png"><img src="docs/images/epsilon/library.png" alt="Albums" width="36%"></a>
  <a href="docs/images/epsilon/explore.png"><img src="docs/images/epsilon/explore.png" alt="Explore" width="36%"></a>
</p>
</details>

<img src="docs/images/gram_light.png" alt="App icon" align="left" width="72">

Semplice plays music from files and folders you choose. You can build playlists, edit tags and follow synced lyrics offline. Optional plugins add online search, artist information and model-assisted library tools.

**The v0.1.7-epsilon preview resets the current appearance once.** Save your existing look as a preset before upgrading. Saved presets and library data are retained. The built-in updater follows stable releases only.

## Start listening

1. Tap the collection count in Songs to add a file or folder. You can also manage folders under Settings → Permissions.
2. Tap a track and open the mini player. Tap the artwork for layout options. Use Playback for volume, speed, balance, audio profiles and fades.
3. Open Lyrics and long-press a line to loop it, look up a word, save it or share a lyric card. The app can display translations, kana, romanization and backing vocals when available.
4. Before moving to a new device, export a library ZIP. Copy your music separately. Scan it on the new phone and review the matches before restoring. Archives are unencrypted and exclude audio, API keys and device permissions.

## What's in the preview

- **Playback** includes optional crossfade, ReplayGain, artist spacing in shuffle mode, scheduled playback, Android Auto browsing and a resizable home-screen widget.
- **Appearance** starts with an animated orchid background, Crimson Text, LXGW WenKai and Dancing Script. Choose a startup tab, adjust the crop per screen or pin a shortcut using a local image.
- **Library tools** support artist portraits, editable prompts, local usage tracking, optional cost estimates, monthly reminders and a bounded undo history. Confirm what you send to a model before using online tools.
- **Online sources** have separate search, playback and download checks. Some YouTube results still return access errors when requesting audio. The official video and an explicitly licensed alternative recording are separate options.

## Build

Use JDK 17, Android SDK 37.0 and Build-Tools 36.0.0. Configure `ANDROID_HOME` and run the following commands.

~~~sh
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
./gradlew -PsempliceAbiApks=true :app:assembleRelease
~~~

See the [verification notes](docs/verification-v0.1.7-epsilon.md), [contributing guide](CONTRIBUTING.md), [security policy](SECURITY.md) and [third-party notices](THIRD_PARTY_NOTICES.md). Original source is available under [GPL-3.0-only](LICENSE). Third-party assets retain their own licenses.
