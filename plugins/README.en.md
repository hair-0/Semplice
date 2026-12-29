<p align="center">
  <a href="extensions/library-health/"><img src="extensions/library-health/icon.png" width="54" alt="Library health"></a>　
  <a href="extensions/ai-library/"><img src="extensions/ai-library/icon.png" width="54" alt="AI library"></a>　
  <a href="extensions/batch-workspace/"><img src="extensions/batch-workspace/icon.png" width="54" alt="Batch workspace"></a>　
  <a href="extensions/listening-statistics/"><img src="extensions/listening-statistics/icon.png" width="54" alt="Listening statistics"></a>　
  <a href="extensions/ai-statistics/"><img src="extensions/ai-statistics/icon.png" width="54" alt="AI statistics"></a>
</p>
<h1 align="center">Semplice built-in plugins</h1>

[简体中文](README.md) · [Player](../README.en.md) · [Development](docs/development.md) · [Changes](CHANGELOG.md)

Semplice 1.0.3-beta includes five signed plugins. On first use, clear unwanted permissions and confirm your selection. Closing the prompt grants no access. Local playback works without granting access.

| Plugin | What you can do | Version |
| --- | --- | --- |
| [Library health](extensions/library-health/) | Find missing information, inaccessible files and possible duplicates on this device | 1.0.0 |
| [AI library](extensions/ai-library/) | Review the current track or choose another, compare editions, retry artwork previews and edit lyrics | 1.0.5 |
| [Batch workspace](extensions/batch-workspace/) | Edit steps, select tracks, review the queue and resume interrupted work | 1.0.4 |
| [Listening statistics](extensions/listening-statistics/) | Explore time, plays, trends, track and artist shares and a year of listening activity | 1.0.3 |
| [AI statistics](extensions/ai-statistics/) | Track calls, failures, tokens and known costs, set a budget and review changes | 1.0.2 |

<p align="center">
  <a href="docs/images/listening-statistics.png"><img src="docs/images/listening-statistics.png" alt="Seven days of listening" width="31%"></a>
  <a href="docs/images/listening-statistics-ring.png"><img src="docs/images/listening-statistics-ring.png" alt="Share by track" width="31%"></a>
  <a href="docs/images/listening-statistics-calendar.png"><img src="docs/images/listening-statistics-calendar.png" alt="Daily listening activity" width="31%"></a>
</p>

Tap a bar or drag along the line to inspect a date. Tap a ring segment or its legend to see the share. Swipe the calendar horizontally to see earlier weeks. The screenshots use sample data.

In Explore, switch between cards and the list using the view button. In AI library, check the artist, album and release before confirming artwork. The player can reuse the validated preview to save that cover. If a preview expires, load it again and confirm the selection.

## Updates and recovery

Semplice adds Library health once on upgrade. Listening statistics no longer requests library access. Hourly totals are opt-in and stay on the device.

Player upgrades update recognized original packages and keep settings, granted access and disabled states. New permissions or broader domain access require review. Rolling back a plugin keeps that revision until the player offers a newer update.

Uninstalled plugins stay removed. In **Explore**, tap **+ → Restore built-in plugins** and review a package offline. If you kept the settings when uninstalling, the plugin will reuse them. The [app assets](../app/src/main/assets/plugins/) contain the signed packages and SHA-256 index.

## Other plugins

Use **+** to choose a ZIP, a JS file with a manifest or a public HTTPS download link. For private releases, sign in with an authorized account in a browser and download the individual ZIP under **Assets**. Open or share the intact ZIP with Semplice. Private plugins are distributed separately.

Select or share up to 12 files at once, with a combined preview limit of 16 MiB. Review each package and choose its permissions individually. You can still inspect the other packages if a file is damaged or a cloud provider times out. Save the affected file on the phone and retry it separately. If another share arrives during review, you can keep the current import or switch to the new files.

In the plugin update center, compare an external package against your installed version or save a public HTTPS release page to open in the browser.

[SDK](../sdk/README.en.md) · [GPL-3.0-only](LICENSE) · [Credits](THIRD_PARTY_NOTICES.md)
