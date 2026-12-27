package app.semplice.player.design

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.data.*
import app.semplice.player.library.PlaylistSelectionChanged
import app.semplice.player.sempliceGraph
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun CollectionTabs(model: MainViewModel, bottom: Dp, ordinary: @Composable () -> Unit) {
    val t = labels()
    var section by rememberSaveable { mutableIntStateOf(0) }
    Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp).testTag("collection-tabs")) {
        BubbleTabs(listOf(t("歌单", "Playlists"), t("智能歌单", "Smart"), t("每日推荐", "Daily mix"),
            t("保存的队列", "Queues")), section) { section = it }
    }
    when (section) {
        1 -> RuleList(model, bottom)
        2 -> DailySuggestions(model, bottom)
        3 -> SavedQueueList(model, bottom)
        else -> ordinary()
    }
}

/** Refresh at local midnight or a clock change, without polling when the player is in the background. */
@Composable
private fun collectionDate(): LocalDate {
    val context = LocalContext.current
    var date by remember { mutableStateOf(LocalDate.now()) }
    LifecycleResumeEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) { date = LocalDate.now() }
        }
        val filter = IntentFilter(Intent.ACTION_DATE_CHANGED).apply {
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        val registered = runCatching {
            ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        }.isSuccess
        date = LocalDate.now()
        onPauseOrDispose { if (registered) context.unregisterReceiver(receiver) }
    }
    return date
}

@Composable
private fun RuleList(model: MainViewModel, bottom: Dp) {
    val t = labels()
    val dao = LocalContext.current.sempliceGraph.db.features()
    val rules by remember(dao) { dao.smartRules() }.collectAsStateWithLifecycle(emptyList())
    val scope = rememberCoroutineScope()
    var edit by remember { mutableStateOf<SmartRule?>(null) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var remove by remember { mutableStateOf<SmartRule?>(null) }
    val active = rules.firstOrNull { it.id == selected }
    if (active == null) {
        LazyColumn(Modifier.fillMaxSize().testTag("smart-rules"), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, bottom + 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                PillAction({ edit = SmartRule(UUID.randomUUID().toString(), "") }, Modifier.testTag("new-rule")) {
                    ScriptText(t("新建智能歌单", "New smart playlist"))
                }
            }
            if (rules.isEmpty()) item {
                HintText(t("按收藏、语言、发行年份或收听记录筛选本地音乐。每次打开都会重新匹配。",
                    "Filter local music by favorites, language, year or listening history. Results refresh when opened."))
            }
            items(rules, key = { it.id }) { rule ->
                Row(Modifier.fillMaxWidth().glassCard().clickable { selected = rule.id }.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        ScriptText(rule.name, style = MaterialTheme.typography.subtitle1)
                        HintText(ruleDescription(rule))
                    }
                    GlyphButton(Glyph.Edit, t("编辑规则", "Edit rule"), { edit = rule })
                    SmallAction({ remove = rule }) { ScriptText(t("删除", "Delete")) }
                }
            }
        }
    } else {
        BackHandler { selected = null }
        val today = collectionDate()
        MatchedSongs(model, bottom, active.name, active to today, {
            dao.smartIds(active, today.toEpochDay()).map { it to null }
        }) {
            SmallAction({ selected = null }) { ScriptText(t("返回规则", "All rules")) }
            SmallAction({ edit = active }) { ScriptText(t("编辑", "Edit")) }
        }
    }
    edit?.let { rule ->
        RuleEditor(rule, { edit = null }) { value ->
            scope.launch {
                try { value.validate(); dao.saveRule(value); edit = null; selected = value.id }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { model.showMessage(R.string.action_failed) }
            }
        }
    }
    remove?.let { rule ->
        GlassAlert({ remove = null }, title = { ScriptText(t("删除智能歌单？", "Delete smart playlist?")) },
            text = { ScriptText(rule.name + "\n" + t("歌曲将保留在曲库中。", "Songs will remain in your library.")) },
            confirmButton = { PillAction({
                scope.launch {
                    try { dao.deleteRule(rule.id); remove = null }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { model.showMessage(R.string.action_failed) }
                }
            }) { ScriptText(t("删除", "Delete")) } },
            dismissButton = { SmallAction({ remove = null }) { ScriptText(stringResource(R.string.cancel)) } })
    }
}

@Composable
private fun HintText(value: String) {
    ScriptText(value, style = MaterialTheme.typography.body2, color = supportingColor())
}

@Composable
private fun ruleDescription(rule: SmartRule): String {
    val t = labels()
    return listOfNotNull(rule.query.ifBlank { null }, rule.artist.ifBlank { null },
        rule.language.takeIf { it.isNotEmpty() }?.let { languageLabel(it) },
        if (rule.favorites) t("收藏", "Favorites") else null,
        if (rule.minYear + rule.maxYear > 0) (rule.minYear.takeIf { it > 0 }?.toString() ?: "…") +
            " – " + (rule.maxYear.takeIf { it > 0 }?.toString() ?: "…") else null,
        if (rule.minPlays > 0) t("播放 ≥ ", "Plays ≥ ") + rule.minPlays else null,
        if (rule.recentDays > 0) t("最近 ", "Last ") + rule.recentDays + t(" 天听过", " days") else null)
        .joinToString(" · ").ifEmpty { t("所有本地歌曲", "All local tracks") }
}

