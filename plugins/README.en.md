<p align="center">
  <a href="extensions/ai-library/"><img src="extensions/ai-library/icon.png" width="54" alt="AI library"></a>　
  <a href="extensions/batch-workspace/"><img src="extensions/batch-workspace/icon.png" width="54" alt="Batch workspace"></a>　
  <a href="extensions/listening-statistics/"><img src="extensions/listening-statistics/icon.png" width="54" alt="Listening statistics"></a>　
  <a href="extensions/ai-statistics/"><img src="extensions/ai-statistics/icon.png" width="54" alt="AI statistics"></a>
</p>
<h1 align="center">Semplice built-in plugins</h1>

[简体中文](README.md) · [Player](../README.en.md) · [Development](docs/development.md) · [Changes](CHANGELOG.md)

Semplice 1.0.2 includes four signed plugins. Each asks for access on first use. Local playback works without granting access.

| Plugin | What you can do | Version |
| --- | --- | --- |
| [AI library](extensions/ai-library/) | Review the current track or choose another, compare editions and artwork, edit lyrics and build playlists | 1.0.1 |
| [Batch workspace](extensions/batch-workspace/) | Edit steps, select tracks, review the queue and resume interrupted work | 1.0.1 |
| [Listening statistics](extensions/listening-statistics/) | Explore time, plays, trends, track and artist shares and a year of listening activity | 1.0.1 |
| [AI statistics](extensions/ai-statistics/) | Track calls, failures, tokens and known costs, set a budget and review changes | 1.0.1 |

<p align="center">
  <a href="docs/images/listening-statistics.png"><img src="docs/images/listening-statistics.png" alt="Seven days of listening" width="31%"></a>
  <a href="docs/images/listening-statistics-ring.png"><img src="docs/images/listening-statistics-ring.png" alt="Share by track" width="31%"></a>
  <a href="docs/images/listening-statistics-calendar.png"><img src="docs/images/listening-statistics-calendar.png" alt="Daily listening activity" width="31%"></a>
</p>

Tap a bar or drag along the line to inspect a date. Tap a ring segment or its legend to see the share. Swipe the calendar horizontally to see earlier weeks. The screenshots use sample data.

## Updates and recovery

Player upgrades update recognized original packages and keep settings, granted access and disabled states. New permissions or broader domain access require review. Rolling back a plugin keeps that revision until the player offers a newer update.

Uninstalled plugins stay removed. In **Explore**, tap **+ → Restore built-in plugins** and review a package offline. If you kept the settings when uninstalling, the plugin will reuse them. The [app assets](../app/src/main/assets/plugins/) contain the signed packages and SHA-256 index.

## Other plugins

Use **+** to choose a ZIP, a JS file with a manifest or a public HTTPS download link. For private releases, sign in with an authorized account in a browser and download the individual ZIP under **Assets**. Open or share the intact ZIP with Semplice. Private plugins are distributed separately.

[SDK](../sdk/README.en.md) · [GPL-3.0-only](LICENSE) · [Credits](THIRD_PARTY_NOTICES.md)
