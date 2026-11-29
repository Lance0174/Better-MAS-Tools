package io.github.lance0174.bmat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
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

internal data class BmatGame(val key: String, val title: String, val short: String, val art: String?, val gacha: String = key)

internal val bmatGames = listOf(
    BmatGame("arknights", "明日方舟", "明日方舟", "arknights"),
    BmatGame("endfield", "明日方舟：终末地", "终末地", "endfield"),
    BmatGame("genshin", "原神", "原神", "genshin"),
    BmatGame("starrail", "崩坏：星穹铁道", "星穹铁道", "star-rail"),
    BmatGame("zenless", "绝区零", "绝区零", "zenless", "zzz"),
    BmatGame("wutheringwaves", "鸣潮", "鸣潮", null, "wuthering"),
)

private fun gameFor(value: String) = bmatGames.firstOrNull { value in listOf(it.key, it.title, it.short) }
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
internal fun HomeScreen(ui: NativeUi) {
    val activityEnabled = ui.settings.optBoolean("ActivityEnabled", true)
    LaunchedEffect(ui, activityEnabled) {
        launch { if (ui.calendar.value == null) ui.loadCalendar() }
        launch { if (activityEnabled && ui.activities.value == null) ui.loadActivities() }
        launch { while (true) { ui.loadSign(); delay(10_000) } }
    }
    val groups = ui.calendar.value.orEmpty()
    val events = remember(groups) { calendarEvents(groups) }
    val today = LocalDate.now(chinaZone)
    val upcoming = events.filter { it.start?.isAfter(today) == true }.sortedBy { it.start }.take(3)
    val notes = noteGroups(ui)
    var choosing by remember { mutableStateOf<BmatGame?>(null) }
    var event by remember { mutableStateOf<Event?>(null) }
    BmatPage {
        HomeCarousel(ui, groups.filter { it.array("activities").isNotEmpty() }, events, today)
        LoadInfo(ui.calendar, retry = { ui.scope.launch { ui.loadCalendar() } })
        SignSummary(ui.sign.value) { ui.open(Page.Sign) }
        if (activityEnabled) {
            Section(stringResource(R.string.app_notes)) { FlatAction(R.string.notes_more) { ui.open(Page.Notes) } }
            LoadInfo(ui.activities, retry = { ui.scope.launch { ui.loadActivities(true) } })
            if (notes.isEmpty() && !ui.activities.loading && ui.activities.error == null) Panel {
                Preference(stringResource(R.string.notes_empty), stringResource(R.string.app_accounts)) { ui.open(Page.Accounts) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                notes.entries.take(2).forEach { (game, snapshots) ->
                    val snapshot = selectedNote(ui, game, snapshots) ?: return@forEach
                    Panel(Modifier.weight(1f)) {
                        NoteImage(ui, game, compact = true) { ui.noteGame = game.key; ui.open(Page.Notes) }
                        TextButton(noteAccount(snapshot) + " ▾", { choosing = game }, minHeight = 44.dp)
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
        if (upcoming.isNotEmpty()) {
            Section(stringResource(R.string.upcoming_events)) { FlatAction(R.string.calendar_more) { ui.open(Page.Calendar) } }
            upcoming.forEach { item -> EventRow(ui, item) { event = item } }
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
private fun HomeCarousel(ui: NativeUi, groups: List<JSONObject>, events: List<Event>, today: LocalDate) {
    var position by remember(groups) { mutableIntStateOf(0) }
    var playing by remember { mutableStateOf(true) }
    LaunchedEffect(groups, playing) {
        if (playing && groups.size > 1) while (true) { delay(7_500); position = (position + 1) % groups.size }
    }
    val group = groups.getOrNull(position)
    val game = group?.optString("game").orEmpty()
    val cover = group?.optString("cover").orEmpty()
    val banner = events.firstOrNull { it.game == game && it.banner.isNotBlank() }?.banner.orEmpty()
    Panel {
        Box(Modifier.fillMaxWidth().heightIn(min = 156.dp)) {
            Artwork(ui.engine, gameFor(game)?.art ?: if (group == null) "arknights" else null,
                Modifier.matchParentSize(), cover, banner)
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color(0x1a0b1529), Color(0xdd0b1529)))))
            Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(stringResource(R.string.app_calendar), { ui.open(Page.Calendar) }, minHeight = 44.dp)
                    if (groups.size > 1) FlatAction(if (playing) R.string.calendar_pause else R.string.calendar_play) { playing = !playing }
                }
                val caption = group?.optString("versionName")?.ifBlank { group.optString("name") }.orEmpty()
                    .ifBlank { stringResource(if (ui.calendar.loading) R.string.loading else R.string.calendar_empty) }
                Text(caption, Modifier.padding(start = 5.dp),
                    color = Color.White, style = MiuixTheme.textStyles.title3, fontWeight = FontWeight.SemiBold)
                if (groups.size > 1) {
                    Chips(groups.mapIndexed { index, item -> index to (gameFor(item.optString("game"))?.short ?: item.optString("name")) }, position) { position = it }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 3.dp)) {
            (-2L..2L).forEach { offset ->
                val day = today.plusDays(offset)
                Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                    .background(if (offset == 0L) MiuixTheme.colorScheme.primaryContainer else Color.Transparent)
                    .clickable { ui.eventDate = day; ui.open(Page.Calendar) }.heightIn(min = 51.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Hint(if (offset == 0L) stringResource(R.string.today_short) else day.format(DateTimeFormatter.ofPattern("E", Locale.SIMPLIFIED_CHINESE)))
                    Text(day.dayOfMonth.toString(), fontWeight = FontWeight.SemiBold)
                    if (events.any { it.start == day }) TintedText("·")
                }
            }
        }
    }
}

private fun noteAccount(snapshot: JSONObject) = snapshot.optString("roleName").ifBlank { snapshot.optString("account") }

@Composable
private fun NoteImage(ui: NativeUi, game: BmatGame, compact: Boolean, action: (() -> Unit)? = null) {
    val extra = if (action == null) Modifier else Modifier.clickable(onClick = action)
    Box(Modifier.fillMaxWidth().height(if (compact) 57.dp else 120.dp).then(extra), contentAlignment = Alignment.BottomStart) {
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
            val detail = listOf(snapshot.optString("account"), snapshot.optString("server"), snapshot.optString("roleUid")).filter { it.isNotBlank() }.joinToString(" · ")
            Preference(noteAccount(snapshot), detail) { select(snapshot) }
        }
    }
}

@Composable
internal fun NotesScreen(ui: NativeUi) {
    val enabled = ui.settings.optBoolean("ActivityEnabled", true)
    val groups = noteGroups(ui)
    val selected = gameFor(ui.noteGame)?.takeIf { it in groups } ?: groups.keys.firstOrNull()
    val snapshots = groups[selected].orEmpty()
    val snapshot = selected?.let { selectedNote(ui, it, snapshots) }
    var choosing by remember { mutableStateOf(false) }
    var ordering by remember { mutableStateOf(false) }
    LaunchedEffect(ui, enabled) { if (enabled && ui.activities.value == null) ui.loadActivities() }
    BmatPage {
        Section(stringResource(R.string.app_notes)) { FlatAction(R.string.refresh, enabled = enabled && !ui.activities.loading) { ui.scope.launch { ui.loadActivities(true) } } }
        if (enabled) LoadInfo(ui.activities, retry = { ui.scope.launch { ui.loadActivities(true) } })
        if (!enabled) Panel { Preference(stringResource(R.string.notes_disabled)) { ui.open(Page.Settings) } }
        else if (selected == null || snapshot == null) {
            if (!ui.activities.loading && ui.activities.error == null) Panel { Preference(stringResource(R.string.notes_empty)) { ui.open(Page.Accounts) } }
        } else {
            Chips(groups.keys.map { it to it.short }, selected) { ui.noteGame = it.key }
            if (groups.size > 1) FlatAction(R.string.notes_order) { ordering = true }
            Panel {
                NoteImage(ui, selected, compact = false)
                Preference(noteAccount(snapshot), listOf("platform", "server", "roleUid").map(snapshot::optString)
                    .filter { it.isNotBlank() }.joinToString(" · ")) { choosing = true }
                val status = when (snapshot.optString("status")) {
                    "success" -> R.string.notes_status_success
                    "empty" -> R.string.notes_empty
                    "limited" -> R.string.notes_status_limited
                    "unavailable" -> R.string.notes_status_unavailable
                    else -> R.string.load_error
                }
                Hint(stringResource(status), Modifier.padding(horizontal = 14.dp, vertical = 4.dp))
                if (snapshot.optString("updatedAt").isNotBlank()) Hint(stringResource(R.string.notes_updated, snapshot.optString("updatedAt")), Modifier.padding(horizontal = 14.dp))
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
                        Hint(stringResource(if (period == "weekly") R.string.notes_weekly else R.string.notes_daily), Modifier.padding(12.dp))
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
    if (ordering) Sheet(stringResource(R.string.notes_order), { ordering = false }) {
        groups.keys.forEachIndexed { index, game ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(game.title, Modifier.weight(1f))
                fun move(target: Int) {
                    ui.noteOrder = groups.keys.map { it.key }.toMutableList().apply { add(target, removeAt(index)) }
                }
                FlatAction(R.string.account_move_up, enabled = index > 0) { move(index - 1) }
                FlatAction(R.string.account_move_down, enabled = index < groups.size - 1) { move(index + 1) }
            }
        }
    }
}

@Composable
private fun EventRow(ui: NativeUi, item: Event, open: () -> Unit) {
    Panel {
        Row(Modifier.fillMaxWidth().clickable(onClick = open).padding(8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Artwork(ui.engine, item.artwork, Modifier.weight(.26f).height(55.dp).clip(RoundedCornerShape(10.dp)), item.banner, item.versionArt)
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
    val groups = ui.calendar.value.orEmpty()
    val events = remember(groups) { calendarEvents(groups) }
    val today = LocalDate.now(chinaZone)
    var month by remember { mutableStateOf(YearMonth.from(ui.eventDate ?: today)) }
    var selectedDate by remember { mutableStateOf(ui.eventDate) }
    var game by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var event by remember { mutableStateOf<Event?>(null) }
    LaunchedEffect(ui) { ui.eventDate = null; if (ui.calendar.value == null) ui.loadCalendar() }
    val filtered = events.filter { (game.isBlank() || it.game == game) && (status.isBlank() || it.status == status) }
    val displayed = filtered.filter { item -> selectedDate?.let(item::includes) ?: true }
    val monthStart = month.atDay(1)
    val offset = monthStart.dayOfWeek.value - 1
    val cells = (offset + month.lengthOfMonth() + 6) / 7 * 7
    BmatPage {
        Section(stringResource(R.string.calendar_filter)) {
            FlatAction(R.string.refresh, enabled = !ui.calendar.loading) { ui.scope.launch { ui.loadCalendar() } }
        }
        Chips(listOf("" to stringResource(R.string.calendar_all_games)) + groups.map { it.optString("game") to it.optString("name") }, game) { game = it }
        Panel {
            Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${month.year}年${month.monthValue}月", Modifier.weight(1f), style = MiuixTheme.textStyles.title4)
                FlatAction(R.string.calendar_today) { month = YearMonth.from(today); selectedDate = today }
                TextButton("‹", { month = month.minusMonths(1); selectedDate = null }, minWidth = 44.dp)
                TextButton("›", { month = month.plusMonths(1); selectedDate = null }, minWidth = 44.dp)
            }
            Row(Modifier.fillMaxWidth()) { "一二三四五六日".forEach { Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { Hint(it.toString()) } } }
            repeat(cells / 7) { row ->
                Row(Modifier.fillMaxWidth()) {
                    repeat(7) { column ->
                        val number = row * 7 + column - offset + 1
                        if (number !in 1..month.lengthOfMonth()) Box(Modifier.weight(1f).height(45.dp))
                        else {
                            val day = month.atDay(number)
                            Column(Modifier.weight(1f).height(45.dp).clip(RoundedCornerShape(10.dp))
                                .background(if (selectedDate == day) MiuixTheme.colorScheme.primaryContainer else Color.Transparent)
                                .clickable { selectedDate = if (day == selectedDate) null else day },
                                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                if (day == today) TintedText(number.toString()) else Text(number.toString())
                                if (filtered.any { it.includes(day) }) TintedText("·")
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
