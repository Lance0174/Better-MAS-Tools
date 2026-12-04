package io.github.lance0174.bmat

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal fun playedGames(ui: NativeUi): List<BmatGame> {
    val bound = ui.activities.value.orEmpty().mapNotNull { gameFor(it.optString("game"))?.key }.toSet()
    return bmatGames.filter { it.key in bound }
}

internal data class BmatGame(val key: String, val title: String, val short: String, val art: String?, val gacha: String = key)

internal val bmatGames = listOf(
    BmatGame("arknights", "明日方舟", "明日方舟", "arknights"),
    BmatGame("endfield", "明日方舟：终末地", "终末地", "endfield"),
    BmatGame("genshin", "原神", "原神", "genshin"),
    BmatGame("starrail", "崩坏：星穹铁道", "星穹铁道", "star-rail"),
    BmatGame("zenless", "绝区零", "绝区零", "zenless", "zzz"),
    BmatGame("wutheringwaves", "鸣潮", "鸣潮", null, "wuthering"),
)

internal fun gameFor(value: String) = bmatGames.firstOrNull { value in listOf(it.key, it.title, it.short) }
private fun date(value: String): LocalDate? = runCatching { LocalDate.parse(value.take(10)) }.getOrNull()
private val monthDay = DateTimeFormatter.ofPattern("M月d日", Locale.SIMPLIFIED_CHINESE)

private data class Event(val game: String, val title: String, val subtitle: String, val startsAt: String, val endsAt: String,
    val banner: String, val versionArt: String, val category: String, val status: String) {
    val start = date(startsAt)
    val end = date(endsAt)
    val artwork get() = gameFor(game)?.art
    fun includes(day: LocalDate) = start != null && day >= start && (end == null || day <= end)
    fun caption() = listOfNotNull(start?.format(monthDay), end?.format(monthDay)).distinct().joinToString(" – ")
}

private fun calendarEvents(groups: List<JSONObject>) = groups.flatMap { group ->
    group.array("activities").map { item ->
        Event(group.optString("game"), item.optString("title"), item.optString("subtitle"), item.optString("startsAt"),
            item.optString("endsAt"), item.optString("banner"), group.optString("cover"),
            item.optString("kind"), item.optString("status"))
    }
}.filter { it.title.isNotBlank() }

private fun noteGroups(ui: NativeUi): Map<BmatGame, List<JSONObject>> {
    val snapshots = ui.activities.value.orEmpty().groupBy { gameFor(it.optString("game")) }
    val games = ui.noteOrder.mapNotNull(::gameFor) + bmatGames
    return games.distinct().filter { !snapshots[it].isNullOrEmpty() }.associateWith { snapshots.getValue(it) }
}

private fun noteKey(snapshot: JSONObject) = listOf("accountUid", "platform", "game", "roleUid", "server")
    .joinToString("|") { snapshot.optString(it) }

private fun selectedNote(ui: NativeUi, game: BmatGame, snapshots: List<JSONObject>): JSONObject? =
    snapshots.firstOrNull { noteKey(it) == ui.noteSelections[game.key] } ?: snapshots.firstOrNull()