@Composable
private fun RuleEditor(initial: SmartRule, close: () -> Unit, submit: (SmartRule) -> Unit) {
    val t = labels()
    var rule by remember(initial) { mutableStateOf(initial) }
    val valid = runCatching { rule.validate() }.isSuccess
    val dao = LocalContext.current.sempliceGraph.db.features()
    var count by remember { mutableStateOf<Int?>(null) }
    // Names never change the match set. Preview filters before the user names the playlist.
    val criteria = rule.copy(name = "preview")
    val today = collectionDate()
    LaunchedEffect(criteria, today) {
        count = null
        if (runCatching { criteria.validate() }.isSuccess) {
            kotlinx.coroutines.delay(250)
            try { count = dao.smartCount(criteria, today.toEpochDay()) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { count = null }
        }
    }
    @Composable fun field(name: String, value: String, cap: Int = 200, set: (String) -> Unit) {
        OutlinedTextField(value, { set(it.take(cap)) }, Modifier.fillMaxWidth(), singleLine = true, label = { ScriptText(name) })
    }
    @Composable fun RowScope.number(label: String, value: Int, max: Int, set: (Int) -> Unit) {
        OutlinedTextField(if (value == 0) "" else value.toString(), {
            if (it.isEmpty()) set(0) else it.toIntOrNull()?.takeIf { n -> n in 0..max }?.let(set)
        }, Modifier.weight(1f), singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), label = { ScriptText(label) })
    }
    GlassAlert(close, title = { ScriptText(t("智能歌单", "Smart playlist")) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            field(stringResource(R.string.playlist_name), rule.name, 100) { rule = rule.copy(name = it) }
            field(t("关键词", "Search"), rule.query) { rule = rule.copy(query = it) }
            field(t("艺人", "Artist"), rule.artist) { rule = rule.copy(artist = it) }
            LanguageField(R.string.song_language, listOf(rule.language).filter(String::isNotBlank), listOf("und"),
                "rule-language") { rule = rule.copy(language = it.firstOrNull().orEmpty()) }
            if (rule.language.isNotBlank()) SmallAction({ rule = rule.copy(language = "") }) {
                ScriptText(stringResource(R.string.language_clear))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                number(t("起始年份", "From year"), rule.minYear, 9999) { rule = rule.copy(minYear = it) }
                number(t("截止年份", "To year"), rule.maxYear, 9999) { rule = rule.copy(maxYear = it) }
            }
            if (rule.maxYear > 0 && rule.minYear > rule.maxYear)
                ScriptText(t("截止年份应不早于起始年份。", "End year must follow start year."), color = MaterialTheme.colors.error)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                number(t("最低播放次数", "Min plays"), rule.minPlays, 1_000_000) { rule = rule.copy(minPlays = it) }
                number(t("近几天听过", "Heard in days"), rule.recentDays, 3650) { rule = rule.copy(recentDays = it) }
            }
            SwitchRow(t("只看收藏", "Favorites only"), null, rule.favorites, true, "rule-starred") {
                rule = rule.copy(favorites = it)
            }
            HintText(t("所有条件同时满足，留空表示不限。", "All conditions apply. Leave blank for any value."))
            count?.let { HintText(t("当前匹配 ", "Matches now · ") + it) }
        }
    }, confirmButton = { PillAction({ submit(rule.copy(name = rule.name.trim())) }, enabled = valid) {
        ScriptText(stringResource(R.string.save))
    } }, dismissButton = { SmallAction(close) { ScriptText(stringResource(R.string.cancel)) } })
}

@Composable
private fun DailySuggestions(model: MainViewModel, bottom: Dp) {
    val t = labels()
    val graph = LocalContext.current.sempliceGraph
    val options by graph.insights.options.collectAsStateWithLifecycle()
    val settings by model.settings.collectAsStateWithLifecycle()
    val plugins by model.scripts.store.installed.collectAsStateWithLifecycle()
    val history = settings.recordHistory && DiscoverModule.STATS !in settings.disabledModules &&
        plugins.any { it.manifest.id == "listening-statistics" && it.readyToRun && "statistics" in it.permissions }
    val scope = rememberCoroutineScope()
    fun change(enabled: Boolean) {
        scope.launch {
            try { graph.insights.dailyMix(enabled) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { model.showMessage(R.string.action_failed) }
        }
    }
    val title = t("每日推荐", "Daily mix")
    if (!options.dailyMix) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ScriptText(title, style = MaterialTheme.typography.h6)
            HintText(t("仅在本机从本地歌曲中挑选，参考收藏和已授权的近 90 天收听记录。推荐每天更新，可随时关闭并清除。",
                "Picks from your local music, favorites and permitted listening activity over the last 90 days. Updates daily. You can disable and clear it anytime."))
            PillAction({ change(true) }, Modifier.testTag("mix-enable")) { ScriptText(t("开启每日推荐", "Enable daily mix")) }
        }
        return
    }
    val today = collectionDate()
    MatchedSongs(model, bottom, "$title · $today", today to history, { refresh ->
        graph.insights.suggestions(history, today, refresh).map { it.id to it.reason }
    }) {
        SmallAction({ change(false) }, Modifier.testTag("mix-disable")) { ScriptText(t("关闭并清除", "Disable and clear")) }
    }
}

