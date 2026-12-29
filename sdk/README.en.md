# Build your first Semplice plug-in

[中文](README.md) · [Type declarations](semplice.d.ts) · [Manifest schema](manifest.schema.json) · [Examples](examples) · [Project home](../README.en.md)

**Plug-in API 1.0.0** lets JavaScript describe the content and actions for native Semplice pages. To get started, you need a text editor, this public repository and an Android device running Semplice 1.0.0 or later.

## Try the demos

1. Tap **+** in **Explore** or use the add button in **Plugin management**. Choose a file or paste a raw HTTPS link under **Install from a link** and tap **Continue**.
2. Check the ID, version, author, signature, sites and permissions. The demos are unsigned and their source is available for inspection. Grant only the access you trust and select **Install**.
3. Open the plug-in from **Explore**. Expand its entry in the manager to review permissions, dependencies and the last error.

| Importable file | Try this | Access |
| --- | --- | --- |
| [Hello Semplice](https://raw.githubusercontent.com/hair-0/Semplice/v1.0.0/sdk/examples/hello-semplice.js) | Tap **Say hello** and look for the success message | None |
| [Local Music Inspector](https://raw.githubusercontent.com/hair-0/Semplice/v1.0.0/sdk/examples/local-music-inspector.js) | Search your library, then open a result to see its album, artist and duration | Library |
| [Demo Lyrics Provider](https://raw.githubusercontent.com/hair-0/Semplice/v1.0.0/sdk/examples/demo-lyrics-provider.js) | Search for “Sea”, preview the sample lyrics, choose a test track and inspect the proposal. You can cancel at this point | Library and lyrics |

All three work offline. The original sample lyrics are for demonstration only. Accepting the proposal changes the lyrics for the selected track in the player. Use a disposable test track.

## Start with a single file

Save the following as `hello.js` in UTF-8. Keep the complete manifest on the first line. Give it a unique ID and your own author name before importing it.

```js
// @semplice {"id":"example.my-greeting","name":"Daily greeting","version":"1.0.0","author":"Your name","description":"Show a short greeting.","apiVersion":"^1.0.0","capabilities":["explore"],"permissions":[]}
definePlugin({
  home({lang}) {
    return {
      title: lang === "zh" ? "每日问候" : "Daily greeting",
      rows: [{title: "Hello, Semplice!"}],
      actions: [{title: "♫", method: "wave"}]
    };
  },
  wave() {
    return {message: "♪ ♫ ♪"};
  }
});
```

Call `definePlugin` once when the script loads. The player invokes `home(input)` on entry and the selected method when a button is tapped. Returning a single `message` keeps the page visible. Each method runs in a fresh isolated environment. Pass state in an action's `data` object or request `storage` access for persistence.

## Package a ZIP

Copy the [template](template) and edit `manifest.json` and `index.js`. The sample form saves a local greeting. Use Python 3.10+ and Node.js 22+ for packaging, plus OpenSSL to sign or verify packages. Run these commands from the repository root.

```sh
python3 sdk/pack.py sdk/examples/hello-semplice.js
python3 sdk/pack.py sdk/template -o build/my-first-plugin.zip
python3 sdk/pack.py build/my-first-plugin.zip
node sdk/test.mjs
python3 sdk/test_pack.py
```

- The tool checks the manifest and JavaScript syntax. It includes the manifest, entry, declared icon and files under `assets/`. The example tests only run the checked-in demos.
- The packer skips `node_modules`, `__pycache__` and `.pytest_cache` under `assets/` and rejects files with PEM private key headers. Inspect the ZIP for tokens and other credentials before sharing it.
- Keep `manifest.json` and the default entry `index.js` at the archive root. Bundle JavaScript dependencies into one entry before packaging. The runtime provides no Node, DOM, `require` or native Android objects.
- A 256 × 256 PNG works well as an icon. WEBP, JPG and JPEG are supported too. Assets may include JS, JSON, images, TXT and Markdown. Bundle any required data into the entry at build time. Additional scripts do not execute automatically.
- Limits are 8 MiB compressed, 16 MiB expanded, 128 entries, 4 MiB per file or standalone script and 64 KiB for the manifest. Use slash-separated paths with letters, digits, underscores, dots or hyphens. Start each segment with an ASCII letter, digit or underscore.
- Reference [semplice.d.ts](semplice.d.ts) in your editor for completion. Associate [manifest.schema.json](manifest.schema.json) externally in the editor to avoid inserting unsupported fields.

## Pages and calls

Page methods receive `lang`, `query`, `data`, `fields` and optionally `task`. With library access the input may contain `track` and `selected`. Return JSON-compatible values. See the [type declarations](semplice.d.ts) for the arguments and results.

| Field | Player behavior |
| --- | --- |
| `rows` | Rows with a `title`, optional `subtitle`, remote `image`, a `bar` from 0 to 1, actions and a `selectable` ID |
| `actions` | Each button takes a `title`, `method` and optional `data` object. Method names use letters, digits and underscores, beginning with a letter or underscore |
| `query` | Shows a search box with this placeholder. Submission invokes `search(input)` |
| `fields` | Supply `key`, `label` and `value` for each field. Read submitted text from `input.fields[key]`. A masked field only hides the display. Use model settings for credentials |
| `message` | Displays feedback. Include rows, actions, fields or a query to replace the page |

A page displays up to 1,000 rows, 30 fields and 40 actions per group. Selection is capped at 500 items. Page results and arguments sent to the host can nest objects and arrays up to 64 levels deep. Prefer paginated results and small action payloads.

Bridge calls return promises. Permission names match the namespace except where noted. Handle denied or revoked permissions, cancellations and empty results.

| Namespace | Operations |
| --- | --- |
| `semplice.library` | `list({query,offset,limit})` returns up to 250 tracks. Use `get({id})` for details, `propose` and `portrait` for reviewed changes |
| `semplice.player` | `current()` returns the current track. `play({id})` plays a local song, or pass a remote media descriptor |
| `semplice.lyrics` | `get({id})` reads lyrics. `propose({id,text})` asks for review and accepts an optional `translation` string. Set `writeBack:true` for a separate sidecar file confirmation |
| `semplice.storage` | `get({key})` and `set({key,value})` use private JSON storage. A null value deletes a key. Each revision has up to 512 keys and 1 MiB |
| `semplice.network` | `request({url})` returns status, selected headers and body. GET, HEAD and POST are available. Requests and redirects use declared hosts. `wait({ms})` pauses for up to 5 seconds |
| `semplice.downloads` | `add(media)` queues a download after review |
| `semplice.ai` | `configure()` opens model settings, `generate({task,prompt})` requests text and `transcribe({id})` requests transcription. Users review outgoing data. Providers may charge fees |
| `semplice.statistics` | `listening({days})`, `ai({days})` and `history()` query local data. Budget changes and undo require approval |
| `semplice.events` | `plugins()` and `progress({message})` require events permission. `current()` also requires player permission. Starting with Semplice 1.0.1, `plugins()` skips bundled plug-ins awaiting review. Only the signed batch workspace can use `events.call`, and a recipient needs library access to receive track data. |
| `semplice.ui` | `message({message})` displays progress without a grant. `open({url})` requires network access and confirmation |

### Tabs and charts

Semplice 1.0.2 adds optional page fields to API 1.0.0. Put tab actions in `toolbar`, give them the same `group` and mark the active item with `selected: true`. Use `actions` for buttons, optionally with `kind: "primary"`. Use `rows` for tracks and candidates. A `track` header needs library access for local art. Consecutive pages with `replace: true` preserve the scroll position when filters change.

Send up to 12 `metrics` and four `charts`, each with optional `controls`. A `bar` or `line` chart supports 720 points, a `ring` supports eight and a `calendar` supports 366 consecutive ISO dates. Each point has a `label`, a finite nonnegative `value` and optional `detail`. Use `failed` for the failed portion of a count and `unknown` to flag dates with missing costs.

With statistics permission and `input.features?.statsSummary`, use `semplice.statistics.summary` for today, seven days, 30 days or all time (`days: 0`) in local time. All-time trends are monthly. The calendar always covers the past year. For rankings, increment `offset` by 50 if `more` is true. Shares include the top five and the combined remainder. Costs exclude unpriced calls, counted in `unknown`. See [types](semplice.d.ts) and [Listening statistics](../plugins/extensions/listening-statistics/index.js).

### Selection in v1.0.2-alpha

- Give each `selectable` row a stable ID. The host shows a select-page control and initially selects eligible rows. Refreshing the same selection scope respects cleared rows. Explicit incoming selections take precedence.
- Reuse `selectionScope` when paging through one query and change it for a new query. Keep each page under the 500-item selection limit. Exceeding it preserves the previous selection. Receiving `input.selected` requires library access.
- For plugin-managed controls set `checkState` to `"none"`, `"some"` or `"all"` with `method` and `data`. Omit `selectable` on these rows. Consecutive responses with the same nonempty `selectionGroup` update the current page in place.
- The host has removed `semplice.library.playlist`. Remove playlist actions and calls in existing scripts. The optional page fields retain API version 1.0.0.

### Optional features in 1.0.2

- With `input.features?.editPreviews`, call `semplice.library.get({id, preview: "tags"})` before a lookup. Use `"artwork"` for cover or combined edits, or `"lyrics"` with lyrics permission for lyric changes. Pass the returned `previewId` and song `id` to `library.propose` or `lyrics.propose`. The host retains up to 64 previews in the current plugin page. After saving or on expiry, reload and ask the user to review again. Keep the handle out of saved tasks, settings and network requests.

- With `input.features?.lyricRows`, request a `"lyrics"` preview, then call `semplice.lyrics.get({id, format: "sourceRows"})` for an array of original rows. Submit one nonempty single-line translation per row using `semplice.lyrics.propose({id, previewId, translations})`. This preserves the original words and timings. An expired preview, missing line or extra translation cancels the edit.
- In player v1.0.2-beta and later, when `input.features?.lyricReceipts` is true, pass `receipt:true` to `lyrics.propose` to get `{id, rows, location}` after successful readback. The receipt gives the saved row count and `"app"` or `"app+sidecar"`. Check the actual result even when requesting `writeBack:true`. Without a receipt request the result remains a boolean.
- From v1.0.3-beta, a lyric receipt can include `sidecarIssue` and a localized `message` when app storage succeeded but the LRC file could not be written. Keep the saved draft and offer a separate file retry. Pass `receipt:true` to `library.propose` to receive `{changed, location}`, where location is `"app"` or `"file"`. Matching values return `changed:false`. Earlier hosts return a boolean.
- With `input.features?.filterMissing`, call `semplice.library.filterMissing({missing: "metadata", query: "", offset: 0, limit: 100})`. For `"lyrics"`, request lyrics access too. The host returns up to 100 matches in `items`. Pass the returned `offset` back until it reaches `total`. A scan yields after about 20 seconds, so even an empty page may have a continuation. Reset the offset when changing filters.
- With `input.features?.statsPeriods`, summaries accept `days: 90`, `days: 365`, or a `period` of `week`, `month`, `year` or `custom`. For custom periods, supply inclusive `from` and `to` dates in `YYYY-MM-DD` format. The range can span up to 366 days through today. Weeks start on Monday. Calendar periods compare the same elapsed part of the preceding period. Rolling and custom periods compare the preceding interval of equal length. Check for `previous` and `yearAgo` before using them.
- The API stays at 1.0.0. Hourly totals, health scans, batch recovery, catalog searches and report sharing are reserved for their designated signed built-ins. Third-party plug-ins can use the public methods above. Feature flags still require the relevant permissions.

### Network and media sources

Use lowercase hosts such as `["music.example.org","*.cdn.example.org"]` in `domains`. Wildcards cover subdomains only. Use public HTTPS destinations. Keep passwords, cookies, model keys and access tokens out of plug-ins. Highlight domain changes in release notes.

Media sources need the `stream` capability plus `network` and `player` permissions. To offer downloads, add the `download` capability and `downloads` permission. Return media descriptors from `tracks({sourceId})` and an object containing `urls` and optional `referer` from `resolveAudio({sourceId,trackId})`. Use 1 to 192 ASCII letters, digits or `._~-` for each ID. Store stable IDs and resolve temporary URLs at playback time. Only use authorized content and explain upstream restrictions to users.

On v1.0.2-beta, `downloads.add({...media, receipt:true})` returns a `state` of `QUEUED` for new work, `ACTIVE` for existing work or `SAVED` if the file is already in the library. For remote audio, `player.play({...media, receipt:true})` returns `REQUESTED` when the player accepts the request. Older hosts and calls without receipts still use a boolean. The host displays the final playback or download outcome.

The host checks candidates individually and keeps the first three distinct, authorized HTTPS addresses. Prefer mirrors of the same recording and encoding. Stop automatic retries when a provider requests verification or sign-in, or reports a rate limit.

## Updates and distribution

Keep a stable lowercase ID such as `org.example.lyrics`. Use three numeric version components, independently of the player. The API and dependency fields accept exact versions and caret ranges like `^1.0.0`. The `dependencies` object maps required IDs to version ranges. Missing, disabled or circular dependencies prevent execution.

For an update, increment the version to e.g. `1.0.1` and reimport. Review requested permissions and domains. Semplice retains the previous package and a snapshot of its private settings. Rollback keeps revoked permissions revoked. Clearing data also clears the snapshot.

Third-party authors can share unsigned JS or ZIP files alongside source, release notes and SHA-256 checksums. Users should verify the source. Reserved IDs and updates to signed plug-ins require a trusted publisher signature. Custom builds may replace the trusted public key. Keep private signing keys outside source control.

```sh
python3 sdk/pack.py sdk/template -o build/signed.zip --key "$SIGNING_KEY" --public-key "$PUBLIC_KEY"
python3 sdk/pack.py build/signed.zip --require-signature --public-key "$PUBLIC_KEY"
```

Sign with P-256 and SHA-256. In ascending archive path order, append the lowercase SHA-256 of each file, two spaces, its path and LF. Sign the UTF-8 bytes and store the DER signature as `signature.der` at the root. Exclude the signature from the signed list. The default verification key is the [publisher public key](official-plugin.pem). Passing a custom key to the CLI has no effect on the key trusted by the stock app.

[Contributing](../CONTRIBUTING.md) · [Security](../SECURITY.md) · [License](../LICENSE)