@Composable
private fun NoteAccountChip(name: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Row(modifier.clip(shape)
        .background(MiuixTheme.colorScheme.onSurface.copy(alpha = 0.055f))
        .clickable(role = Role.Button, onClick = onClick)
        .height(28.dp)
        .padding(start = 11.dp, end = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(name, Modifier.widthIn(max = 124.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = MiuixTheme.textStyles.body2.copy(fontSize = 13.sp),
            fontWeight = FontWeight.Medium,
            color = MiuixTheme.colorScheme.onSurface.copy(alpha = 0.86f))
        ChevronDown(Modifier.size(9.dp), MiuixTheme.colorScheme.onSurfaceSecondary.copy(alpha = 0.55f))
    }
}

@Composable
internal fun HomeScreen(ui: NativeUi) {
    val activityEnabled = ui.settings.optBoolean("ActivityEnabled", true)
    LaunchedEffect(ui, activityEnabled) {
        launch { if (ui.calendar.value == null) ui.loadCalendar() }
        // 便笺是慢接口：放进应用级作用域，离开首页后仍继续拉取并写入缓存，
        // 避免用户切到其他页面时请求被取消、回来又从零开始。
        if (activityEnabled && ui.activities.value == null) ui.scope.launch { ui.loadActivities() }
        launch { while (true) { ui.loadSign(); delay(10_000) } }
    }
    val groups = ui.calendar.value.orEmpty()
    val playedKeys = playedGames(ui).map { it.key }.toSet()
    val eventGroups = groups.filter {
        val key = gameFor(it.optString("game"))?.key ?: it.optString("game")
        (playedKeys.isEmpty() || key in playedKeys) && key !in ui.notesHidden
    }.ifEmpty { groups }
    val events = remember(eventGroups) { calendarEvents(eventGroups) }
    val today = LocalDate.now(chinaZone)
    val ongoing = events.filter { it.start != null && !it.start!!.isAfter(today) && (it.end == null || !it.end!!.isBefore(today)) }
        .sortedBy { it.end ?: LocalDate.MAX }
    val upcoming = events.filter { it.start?.isAfter(today) == true }.sortedBy { it.start }
    val recent = (ongoing + upcoming).take(5)
    val notes = noteGroups(ui)
    val notesShown = notes.filterKeys { it.key !in ui.notesHidden }.ifEmpty { notes }
    var choosing by remember { mutableStateOf<BmatGame?>(null) }
    var event by remember { mutableStateOf<Event?>(null) }
    BmatPage {
        val carousel = groups.filter { it.array("activities").isNotEmpty() }.let { list -> val played = notes.keys.map { it.key }.toSet(); if (played.isEmpty()) list else list.filter { (gameFor(it.optString("game"))?.key ?: it.optString("game")) in played } }.ifEmpty { groups.filter { it.array("activities").isNotEmpty() } }
        HomeCarousel(ui, carousel, events)
        LoadInfo(ui.calendar, retry = { ui.scope.launch { ui.loadCalendar() } })
        SignSummary(ui.sign.value) { ui.open(Page.Sign) }
        if (activityEnabled) {
            Section(stringResource(R.string.app_notes)) { FlatAction(R.string.notes_more) { ui.open(Page.Notes) } }
            if (ui.activities.value == null) {
                LoadInfo(ui.activities, retry = { ui.scope.launch { ui.loadActivities(true) } })
            }
            if (notesShown.isEmpty() && !ui.activities.loading && ui.activities.error == null) Panel {
                Preference(stringResource(R.string.notes_empty), stringResource(R.string.app_accounts)) { ui.open(Page.Accounts) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                notesShown.entries.take(2).forEach { (game, snapshots) ->
                    val snapshot = selectedNote(ui, game, snapshots) ?: return@forEach
                    Panel(Modifier.weight(1f)) {
                        NoteImage(ui, game, compact = true) { ui.noteGame = game.key; ui.open(Page.Notes) }
                        NoteAccountChip(noteAccount(snapshot), Modifier.padding(start = 10.dp, top = 9.dp, bottom = 3.dp)) { choosing = game }
                        Column(Modifier.padding(start = 10.dp, end = 10.dp, bottom = 11.dp)) {
                            snapshot.array("resources").firstOrNull { it.optInt("target") > 0 }?.let { resource ->
                                Hint(resource.optString("name"))
                                Text("${resource.optInt("current")} / ${resource.optInt("target")}", fontWeight = FontWeight.SemiBold)
                                LinearProgressIndicator((resource.optInt("current").toFloat() / resource.optInt("target")).coerceIn(0f, 1f), Modifier.fillMaxWidth())
                                if (resource.optString("status").isNotBlank()) Hint(resource.optString("status"))
                            }
                            if (snapshot.optString("reason").isNotBlank()) Hint(snapshot.optString("reason"))
                        }
                    }
                }
            }
        }
        if (recent.isNotEmpty()) {
            Section(stringResource(R.string.upcoming_events)) { FlatAction(R.string.calendar_more) { ui.open(Page.Calendar) } }
            recent.forEach { item -> EventRow(ui, item) { event = item } }
        }
    }
    choosing?.let { game ->
        NoteAccounts(notes[game].orEmpty(), { choosing = null }) { snapshot ->
            ui.noteSelections[game.key] = noteKey(snapshot)
            choosing = null
        }
    }
    event?.let { item -> EventSheet(ui, item) { event = null } }
}

@Composable
private fun HomeCarousel(ui: NativeUi, groups: List<JSONObject>, events: List<Event>) {
    val shown = groups.filter { item ->
        val key = gameFor(item.optString("game"))?.key ?: item.optString("game")
        key !in ui.notesHidden
    }.ifEmpty { groups }
    var position by remember(shown) { mutableIntStateOf(0) }
    var playing by remember { mutableStateOf(true) }
    LaunchedEffect(shown, playing) {
        if (playing && shown.size > 1) while (true) { delay(7_500); position = (position + 1) % shown.size }
    }
    val group = shown.getOrNull(position)
    val game = group?.optString("game").orEmpty()
    val cover = group?.optString("cover").orEmpty()
    val banner = events.firstOrNull { it.game == game && it.banner.isNotBlank() }?.banner.orEmpty()
    val caption = group?.optString("versionName")?.ifBlank { group.optString("name") }.orEmpty()
        .ifBlank { stringResource(if (ui.calendar.loading) R.string.loading else R.string.calendar_empty) }
    Panel {
        Box(Modifier.fillMaxWidth().height(178.dp)) {
            Artwork(ui.engine, gameFor(game)?.art ?: if (group == null) "arknights" else null,
                Modifier.matchParentSize(), cover, banner)
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                listOf(Color(0x120B1529), Color(0x7A0B1529), Color(0xE60B1529)))))
            Column(Modifier.fillMaxSize().padding(12.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    if (shown.size > 1) CarouselToggle(playing) { playing = !playing }
                }
                Spacer(Modifier.weight(1f))
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text(caption, Modifier.padding(start = 5.dp),
                        color = Color.White, style = MiuixTheme.textStyles.title3, fontWeight = FontWeight.SemiBold)
                    if (shown.size > 1) {
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            shown.forEachIndexed { index, item ->
                                val label = gameFor(item.optString("game"))?.short ?: item.optString("name")
                                val active = index == position
                                Text(label, Modifier.clip(RoundedCornerShape(50))
                                    .background(if (active) Color.Black.copy(alpha = 0.68f) else Color.Black.copy(alpha = 0.42f))
                                    .border(if (active) 0.9.dp else 0.7.dp,
                                        Color.White.copy(alpha = if (active) 0.62f else 0.26f), RoundedCornerShape(50))
                                    .clickable { position = index }
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                                    color = Color.White,
                                    style = MiuixTheme.textStyles.body2.copy(fontSize = 12.sp),
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CarouselToggle(playing: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Box(Modifier.size(28.dp).clip(shape).background(Color.Black.copy(alpha = 0.45f))
        .border(0.7.dp, Color.White.copy(alpha = 0.34f), shape)
        .clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        val ink = Color.White
        if (!playing) {
            Canvas(Modifier.size(11.dp).offset(x = (-0.3).dp)) {
                val path = Path().apply {
                    moveTo(size.width * 0.20f, size.height * 0.20f)
                    lineTo(size.width * 0.92f, size.height * 0.50f)
                    lineTo(size.width * 0.20f, size.height * 0.80f)
                    close()
                }
                val edge = Stroke(width = 2.4.dp.toPx(), join = StrokeJoin.Round, cap = StrokeCap.Round)
                drawPath(path, ink, style = edge)
                drawPath(path, ink)
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                Box(Modifier.width(3.dp).height(10.dp).clip(RoundedCornerShape(1.5.dp)).background(ink))
                Box(Modifier.width(3.dp).height(10.dp).clip(RoundedCornerShape(1.5.dp)).background(ink))
            }
        }
    }
}

@Composable
private fun GlassPill(label: String, light: Boolean = true, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    val bg = if (light) Color.White.copy(alpha = 0.92f) else Color.Black.copy(alpha = 0.30f)
    val fg = if (light) Color(0xff1B2B45) else Color.White
    Text(label, Modifier.clip(shape).background(bg)
        .border(0.7.dp, if (light) Color.White.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.22f), shape)
        .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 6.dp),
        color = fg, style = MiuixTheme.textStyles.body2.copy(fontSize = 13.sp), fontWeight = FontWeight.Medium)
}

private fun noteAccount(snapshot: JSONObject) = snapshot.optString("roleName").ifBlank { snapshot.optString("account") }
@Composable
private fun NoteImage(ui: NativeUi, game: BmatGame, compact: Boolean, action: (() -> Unit)? = null) {
    val extra = if (action == null) Modifier else Modifier.clickable(onClick = action)
    Box(Modifier.fillMaxWidth().height(if (compact) 62.dp else 128.dp).then(extra), contentAlignment = Alignment.BottomStart) {
        Artwork(ui.engine, game.art, modifier = Modifier.matchParentSize())
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xdd0b1529)))))
        Text(if (compact) game.short else game.title, Modifier.padding(10.dp), color = Color.White,
            style = if (compact) MiuixTheme.textStyles.body2 else MiuixTheme.textStyles.title3)
    }
}

