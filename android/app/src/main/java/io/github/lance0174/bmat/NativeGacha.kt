package io.github.lance0174.bmat

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.json.JSONObject
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

private enum class GachaSource(@StringRes val title: Int, @StringRes val desc: Int) {
    Saved(R.string.gacha_skland, R.string.gacha_source_saved_desc),
    Link(R.string.gacha_official, R.string.gacha_source_link_desc),
    Json(R.string.gacha_json, R.string.gacha_source_json_desc),
    Heybox(R.string.gacha_heybox, R.string.gacha_source_heybox_desc),
}

private const val GACHA_PAGE_SIZE = 30
private const val HEYBOX_PAYLOAD_LIMIT = 2_000_000
private val UIGF_GAMES = setOf("genshin", "starrail", "zzz")

@Composable
private fun GachaAction(
    @StringRes label: Int,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(13.dp)
    val bg = when {
        primary -> if (enabled) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.primary.copy(alpha = 0.35f)
        else -> MiuixTheme.colorScheme.onSurface.copy(alpha = if (enabled) 0.06f else 0.03f)
    }
    val fg = when {
        primary -> Color.White
        enabled -> MiuixTheme.colorScheme.primary
        else -> MiuixTheme.colorScheme.onSurface.copy(alpha = 0.32f)
    }
    Box(modifier.height(44.dp).clip(shape).background(bg)
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center) {
        Text(stringResource(label), Modifier.padding(horizontal = 8.dp), color = fg,
            style = MiuixTheme.textStyles.body2.copy(fontSize = 13.sp),
            fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun GachaOption(title: String, detail: String = "", selected: Boolean = false, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
        .background(if (selected) MiuixTheme.colorScheme.primary.copy(alpha = 0.10f)
        else MiuixTheme.colorScheme.onSurface.copy(alpha = 0.045f))
        .clickable(role = Role.Button, onClick = onClick)
        .padding(horizontal = 14.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail.isNotBlank()) Hint(detail)
        }
        if (selected) Text("✓", color = MiuixTheme.colorScheme.primary, fontWeight = FontWeight.Medium)
        else Text("›", color = MiuixTheme.colorScheme.onSurfaceSecondary.copy(alpha = 0.6f))
    }
}

@Composable
internal fun GachaScreen(ui: NativeUi) {
    val scope = rememberCoroutineScope()
    val dataset = loadState<JSONObject>()
    LaunchedEffect(Unit) { if (ui.activities.value == null) ui.loadActivities() }
    val played = playedGames(ui)
    val activitiesLoaded = ui.activities.value != null
    val games = played.filter { it.key !in ui.notesHidden }.ifEmpty { played }
        .ifEmpty { if (activitiesLoaded) bmatGames else emptyList() }
    if (games.isEmpty()) {
        BmatPage {
            LoadInfo(ui.activities, retry = { ui.scope.launch { ui.loadActivities(true) } })
        }
        return
    }
    var gameKey by rememberSaveable { mutableStateOf(games.first().key) }
    val game = games.firstOrNull { it.key == gameKey } ?: games.first()
    var player by rememberSaveable { mutableStateOf("") }
    var pool by rememberSaveable { mutableStateOf("") }
    var page by rememberSaveable { mutableIntStateOf(1) }
    var revision by remember { mutableIntStateOf(0) }
    var sourceDialog by remember { mutableStateOf(false) }
    var source by remember { mutableStateOf<GachaSource?>(null) }
    var playerPick by remember { mutableStateOf(false) }
    var poolPick by remember { mutableStateOf(false) }
    var export by remember { mutableStateOf(false) }
    var revoking by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(game, player, pool, page, revision) {
        dataset.load {
            ui.engine.request(query("/api/gacha", "game" to game.gacha, "playerUid" to player, "pool" to pool,
                "page" to page, "pageSize" to GACHA_PAGE_SIZE))
        }
    }

    fun exportAs(format: String) {
        if (busy) return
        busy = true
        export = false
        scope.launch {
            try {
                attempt {
                    val data = ui.engine.request(query("/api/gacha/export", "game" to game.gacha, "playerUid" to player, "fileFormat" to format))
                    ui.activity.export(data.getString("filename"), data.getString("content"))
                }.onFailure(ui::fail)
            } finally { busy = false }
        }
    }

    val records = dataset.value
    val total = records?.optInt("total") ?: 0
    val pools = records?.array("pools").orEmpty()
    BmatPage {
        Chips(games.map { it to it.short }, game) {
            if (game != it) {
                gameKey = it.key
                player = ""
                pool = ""
                page = 1
                dataset.clear()
            }
        }
        Panel {
            Preference(stringResource(R.string.gacha_total), stringResource(R.string.gacha_total_value, total))
            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GachaAction(R.string.gacha_fetch, Modifier.weight(1f), primary = true) { sourceDialog = true }
                GachaAction(R.string.gacha_json, Modifier.weight(1f)) { source = GachaSource.Json }
                GachaAction(R.string.export_data, Modifier.weight(1f), enabled = !busy && total > 0) { export = true }
            }
        }
        Panel {
            Preference(stringResource(R.string.gacha_role), value = player.ifBlank { stringResource(R.string.gacha_all_players) }) { playerPick = true }
            Preference(stringResource(R.string.gacha_pool), value = pools.firstOrNull { it.optString("poolType") == pool }
                ?.optString("poolName") ?: pool.ifBlank { stringResource(R.string.gacha_all_pools) }) { poolPick = true }
        }
        if (pools.isNotEmpty()) {
            Panel {
                pools.filter { pool.isBlank() || it.optString("poolType") == pool }.forEach { row ->
                    val name = row.optString("poolName").ifBlank { row.optString("poolType") }
                    Preference(name, stringResource(R.string.gacha_pool_stats, row.optInt("total"), row.optInt("topCount"), row.optInt("topRarity")),
                        stringResource(R.string.gacha_since, row.optInt("sinceTop")))
                }
            }
        }
        if (game.gacha == "endfield" && player.isNotBlank()) {
            FlatAction(R.string.gacha_revoke, enabled = !busy) { revoking = true }
        }
        Section(stringResource(R.string.gacha_recent)) {
            FlatAction(R.string.refresh, enabled = !busy && !dataset.loading) { revision++ }
        }
        LoadInfo(dataset, retry = { revision++ })
        val items = records?.array("data").orEmpty()
        if (records != null && items.isEmpty() && !dataset.loading) Panel { Preference(stringResource(R.string.gacha_empty)) }
        if (items.isNotEmpty()) Panel {
            items.forEach { record ->
                val marker = when {
                    record.optString("kind") == "heybox_fill" -> stringResource(R.string.gacha_heybox_filler)
                    record.optString("id").startsWith("heybox:") -> stringResource(R.string.gacha_heybox)
                    else -> ""
                }
                Preference(record.optString("name"), listOf(record.optString("poolName"), record.optString("time"), marker)
                    .filter(String::isNotBlank).joinToString(" · "), stringResource(R.string.gacha_rarity, record.optInt("rarity")))
            }
        }
        if (page > 1 || total > GACHA_PAGE_SIZE) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                FlatAction(R.string.gacha_previous, enabled = page > 1 && !dataset.loading) { page-- }
                Hint(stringResource(R.string.gacha_page, page), Modifier.padding(top = 13.dp))
                FlatAction(R.string.gacha_next, enabled = page * GACHA_PAGE_SIZE < total && !dataset.loading) { page++ }
            }
        }
    }
    if (sourceDialog) {
        val allowed = listOf(if (game.gacha == "arknights") GachaSource.Saved else GachaSource.Link, GachaSource.Json) +
            listOfNotNull(GachaSource.Heybox.takeIf { game.gacha == "endfield" })
        CenterSheet(stringResource(R.string.gacha_source), { sourceDialog = false }) {
            Hint(stringResource(R.string.gacha_source_hint))
            allowed.forEach { choice ->
                GachaOption(stringResource(choice.title), stringResource(choice.desc)) {
                    sourceDialog = false; source = choice
                }
            }
        }
    }
    if (playerPick) CenterSheet(stringResource(R.string.gacha_role), { playerPick = false }) {
        Hint(stringResource(R.string.gacha_role_hint))
        GachaOption(stringResource(R.string.gacha_all_players), selected = player.isBlank()) {
            playerPick = false; player = ""; pool = ""; page = 1
        }
        records?.optJSONArray("players")?.strings().orEmpty().forEach { id ->
            GachaOption(id, selected = player == id) {
                playerPick = false; player = id; pool = ""; page = 1
            }
        }
    }
    if (poolPick) CenterSheet(stringResource(R.string.gacha_pool), { poolPick = false }) {
        Hint(stringResource(R.string.gacha_pool_hint))
        GachaOption(stringResource(R.string.gacha_all_pools), stringResource(R.string.gacha_all_pools_desc), selected = pool.isBlank()) {
            poolPick = false; pool = ""; page = 1
        }
        pools.distinctBy { it.optString("poolType") }.forEach { item ->
            val type = item.optString("poolType")
            val name = item.optString("poolName").ifBlank { type }
            GachaOption(name, if (name != type) type else "", selected = pool == type) {
                poolPick = false; pool = type; page = 1
            }
        }
    }
    source?.let { pick ->
        GachaImport(ui, game, pick, player, close = { source = null }) { result ->
            source = null
            page = 1
            revision++
            ui.message = (listOf(ui.activity.getString(R.string.gacha_added, result.optInt("added"))) +
                result.optJSONArray("warnings")?.strings().orEmpty()).joinToString("\n")
        }
    }
    if (export) CenterSheet(stringResource(R.string.gacha_export_format), { export = false }) {
        Hint(stringResource(R.string.gacha_export_hint))
        GachaOption(stringResource(R.string.gacha_format_bmt), stringResource(R.string.gacha_format_bmt_desc)) { exportAs("bmasc") }
        if (game.gacha in UIGF_GAMES) {
            GachaOption("UIGF", stringResource(R.string.gacha_format_uigf_desc)) { exportAs("uigf") }
        }
    }
    if (revoking) ConfirmSheet(stringResource(R.string.gacha_revoke), stringResource(R.string.gacha_revoke_detail, player),
        R.string.confirm, close = { revoking = false }, danger = true,
        accept = {
            revoking = false
            busy = true
            scope.launch {
                try {
                    attempt {
                        val result = ui.engine.request(query("/api/gacha/heybox", "game" to game.gacha, "playerUid" to player), "DELETE")
                        page = 1
                        revision++
                        ui.message = result.optString("message")
                    }.onFailure(ui::fail)
                } finally { busy = false }
            }
        })
}