private class MatchedResult(val rows: List<Pair<String, MixReason?>>) {
    val ids = rows.map { it.first }
}

@Composable
private fun MatchedSongs(model: MainViewModel, bottom: Dp, title: String, key: Any,
    find: suspend (Boolean) -> List<Pair<String, MixReason?>>, controls: @Composable RowScope.() -> Unit) {
    val t = labels()
    var result by remember(key) { mutableStateOf<MatchedResult?>(null) }
    val songs = result?.rows
    val ids = result?.ids.orEmpty()
    var error by remember(key) { mutableStateOf(false) }
    var refresh by remember(key) { mutableIntStateOf(0) }
    // Never apply the name in an open dialog to a different day, rule or permission set.
    var save by remember(key, result) { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(key, refresh) {
        error = false
        try { result = withContext(Dispatchers.Default) { MatchedResult(find(refresh > 0)) } }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { error = true }
    }
    LazyColumn(Modifier.fillMaxSize().testTag("matched-songs"), contentPadding = PaddingValues(16.dp, 6.dp, 16.dp, bottom + 16.dp)) {
        item {
            ScriptText(title + (songs?.let { " · " + it.size } ?: ""), style = MaterialTheme.typography.h6)
            Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                controls()
                if (ids.isNotEmpty()) {
                    PillAction({
                        scope.launch {
                            try {
                                val track = model.library.track(ids.first())?.takeIf { it.available }
                                if (track != null) model.playFromIds(track, ids) else refresh++
                            } catch (e: CancellationException) { throw e }
                            catch (_: Exception) { model.showMessage(R.string.failed_playback) }
                        }
                    }) { ScriptText(t("全部播放", "Play all")) }
                    SmallAction({ save = true }, enabled = !saving) { ScriptText(t("另存为歌单", "Save as playlist")) }
                }
                SmallAction({ refresh++ }) { ScriptText(t("刷新", "Refresh")) }
            }
            when {
                saving || songs == null && !error -> LinearProgressIndicator(Modifier.fillMaxWidth())
                error -> ScriptText(stringResource(R.string.action_failed), color = MaterialTheme.colors.error)
                ids.isEmpty() -> HintText(t("暂无匹配歌曲。可以导入音乐或调整筛选条件。", "No matches. Add music or edit the filters."))
            }
        }
        items(songs.orEmpty(), key = { it.first }) { (id, why) ->
            val track by remember(id) { model.library.observeTrack(id) }.collectAsStateWithLifecycle(null)
            val item = track?.takeIf { it.available }
            Row(Modifier.fillMaxWidth().clickable(enabled = item != null) {
                item?.let { model.playFromIds(it, ids) }
            }.heightIn(min = 64.dp).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Artwork(item, model.covers, 46.dp)
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    ScriptText(item?.title.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val reason = when (why) {
                        MixReason.ARTIST -> t("熟悉的艺人", "Familiar artist")
                        MixReason.FAVORITE -> t("来自收藏", "Favorite")
                        MixReason.DISCOVER -> t("曲库探索", "Discover")
                        MixReason.RETURN -> t("再次聆听", "Listen again")
                        null -> null
                    }
                    HintText(listOfNotNull(item?.artist, reason).filter(String::isNotBlank).joinToString(" · "))
                }
            }
        }
    }
    if (save) InputDialog(t("另存为歌单", "Save as playlist"), stringResource(R.string.playlist_name), stringResource(R.string.save),
        initial = title.take(80), onClose = { save = false }) { name ->
        save = false
        if (saving) return@InputDialog
        saving = true
        scope.launch {
            try {
                model.createMatchedPlaylist(name, ids)
                model.showMessage(R.string.done)
            } catch (e: CancellationException) { throw e }
            catch (_: PlaylistSelectionChanged) {
                model.showText(t("歌曲已变化，未创建歌单。请核对刷新后的列表。",
                    "Songs changed. No playlist was saved. Review the refreshed list."))
                refresh++
            }
            catch (_: Exception) { model.showMessage(R.string.action_failed) }
            finally { saving = false }
        }
    }
}