@Composable
private fun NoteAccounts(snapshots: List<JSONObject>, close: () -> Unit, select: (JSONObject) -> Unit) {
    Sheet(stringResource(R.string.account_select), close) {
        snapshots.forEach { snapshot ->
            val detail = listOf(snapshot.optString("account"), serverLabel(snapshot.optString("server")), snapshot.optString("roleUid")).filter { it.isNotBlank() }.joinToString(" · ")
            Preference(noteAccount(snapshot), detail) { select(snapshot) }
        }
    }
}

@Composable
internal fun NotesScreen(ui: NativeUi) {
    val enabled = ui.settings.optBoolean("ActivityEnabled", true)
    val groups = noteGroups(ui)
    val allKeys = groups.keys.toList()
    val visible = allKeys.filter { it.key !in ui.notesHidden }.ifEmpty { allKeys }
    val selected = gameFor(ui.noteGame)?.takeIf { it in visible } ?: visible.firstOrNull()
    val snapshots = groups[selected].orEmpty()
    val snapshot = selected?.let { selectedNote(ui, it, snapshots) }
    var choosing by remember { mutableStateOf(false) }
    val ordering = ui.noteOrdering
    SideEffect { ui.noteOrderAvail = enabled && groups.size > 1 }
    LaunchedEffect(ui, enabled) {
        if (enabled && ui.activities.value == null) ui.scope.launch { ui.loadActivities() }
    }
    BmatPage {
        Box(Modifier.fillMaxWidth().padding(top = 2.dp)) {
            FlatAction(R.string.app_accounts, Modifier.align(Alignment.CenterStart)) { ui.open(Page.Accounts) }
            FlatAction(R.string.refresh, Modifier.align(Alignment.CenterEnd),
                enabled = enabled && !ui.activities.loading) { ui.scope.launch { ui.loadActivities(true) } }
        }
        if (enabled && ui.activities.value == null) {
            LoadInfo(ui.activities, retry = { ui.scope.launch { ui.loadActivities(true) } })
        }
        if (!enabled) Panel { Preference(stringResource(R.string.notes_disabled)) { ui.open(Page.Settings) } }
        else if (selected == null || snapshot == null) {
            if (!ui.activities.loading && ui.activities.error == null) Panel { Preference(stringResource(R.string.notes_empty)) { ui.open(Page.Accounts) } }
        } else {
            Chips(visible.map { it to it.short }, selected) { ui.noteGame = it.key }
            Panel {
                NoteImage(ui, selected, compact = false)
                Preference(noteAccount(snapshot), listOf(snapshot.optString("platform"), serverLabel(snapshot.optString("server")), snapshot.optString("roleUid"))
                    .filter { it.isNotBlank() }.joinToString(" · ")) { choosing = true }
                val status = when (snapshot.optString("status")) {
                    "success" -> R.string.notes_status_success
                    "empty" -> R.string.notes_empty
                    "limited" -> R.string.notes_status_limited
                    "unavailable" -> R.string.notes_status_unavailable
                    else -> R.string.load_error
                }
                if (snapshot.optString("status") != "success") {
                    Hint(stringResource(status), Modifier.padding(horizontal = 14.dp, vertical = 4.dp))
                }
                snapshot.array("resources").forEach { resource ->
                    val target = resource.optInt("target")
                    val value = if (target > 0) "${resource.optInt("current")} / $target" else resource.optInt("current").toString()
                    Preference(resource.optString("name"), resource.optString("status"), value)
                }
                if (snapshot.optString("reason").isNotBlank()) Hint(snapshot.optString("reason"), Modifier.padding(14.dp))
            }
            if (snapshot.array("tasks").isNotEmpty()) {
                Section(stringResource(R.string.notes_tasks))
                Panel {
                    snapshot.array("tasks").groupBy { it.optString("period") }.forEach { (period, tasks) ->
                        val periodLabel = when (period) {
                            "weekly" -> R.string.notes_weekly
                            "periodic" -> R.string.notes_periodic
                            else -> R.string.notes_daily
                        }
                        Hint(stringResource(periodLabel), Modifier.padding(12.dp))
                        tasks.forEach { task -> Preference(task.optString("name"), task.optString("status"), "${task.optInt("completed")} / ${task.optInt("target")}") }
                    }
                }
            }
        }
    }
    if (choosing && selected != null) NoteAccounts(snapshots, { choosing = false }) {
        ui.noteSelections[selected.key] = noteKey(it)
        choosing = false
    }
    if (ordering) Sheet(stringResource(R.string.notes_settings), { ui.noteOrdering = false }) {
        Hint(stringResource(R.string.notes_show_games), Modifier.padding(start = 4.dp, bottom = 2.dp))
        allKeys.forEach { game ->
            val shown = game.key !in ui.notesHidden
            ToggleRow(game.title, shown, enabled = visible.size > 1 || !shown) {
                ui.setNoteHidden(game.key, !it)
            }
        }
        Hint(stringResource(R.string.notes_sort_games), Modifier.padding(start = 4.dp, top = 10.dp, bottom = 2.dp))
        if (visible.size > 1) visible.forEachIndexed { index, game ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(game.title, Modifier.weight(1f))
                fun move(target: Int) {
                    val keys = visible.map { it.key }.toMutableList().apply { add(target, removeAt(index)) }
                    ui.noteOrder = keys + allKeys.filter { it.key in ui.notesHidden }.map { it.key }
                }
                FlatAction(R.string.account_move_up, Modifier.alpha(if (index > 0) 1f else 0f), enabled = index > 0) { move(index - 1) }
                Spacer(Modifier.width(14.dp))
                FlatAction(R.string.account_move_down, Modifier.alpha(if (index < visible.size - 1) 1f else 0f),
                    enabled = index < visible.size - 1) { move(index + 1) }
            }
        }
    }
}

