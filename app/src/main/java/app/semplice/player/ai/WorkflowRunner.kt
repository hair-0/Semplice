package app.semplice.player.ai

import android.app.Application
import android.net.Uri
import android.system.Os
import app.semplice.player.MainViewModel
import app.semplice.player.MetadataResult
import app.semplice.player.R
import app.semplice.player.data.*
import app.semplice.player.library.*
import app.semplice.player.playback.*
import app.semplice.player.plugins.LyricsRateLimit
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.Json

internal typealias WorkflowAuthorization = suspend (MetadataResult) -> MainViewModel.WriteGrant?

/** The activity owns permission prompts. Work itself belongs to the ViewModel and survives navigation. */
internal class WorkflowRunner(
    private val model: MainViewModel, private val db: SempliceDatabase, private val settings: SettingsRepository,
    private val scope: CoroutineScope,
    private val tools: AiLibraryTools = model.aiTools,
    private val searchLyrics: suspend (Track) -> MatchedLyrics? = model::findTrackLyricMatch,
    private val transcribe: (suspend (Track) -> List<LyricLine>)? = null,
) {
    private val dao = db.workflows()
    val batch = dao.batch()
    val items = dao.items()
    val preferences = settings.workflowPreferences
    private val active = MutableStateFlow(false)
    val running = active.asStateFlow()
    private var proceed = false
    private var foreground = false
    var authorize: WorkflowAuthorization? = null

    fun visible(value: Boolean) { foreground = value; if (!value) pause() }
    fun pause() { proceed = false }
    fun preferences(change: (WorkflowPreferences) -> WorkflowPreferences) {
        scope.launch { settings.editWorkflow(change) }
    }
    suspend fun draft(id: String) = dao.draft(id)

    private fun command(task: suspend () -> Unit) {
        if (active.value) return
        active.value = true
        scope.launch {
            try { task() } catch (e: CancellationException) { throw e }
            catch (_: Exception) { model.showMessage(R.string.action_failed) }
            finally { active.value = false }
        }
    }

    fun start(recipe: WorkflowRecipe, ids: List<String>, consent: Boolean) = command {
        require(recipe.available(model.aiEnabled.value, settings.settings.first().lyricsEnabled) && (!recipe.needsAudio || consent))
        val tracks = ids.distinct().chunked(500).flatMap { chunk ->
            val found = model.library.availableByIds(chunk)
            chunk.mapNotNull(found::get)
        }
        dao.start(WorkflowBatch(recipe = Json.encodeToString(recipe.copy(runId = java.util.UUID.randomUUID().toString(), translationDestination = null, promptSnapshot = tools.profiles.prompts.snapshot().values)), audioConsent = consent),
            tracks.mapIndexed { i, track -> WorkflowItem(track.id, i, track.title) })
        proceed = true
        work()
    }
    fun resume() = command { proceed = true; work() }
    fun discard() = command { dao.clear() }
    fun skip(id: String) = command {
        val item = dao.item(id) ?: return@command
        if (item.stage in setOf("REVIEW", "PROBLEM")) dao.finish(item.copy(stage = "SKIPPED", inFlight = null))
        proceed = true
        work()
    }
    fun retry(id: String, translationDestination: String? = null, useExistingOnly: Boolean = false) = command {
        val row = dao.item(id) ?: return@command
        if (row.stage != "PROBLEM") return@command
        if (translationDestination != null || useExistingOnly) {
            val batch = dao.current() ?: return@command
            val recipe = Json.decodeFromString<WorkflowRecipe>(batch.recipe)
            require(recipe.needsTranslation && recipe.steps.getOrNull(row.step) == WorkflowStep.LANGUAGE)
            if (translationDestination != null) {
                val profile = tools.profiles.activeInfo()
                require(profile.configured && profile.translationDestination == translationDestination)
            }
            // Never persist authorization in the recipe. This invocation is scoped to this step of this song.
            proceed = true
            guarded(row) {
                prepare(row.copy(stage = "PENDING", inFlight = null, message = ""), recipe, batch.audioConsent,
                    translationDestination, useExistingOnly)
            }
            work()
            return@command
        }
        val saved = dao.draft(id)
        if (saved != null && (row.message == "CHANGED" || row.inFlight?.startsWith("SAVE/") == true)) {
            // Keep completed model results. Reconcile only outstanding proposals against the file as it is now.
            val live = snapshot(track(id))
            val allowed = (saved.approved ?: saved.fields()) - appliedFields(row)
            val proposed = saved.acceptedTags(allowed)
            val rebased = saved.copy(before = live, expected = null, approved = null, needsReview = true,
                tags = TrackTags(if (DraftField.TITLE in allowed) proposed.title else live.tags.title,
                    if (DraftField.ARTIST in allowed) proposed.artist else live.tags.artist,
                    if (DraftField.ALBUM in allowed) proposed.album else live.tags.album),
                year = if (DraftField.YEAR in allowed) saved.year else live.year,
                number = if (DraftField.NUMBER in allowed) saved.number else live.number,
                lines = if (DraftField.LYRICS in allowed) saved.lines else live.lines,
                cover = saved.cover.takeIf { DraftField.COVER in allowed && !live.cover },
                language = saved.language.takeIf { DraftField.LANGUAGE in allowed })
            val clean = row.copy(stage = "REVIEW", inFlight = null, message = "", applied = "")
            if (rebased.fields().isEmpty()) dao.finish(clean.copy(stage = "DONE"))
            else dao.checkpoint(clean, rebased)
        } else dao.update(row.copy(stage = "PENDING", inFlight = null, message = ""))
        proceed = true
        work()
    }
    fun approve(id: String, fields: Set<DraftField>) = command {
        val row = dao.item(id) ?: return@command
        if (row.stage != "REVIEW") return@command
        val draft = dao.draft(id) ?: return@command
        proceed = true
        guarded(row) { commit(row, draft, fields) }
        work()
    }

    private suspend fun work() {
        val batch = dao.current() ?: return
        val recipe = Json.decodeFromString<WorkflowRecipe>(batch.recipe)
        while (proceed && foreground && recipe.available(model.aiEnabled.value, settings.settings.first().lyricsEnabled)) {
            val row = (if (recipe.manual) dao.nextManual() else dao.next()) ?: return
            if (row.stage == "REVIEW" || row.stage == "PROBLEM") return
            if (row.inFlight != null) {
                dao.update(row.copy(stage = "PROBLEM", message = "INTERRUPTED"))
                if (recipe.manual) return
                continue
            }
            guarded(row) {
                if (row.stage == "COMMITTING") {
                    val draft = requireNotNull(dao.draft(row.trackId))
                    commit(row, draft, requireNotNull(draft.approved))
                } else prepare(row, recipe, batch.audioConsent)
            }
        }
    }

    private suspend fun guarded(row: WorkflowItem, action: suspend () -> Unit) {
        try { action() }
        catch (cancel: CancellationException) { throw cancel }
        catch (error: Exception) {
            val current = dao.item(row.trackId) ?: return
            val message = when (error) {
                is AiFailure -> error.issue.name
                is SecurityException -> "PERMISSION"
                is android.database.sqlite.SQLiteFullException -> "STORAGE"
                is TagWriteException -> when (error.failure) {
                    TagWriteFailure.FILE_CHANGED, TagWriteFailure.WRONG_FILE -> "CHANGED"
                    else -> "STORAGE"
                }
                is java.io.FileNotFoundException -> "FILE_MISSING"
                is LyricsChanged -> AiIssue.CHANGED.name
                is LyricsRateLimit -> AiIssue.RATE_LIMIT.name
                else -> AiIssue.NETWORK.name
            }
            dao.update(current.copy(stage = "PROBLEM", message = message))
            if (message in setOf("RATE_LIMIT", "AUTHENTICATION", "CONFIGURATION", "AUDIO_CONFIGURATION")) pause()
        }
    }

    private suspend fun track(id: String) = model.library.track(id)?.takeIf { it.available } ?: throw AiFailure(AiIssue.CHANGED)

    private suspend fun snapshot(track: Track): WorkflowSnapshot {
        val app = model.getApplication<Application>()
        val stamp = withContext(Dispatchers.IO) {
            try {
                app.contentResolver.openFileDescriptor(Uri.parse(track.uri), "r")?.use {
                    val st = Os.fstat(it.fileDescriptor)
                    "${st.st_size}/${st.st_mtim.tv_sec}/${st.st_mtim.tv_nsec}/${st.st_ino}"
                }
            } catch (_: Exception) { null }
        } ?: "${track.size}/${track.dateModified}"
        val details = db.organizing().recordingDetailsNow(track.id)
        val document = model.library.grantedTreeDocument(track.id)
        return WorkflowSnapshot(track.tags(), track.uri, track.durationMs, stamp,
            model.lyrics.load(track.id, document).lines,
            model.covers.hasOverride(track.id) || model.covers.load(track, 96) != null, details?.releaseYear, details?.trackNumber,
            db.library().overrideFor(track.id) != null, model.languages.own(track.id), model.lyrics.sidecarStamp(document))
    }

    private suspend fun prepare(row: WorkflowItem, recipe: WorkflowRecipe, consent: Boolean,
        confirmedDestination: String? = null, useExistingOnly: Boolean = false) {
        val snapshot = recipe.promptSnapshot?.let(::PromptSnapshot) ?: tools.profiles.prompts.snapshot()
        withContext(snapshot) { prepareStep(row, recipe, consent, confirmedDestination, useExistingOnly) }
    }

    private suspend fun prepareStep(row: WorkflowItem, recipe: WorkflowRecipe, consent: Boolean,
        confirmedDestination: String?, useExistingOnly: Boolean) {
        val original = track(row.trackId)
        val draft = dao.draft(row.trackId) ?: SongDraft(snapshot(original)).also { dao.checkpoint(row, it) }
        if (row.step < recipe.steps.size) {
            val step = recipe.steps[row.step]
            val next = row.copy(inFlight = step.name)
            dao.update(next)
            val staged = original.withTags(draft.tags)
            val updated = if (step == WorkflowStep.LANGUAGE && recipe.needsTranslation) {
                val mode = recipe.language
                val lang = mode.target
                val choice = if (lang == TextLanguage.CHINESE && draft.pendingTranslations == null &&
                    !isSource(lang, sourceLyricsTag(draft.lines))) {
                    val existing = model.languages.equivalents(original.id, draft.tags.title, draft.lines, lang, rememberAlignment = false)
                    if (draft.lines.indices.any { draft.lines[it].text.isNotBlank() && existing[it].isBlank() })
                        model.publishedLyrics(original.id, draft.tags.title, draft.lines, staged).verifiedFill(existing)
                    else null
                } else null
                val published = draft.pendingTranslations ?: choice?.lines ?: emptyList()
                val source = draft.translationOrigin ?: choice?.references?.keys?.joinToString("+")
                val pending = draft.copy(pendingTranslations = published, translationOrigin = source)
                // The decision can survive process death. Never repeat the lookup or store a grant.
                if (pending != draft) dao.checkpoint(next, pending)
                if (!foreground || !proceed) {
                    dao.update(row.copy(stage = "PENDING", inFlight = null))
                    return
                }
                val translated = tools.translateForBatch(model.languages, original.id, draft.tags.title, draft.lines, lang,
                    confirmedDestination, published, !mode.mode.bilingual, useExistingOnly)
                if (useExistingOnly && translated.drop(1).all(String::isBlank)) {
                    draft.copy(notes = draft.notes + step, pendingTranslations = null)
                } else pending.copy(language = mode, translated = translated, translationTitle = draft.tags.title,
                    translationLines = draft.lines, pendingTranslations = null, needsReview = draft.needsReview ||
                        draft.before.languageMode != null || model.languages.available(original.id, draft.tags.title, lang))
            } else runStep(step, recipe, consent, staged, draft)
            dao.checkpoint(row.copy(step = row.step + 1, message = ""), updated)
            return
        }
        val fields = draft.fields()
        if (fields.isEmpty()) {
            dao.finish(row.copy(stage = "DONE", message = if (draft.notes.isEmpty()) "UNCHANGED" else "MISSING/" + draft.notes.joinToString(",") { it.name }))
        } else if (recipe.manual || draft.needsReview || draft.compatible(fields) != fields) {
            dao.update(row.copy(stage = "REVIEW"))
        } else commit(row, draft, fields)
    }

    private suspend fun runStep(step: WorkflowStep, recipe: WorkflowRecipe, consent: Boolean, track: Track, d: SongDraft): SongDraft {
        fun missing() = d.copy(notes = d.notes + step)
        suspend fun transcript(): List<LyricLine> {
            require(consent && recipe.needsAudio)
            return d.heard ?: transcribe?.invoke(track) ?: model.transcribeTrack(track, recipe.speechDestination.orEmpty())
        }
        return when (step) {
            WorkflowStep.METADATA, WorkflowStep.COVER -> {
                if (step == WorkflowStep.COVER && d.before.cover) return d
                val task = if (step == WorkflowStep.METADATA) AiTask.METADATA else AiTask.COVER
                val choices = tools.choices(track, task, tools.profiles.active())
                val exact = reliableMatch(track, choices)
                val candidate = exact ?: choices.firstOrNull { recordingScore(track, it) > 0 } ?: return missing()
                val review = d.needsReview || exact == null
                when (val candidateChange = candidate.change) {
                    is AiChange.Metadata -> d.copy(tags = candidateChange.tags, year = candidateChange.releaseYear ?: d.year,
                        number = candidateChange.trackNumber ?: d.number, source = candidate.source,
                        needsReview = review || d.before.protectedTags)
                    is AiChange.Cover -> d.copy(cover = candidateChange.release, coverSource = candidate.source, coverIdentity = d.tags, needsReview = review)
                    else -> missing()
                }
            }
            WorkflowStep.ONLINE_LYRICS -> if (d.lines.isNotEmpty()) d else model.directLyricMatch(track)?.let {
                d.copy(lines = it.lines, lyricIdentity = d.tags, needsReview = d.needsReview || !it.verified)
            } ?: missing()
            WorkflowStep.SEARCH -> if (d.lines.isNotEmpty()) d else searchLyrics(track)?.let {
                d.copy(lines = it.lines, lyricIdentity = d.tags, needsReview = d.needsReview || !it.verified)
            } ?: missing()
            WorkflowStep.TRANSCRIBE -> if (d.lines.isNotEmpty()) d else {
                val heard = transcript()
                if (heard.isEmpty()) missing() else d.copy(lines = heard, heard = heard)
            }
            WorkflowStep.FORMAT -> if (d.lines.isEmpty()) missing() else d.copy(lines = tools.format(d.lines),
                needsReview = d.needsReview || d.before.lines.isNotEmpty())
            WorkflowStep.ALIGN -> if (d.lines.isEmpty()) missing() else if (d.lines.none { it.timeMs == null }) d else {
                val heard = transcript()
                val aligned = alignToRecording(d.lines, heard)
                d.copy(lines = aligned, heard = heard, needsReview = d.needsReview || d.before.lines.isNotEmpty(),
                    notes = if (aligned == d.lines) d.notes + step else d.notes)
            }
            WorkflowStep.LANGUAGE -> {
                check(recipe.language.target == TextLanguage.ORIGINAL)
                d.copy(language = recipe.language, needsReview = d.needsReview || d.before.languageMode != null)
            }
        }
    }

    private fun appliedFields(row: WorkflowItem) = row.applied.split(',').mapNotNull { name ->
        DraftField.entries.find { it.name == name.trim() }
    }.toSet()

    private suspend fun commit(row: WorkflowItem, draft: SongDraft, requested: Set<DraftField>) {
        val allowed = draft.compatible(requested.intersect(draft.fields()))
        if (allowed.isEmpty()) { dao.finish(row.copy(stage = "SKIPPED")); return }
        var expected = draft.expected ?: draft.before
        var current = row.copy(stage = "COMMITTING", inFlight = null)
        var localOnly = draft.localOnly
        dao.checkpoint(current, draft.copy(approved = allowed, expected = expected))
        val granted: WorkflowAuthorization = { request ->
            if (!foreground) throw AiFailure(AiIssue.CHANGED)
            authorize?.invoke(request)
        }
        val tags = draft.acceptedTags(allowed)
        val metaFields = setOf(DraftField.TITLE, DraftField.ARTIST, DraftField.ALBUM, DraftField.YEAR, DraftField.NUMBER)
        val groups = listOf(metaFields, setOf(DraftField.LYRICS), setOf(DraftField.COVER), setOf(DraftField.LANGUAGE))
        for (group in groups) {
            val fields = group.intersect(allowed) - appliedFields(current)
            if (fields.isEmpty()) continue
            if (!proceed || !foreground) return
            val recipe = dao.current()?.let { Json.decodeFromString<WorkflowRecipe>(it.recipe) } ?: return
            if (!recipe.available(model.aiEnabled.value, settings.settings.first().lyricsEnabled)) throw AiFailure(AiIssue.DISABLED)
            val track = track(row.trackId)
            val validate: suspend () -> Unit = {
                if (snapshot(track(row.trackId)) != expected) throw AiFailure(AiIssue.CHANGED)
            }
            validate()
            current = current.copy(inFlight = "SAVE/" + fields.joinToString { it.name })
            dao.update(current)
            val write = !recipe.assistant && settings.settings.first().writeFileTags
            withContext(EditBatch(recipe.runId ?: recipe.id)) {
                when {
                    group == metaFields -> {
                        val change = AiChange.Metadata(tags, if (DraftField.YEAR in fields) draft.year else null,
                            if (DraftField.NUMBER in fields) draft.number else null)
                        val candidate = MusicCandidate(tags, track.durationMs, draft.source, change)
                        val textFields = fields.intersect(setOf(DraftField.TITLE, DraftField.ARTIST, DraftField.ALBUM)).map { it.name }.toSet()
                        if (model.applyAiChange(track, candidate, write, granted, tools::cover, textFields, validate) == MainViewModel.AiApplied.LOCAL_ONLY) localOnly = true
                    }
                    DraftField.COVER in fields -> {
                        val candidate = MusicCandidate(tags, track.durationMs, draft.cover.orEmpty(), AiChange.Cover(requireNotNull(draft.cover)))
                        if (model.applyAiChange(track, candidate, write, granted, tools::cover, validate = validate) == MainViewModel.AiApplied.LOCAL_ONLY) localOnly = true
                    }
                    DraftField.LYRICS in fields -> if (!model.saveTrackDraft(row.trackId, draft.lines, LyricBaseline(expected.lines, expected.sidecarStamp),
                        localOnly = recipe.assistant)) localOnly = true
                    DraftField.LANGUAGE in fields -> model.changeJournal.record(track.id, tags.title, "LANGUAGE", draft.translationOrigin ?: "AI") {
                        val language = requireNotNull(draft.language)
                        draft.translated?.let { model.languages.save(track.id, tags.title, expected.lines, language.target, it,
                            origin = draft.translationOrigin ?: "AI") }
                        model.languages.choose(track.id, language.mode)
                    }
                }
            }
            val after = snapshot(track(row.trackId))
            expected = when {
                group == metaFields -> expected.copy(tags = tags, year = after.year, number = after.number,
                    fileStamp = after.fileStamp, protectedTags = after.protectedTags)
                DraftField.LYRICS in fields -> expected.copy(lines = draft.lines, sidecarStamp = after.sidecarStamp)
                DraftField.COVER in fields -> expected.copy(cover = true, fileStamp = after.fileStamp, protectedTags = after.protectedTags)
                else -> expected.copy(languageMode = draft.language?.mode)
            }
            val applied = appliedFields(current) + fields
            current = current.copy(applied = applied.joinToString(",") { it.name }, inFlight = null)
            dao.checkpoint(current, draft.copy(approved = allowed, expected = expected, localOnly = localOnly))
        }
        dao.finish(current.copy(stage = "DONE", inFlight = null, message = when {
            localOnly -> "LOCAL_ONLY"
            draft.notes.isNotEmpty() -> "MISSING/" + draft.notes.joinToString(",") { it.name }
            else -> ""
        }))
    }
}
