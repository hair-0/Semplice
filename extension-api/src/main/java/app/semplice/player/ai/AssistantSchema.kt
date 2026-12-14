package app.semplice.player.ai

internal const val REQUEST_CONTRACT = """Return only a JSON object with these fields, omitting defaults.
action: LOOKUP | PLAYLIST | WORKFLOW. query: literal artist, title or album substring (optional).
favorites: boolean, language: song language code like ja or en (optional).
missing: COVER | METADATA | LYRICS | CHINESE. Only use for missing items (optional).
For songs missing Chinese translations set missing to CHINESE. Never use it for general language changes.
recentDays: 1 to 365 ranked by local listening time, limit: 1 to 5000 (optional).
playlist: 1-80 character name for a NEW ordinary playlist.
steps: array of METADATA, SEARCH, FORMAT, LANGUAGE, COVER, ONLINE_LYRICS (only for WORKFLOW).
target: BILINGUAL for adding Chinese translations, or SIMPLIFIED, TRADITIONAL, CHINESE, JAPANESE, ENGLISH, KOREAN.
For missing Chinese translations choose LANGUAGE and BILINGUAL. Never include tools, commands or deletion.
For unsupported requests return {}."""