@Composable
private fun EventRow(ui: NativeUi, item: Event, open: () -> Unit) {
    Panel {
        Row(Modifier.fillMaxWidth().clickable(onClick = open).padding(10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Artwork(ui.engine, item.artwork, Modifier.weight(.26f).height(62.dp).clip(RoundedCornerShape(BmatStyle.thumbRadius)), item.banner, item.versionArt)
            Column(Modifier.weight(.74f)) {
                Text(item.title, fontWeight = FontWeight.Medium)
                Hint(listOf(gameFor(item.game)?.short ?: item.game, item.caption(), item.status).filter { it.isNotBlank() }.joinToString(" · "))
            }
        }
    }
}

@Composable
private fun EventSheet(ui: NativeUi, item: Event, close: () -> Unit) {
    Sheet(item.title, close) {
        Artwork(ui.engine, item.artwork, Modifier.fillMaxWidth().height(130.dp).clip(RoundedCornerShape(14.dp)), item.banner, item.versionArt)
        Hint(gameFor(item.game)?.title ?: item.game)
        if (item.subtitle.isNotBlank()) Hint(item.subtitle)
        val range = listOf(item.startsAt, item.endsAt).filter(String::isNotBlank).distinct()
            .joinToString(" – ") { it.take(16).replace('T', ' ') }
        Hint(range.ifBlank { stringResource(R.string.calendar_unknown) } + " · " + stringResource(R.string.calendar_zone))
        if (item.status.isNotBlank()) TintedText(item.status)
    }
}

@Composable
internal fun CalendarScreen(ui: NativeUi) {
    val allGroups = ui.calendar.value.orEmpty()
    val played = playedGames(ui).map { it.key }.toSet()
    val activitiesLoaded = ui.activities.value != null
    val groups = allGroups.filter {
        val key = gameFor(it.optString("game"))?.key ?: it.optString("game")
        ((if (activitiesLoaded) played.isEmpty() else false) || key in played) && key !in ui.notesHidden
    }.ifEmpty { if (activitiesLoaded) allGroups else emptyList() }
    val events = remember(groups) { calendarEvents(groups) }
    val today = LocalDate.now(chinaZone)
    var month by remember { mutableStateOf(YearMonth.from(ui.eventDate ?: today)) }
    var selectedDate by remember { mutableStateOf(ui.eventDate) }
    var game by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var event by remember { mutableStateOf<Event?>(null) }
    var swipeDir by remember { mutableIntStateOf(0) }
    LaunchedEffect(groups) { if (game.isNotBlank() && groups.none { it.optString("game") == game }) game = "" }
    LaunchedEffect(ui) {
        ui.eventDate = null
        if (ui.calendar.value == null) ui.loadCalendar()
    }
    LaunchedEffect(ui) { if (ui.activities.value == null) ui.scope.launch { ui.loadActivities() } }
    val filtered = events.filter { (game.isBlank() || it.game == game) && (status.isBlank() || it.status == status) }
    val displayed = filtered.filter { item -> selectedDate?.let(item::includes) ?: true }
    val swipeThreshold = with(LocalDensity.current) { 56.dp.toPx() }
    BmatPage {
        Section(stringResource(R.string.calendar_filter)) {
            FlatAction(R.string.refresh, enabled = !ui.calendar.loading) { ui.scope.launch { ui.loadCalendar() } }
        }
        if (ui.activities.value == null) {
            LoadInfo(ui.activities, retry = { ui.scope.launch { ui.loadActivities(true) } })
        }
        Chips(listOf("" to stringResource(R.string.calendar_all_games)) + groups.map { it.optString("game") to it.optString("name") }, game) { game = it }
        Panel(Modifier.pointerInput(Unit) {
            var drag = 0f
            detectHorizontalDragGestures(
                onDragStart = { drag = 0f },
                onDragEnd = {
                    if (drag <= -swipeThreshold) {
                        swipeDir = 1; month = month.plusMonths(1); selectedDate = null
                    } else if (drag >= swipeThreshold) {
                        swipeDir = -1; month = month.minusMonths(1); selectedDate = null
                    }
                    drag = 0f
                },
                onHorizontalDrag = { change, amount -> drag += amount; change.consume() },
            )
        }) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${month.year}年${month.monthValue}月", Modifier.weight(1f), style = MiuixTheme.textStyles.title4,
                    fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            }
            Text("←  滑动切换月份  →", Modifier.fillMaxWidth().padding(bottom = 2.dp), textAlign = TextAlign.Center,
                style = MiuixTheme.textStyles.body2.copy(fontSize = 11.sp),
                color = MiuixTheme.colorScheme.onSurfaceSecondary.copy(alpha = 0.7f))
            Row(Modifier.fillMaxWidth()) { "一二三四五六日".forEach { Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Text(it.toString(), style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.SemiBold,
                    color = MiuixTheme.colorScheme.onSurfaceSecondary) } } }
            AnimatedContent(
                targetState = month,
                transitionSpec = {
                    val forward = swipeDir >= 0
                    (slideInHorizontally(animationSpec = tween(280)) { if (forward) it else -it } + fadeIn(tween(200)))
                        .togetherWith(slideOutHorizontally(animationSpec = tween(280)) { if (forward) -it else it } + fadeOut(tween(180)))
                },
                label = "monthGrid",
            ) { m ->
                val offset = m.atDay(1).dayOfWeek.value - 1
                val cells = (offset + m.lengthOfMonth() + 6) / 7 * 7
                Column {
                    repeat(cells / 7) { row ->
                        Row(Modifier.fillMaxWidth()) {
                            repeat(7) { column ->
                                val number = row * 7 + column - offset + 1
                                if (number !in 1..m.lengthOfMonth()) Box(Modifier.weight(1f).height(45.dp))
                                else {
                                    val day = m.atDay(number)
                                    val isToday = day == today
                                    Box(Modifier.weight(1f).height(46.dp)
                                        .clickable { selectedDate = if (day == selectedDate) null else day },
                                        contentAlignment = Alignment.Center) {
                                        Box(Modifier
                                            .then(if (isToday) Modifier.size(34.dp).clip(CircleShape)
                                            else Modifier.width(40.dp).height(34.dp).clip(RoundedCornerShape(11.dp)))
                                            .background(when {
                                                isToday -> MiuixTheme.colorScheme.primary
                                                selectedDate == day -> MiuixTheme.colorScheme.primaryContainer
                                                else -> Color.Transparent
                                            }),
                                            contentAlignment = Alignment.Center) {
                                            if (isToday) Text(number.toString(), color = Color.White, fontWeight = FontWeight.Medium)
                                            else Text(number.toString())
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        Section(selectedDate?.format(monthDay) ?: stringResource(R.string.calendar_more)) {
            if (selectedDate != null) FlatAction(R.string.calendar_more) { selectedDate = null }
        }
        Chips(listOf("" to stringResource(R.string.calendar_all_status)) + events.map { it.status }.filter { it.isNotBlank() }.distinct().map { it to it }, status) { status = it }
        LoadInfo(ui.calendar, retry = { ui.scope.launch { ui.loadCalendar() } })
        groups.filter { game.isNotBlank() && it.optString("game") == game }.firstOrNull()?.optString("message")
            ?.takeIf(String::isNotBlank)?.let { Hint(it) }
        if (displayed.isEmpty() && !ui.calendar.loading && ui.calendar.error == null) Panel { Preference(stringResource(R.string.calendar_no_match)) }
        displayed.sortedWith(compareBy(nullsLast()) { it.start }).forEach { item -> EventRow(ui, item) { event = item } }
    }
    event?.let { item -> EventSheet(ui, item) { event = null } }
}