@Composable
private fun GachaImport(ui: NativeUi, game: BmatGame, source: GachaSource, currentPlayer: String, close: () -> Unit,
    complete: (JSONObject) -> Unit) {
    val scope = rememberCoroutineScope()
    val roles = loadState<List<JSONObject>>()
    var account by remember { mutableStateOf("") }
    var player by remember { mutableStateOf(currentPlayer) }
    var link by remember { mutableStateOf("") }
    var heybox by remember { mutableStateOf("") }
    var payload by remember { mutableStateOf("") }
    var advanced by remember { mutableStateOf(false) }
    var timezone by remember { mutableStateOf("8") }
    var pages by remember { mutableStateOf("100") }
    var busy by remember { mutableStateOf(false) }
    var pickingFile by remember { mutableStateOf(false) }
    var issue by remember { mutableStateOf<String?>(null) }
    var roleRefresh by remember { mutableIntStateOf(0) }
    val accounts = ui.accounts.value.orEmpty().filter(Community.Skland::bound)
    LaunchedEffect(source) { if (source == GachaSource.Saved && ui.accounts.value == null) ui.loadAccounts() }
    LaunchedEffect(account, roleRefresh) {
        roles.clear()
        if (account.isNotBlank()) roles.load {
            ui.engine.request("/api/accounts/roles", "POST", json("accountId" to account,
                "platform" to ui.activity.getString(R.string.community_skland))).array("data")
                .filter { it.optString("game") == game.title }
        }
    }
    val official = source == GachaSource.Saved || source == GachaSource.Link
    val linkNeedsUid = game.gacha == "endfield"
    val matchesRole = roles.value.orEmpty().any { it.optString("roleUid") == player.trim() }
    val needsManualUid = !roles.loading && (roles.error != null || roles.value?.isEmpty() == true || (player.isNotBlank() && !matchesRole))
    val valid = when (source) {
        GachaSource.Saved -> account.isNotBlank() && (matchesRole || (needsManualUid && player.isNotBlank()))
        GachaSource.Link -> link.trim().startsWith("https://", ignoreCase = true) && (!linkNeedsUid || player.isNotBlank())
        GachaSource.Json -> payload.trim().length >= 2
        GachaSource.Heybox -> heybox.length in 4..12 && player.isNotBlank() && payload.trim().length in 2..HEYBOX_PAYLOAD_LIMIT
    } && (!official || (timezone.toIntOrNull() in -12..14 && pages.toIntOrNull() in 1..500))

    fun importFile() {
        pickingFile = true
        ui.activity.importJson { result ->
            pickingFile = false
            result?.onSuccess {
                if (source == GachaSource.Heybox && it.length > HEYBOX_PAYLOAD_LIMIT) {
                    issue = ui.activity.getString(R.string.gacha_heybox_too_large)
                } else {
                    payload = it
                    issue = null
                }
            }?.onFailure { issue = "" }
        }
    }
    CenterSheet(stringResource(source.title), { if (!busy && !pickingFile) close() }, footer = {
        Action(if (official) R.string.gacha_read else R.string.gacha_import_confirm, Modifier.fillMaxWidth(),
            enabled = valid && !busy && !pickingFile) {
            busy = true
            issue = null
            scope.launch {
                try {
                    attempt {
                        val body = when (source) {
                            GachaSource.Saved, GachaSource.Link -> json("game" to game.gacha,
                                "source" to link.trim(), "playerUid" to player.trim(), "accountId" to account,
                                "timezone" to timezone.toInt(), "maxPages" to pages.toInt())
                            GachaSource.Heybox -> json("game" to game.gacha, "heyboxId" to heybox, "playerUid" to player.trim(), "payload" to payload)
                            GachaSource.Json -> json("game" to game.gacha, "payload" to payload)
                        }
                        val route = when (source) { GachaSource.Json -> "import"; GachaSource.Heybox -> "heybox"; else -> "fetch" }
                        complete(ui.engine.request("/api/gacha/$route", "POST", body))
                    }.onFailure { issue = (it as? LocalRequestError)?.reason.orEmpty() }
                } finally { busy = false }
            }
        }
    }) {
        Hint(stringResource(when (source) {
            GachaSource.Saved -> R.string.gacha_import_saved_hint
            GachaSource.Link -> R.string.gacha_import_link_hint
            GachaSource.Json -> R.string.gacha_import_json_hint
            GachaSource.Heybox -> R.string.gacha_import_heybox_hint
        }))
        when (source) {
            GachaSource.Saved -> {
                LoadInfo(ui.accounts, retry = { scope.launch { ui.loadAccounts() } })
                if (accounts.isEmpty() && !ui.accounts.loading) Hint(stringResource(R.string.gacha_no_skland))
                if (accounts.isNotEmpty()) {
                    Hint(stringResource(R.string.account_select))
                    Chips(accounts.map { it.optString("uid") to it.accountName() }, account) {
                        if (!busy && account != it) { account = it; player = "" }
                    }
                }
                if (account.isNotBlank()) {
                    LoadInfo(roles, retry = { roleRefresh++ })
                    roles.value.orEmpty().forEach { role ->
                        val id = role.optString("roleUid")
                        GachaOption(roleName(role), roleDetail(role), selected = player == id) { if (!busy) player = id }
                    }
                    if (needsManualUid) Field(R.string.gacha_uid, player, keyboard = KeyboardType.Number) { player = it.take(120) }
                }
            }
            GachaSource.Link -> {
                Field(R.string.gacha_official, link, secret = true, keyboard = KeyboardType.Uri) { link = it.take(16000) }
                if (linkNeedsUid) Field(R.string.gacha_uid, player) { player = it.take(120) }
            }
            GachaSource.Json -> {
                TintAction(R.string.gacha_select_file, Modifier.fillMaxWidth(), enabled = !busy && !pickingFile, onClick = ::importFile)
                if (payload.isNotBlank()) Hint(stringResource(R.string.gacha_file_ready))
            }
            GachaSource.Heybox -> {
                Field(R.string.gacha_heybox_id, heybox, keyboard = KeyboardType.Number) { heybox = it.filter { c -> c in '0'..'9' }.take(12) }
                TintAction(R.string.gacha_heybox_open, Modifier.fillMaxWidth(), enabled = heybox.length in 4..12 && !busy) {
                    val address = Uri.parse("https://www.xiaoheihe.cn/game/endfield/card_statistic").buildUpon()
                        .appendQueryParameter("user_id", heybox).build()
                    try { ui.activity.startActivity(Intent(Intent.ACTION_VIEW, address)) }
                    catch (_: ActivityNotFoundException) { issue = ui.activity.getString(R.string.operation_error) }
                }
                Field(R.string.gacha_uid, player) { player = it.take(120) }
                Field(R.string.gacha_heybox_data, payload, multiline = true) { payload = it.take(HEYBOX_PAYLOAD_LIMIT) }
                LinkAction(R.string.gacha_select_file, enabled = !busy && !pickingFile, onClick = ::importFile)
            }
        }
        if (official) {
            LinkAction(R.string.gacha_advanced) { advanced = !advanced }
            if (advanced) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (game.gacha in UIGF_GAMES) Field(R.string.gacha_timezone, timezone, keyboard = KeyboardType.Decimal) { timezone = it.take(3) }
                Field(R.string.gacha_max_pages, pages, keyboard = KeyboardType.Number) { pages = it.take(3) }
            }
        }
        if (busy) Hint(stringResource(R.string.loading))
        issue?.let { Hint(it.ifBlank { stringResource(R.string.operation_error) }) }
    }
}
