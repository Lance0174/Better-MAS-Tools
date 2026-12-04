package io.github.lance0174.bmat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import top.yukonga.miuix.kmp.basic.Text

@Composable
internal fun MoreScreen(ui: NativeUi) {
    BmatPage {
        Section(stringResource(R.string.more_community))
        Panel {
            listOf(Page.Accounts, Page.Sign, Page.Wiki).forEach { page ->
                Preference(stringResource(page.title)) { ui.open(page) }
            }
        }
        Section(stringResource(R.string.more_app))
        Panel {
            listOf(Page.Settings, Page.Update, Page.Logs).forEach { page ->
                Preference(stringResource(page.title)) { ui.open(page) }
            }
            Preference(stringResource(R.string.onboarding_review)) { ui.welcome = true }
        }
    }
}

@Composable
internal fun SettingsScreen(ui: NativeUi) {
    val settings = ui.settings
    val scope = rememberCoroutineScope()
    var time by remember { mutableStateOf<String?>(null) }
    var captcha by remember { mutableStateOf(false) }
    val captchaMode = settings.optString("CaptchaMode", "local").let { if (it == "manual") "manual" else "local" }
    val sign = settings.optBoolean("Enabled", true)
    val schedule = settings.optBoolean("ScheduledRun")
    val scheduledTime = settings.optString("ScheduledTime", "08:00")
    val themes = listOf("system" to stringResource(R.string.theme_system), "light" to stringResource(R.string.theme_light),
        "dark" to stringResource(R.string.theme_dark))
    BmatPage {
        Section(stringResource(R.string.setting_appearance))
        Panel {
            Column(Modifier.padding(12.dp)) { Chips(themes, settings.optString("Theme", "system")) { ui.preference("Theme", it) } }
            Toggle(R.string.setting_glass, settings.optBoolean("GlassEffect", true)) { ui.preference("GlassEffect", it) }
        }
        Section(stringResource(R.string.setting_features))
        Panel {
            Toggle(R.string.setting_activity_enabled, settings.optBoolean("ActivityEnabled", true)) { ui.preference("ActivityEnabled", it) }
            Toggle(R.string.setting_sign_enabled, sign) { ui.preference("Enabled", it) }
            Toggle(R.string.setting_sign_bbs, settings.optBoolean("MiyousheBbsEnabled", true), enabled = sign) { ui.preference("MiyousheBbsEnabled", it) }
            Toggle(R.string.setting_sign_on_open, settings.optBoolean("RunOnStartup"), enabled = sign) { ui.preference("RunOnStartup", it) }
            Toggle(R.string.setting_sign_time, schedule, stringResource(R.string.setting_sign_time_hint), enabled = sign) { ui.preference("ScheduledRun", it) }
            if (schedule) Preference(stringResource(R.string.setting_schedule_time), value = scheduledTime) { time = scheduledTime }
            Preference(stringResource(R.string.settings_captcha_mode),
                detail = stringResource(if (captchaMode == "local") R.string.settings_captcha_local_hint else R.string.settings_captcha_manual_hint),
                value = stringResource(if (captchaMode == "local") R.string.settings_captcha_local else R.string.settings_captcha_manual)) {
                captcha = true
            }
        }
        Section(stringResource(R.string.setting_background))
        Panel {
            var resident by remember { mutableStateOf(NativePrefs.resident(ui.activity)) }
            Toggle(R.string.setting_background_resident, resident, stringResource(R.string.setting_background_hint)) { on ->
                resident = on
                BackgroundGuard.setResident(ui.activity, on)
                ui.engine.setResident(on)
            }
            var exempt by remember { mutableStateOf(batteryOptimizationIgnored(ui.activity)) }
            LaunchedEffect(Unit) {
                while (true) {
                    exempt = batteryOptimizationIgnored(ui.activity)
                    delay(2_000)
                }
            }
            Preference(stringResource(R.string.setting_battery),
                value = stringResource(if (exempt) R.string.setting_battery_ignored else R.string.setting_battery_pending)) {
                if (!exempt && !requestBatteryExemption(ui.activity)) ui.fail(IllegalStateException("无法打开电池优化设置"))
            }
        }
    }
    time?.let { value ->
        Sheet(stringResource(R.string.setting_schedule_time), { time = null }, footer = {
            Action(R.string.save, Modifier.fillMaxWidth(), enabled = Regex("([01][0-9]|2[0-3]):[0-5][0-9]").matches(value)) {
                scope.launch { attempt { ui.setPreference("ScheduledTime", value); time = null }.onFailure(ui::fail) }
            }
        }) { Field(R.string.setting_schedule_time, value, keyboard = KeyboardType.Text) { time = it.take(5) } }
    }
    if (captcha) CenterSheet(stringResource(R.string.settings_captcha_mode), { captcha = false }) {
        Chips(listOf("local" to stringResource(R.string.settings_captcha_local),
            "manual" to stringResource(R.string.settings_captcha_manual)), captchaMode) {
            ui.preference("CaptchaMode", it)
            captcha = false
        }
        Hint(stringResource(if (captchaMode == "local") R.string.settings_captcha_local_hint else R.string.settings_captcha_manual_hint))
    }
}

@Composable
internal fun UpdateScreen(ui: NativeUi) {
    val state = loadState<JSONObject>()
    val scope = rememberCoroutineScope()
    var channel by rememberSaveable { mutableStateOf(if ('-' in BuildConfig.VERSION_NAME) "beta" else "stable") }
    var busy by remember { mutableStateOf(false) }
    var prepared by remember { mutableStateOf(false) }

    fun update(task: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                attempt(task).onFailure { error ->
                    ui.message = when (error) {
                        is IllegalArgumentException -> NativeDiagnostics.sanitize(error.message.orEmpty())
                        else -> ui.activity.getString(R.string.operation_error)
                    }
                }
            } finally { busy = false }
        }
    }

    BmatPage {
        Panel {
            Preference(stringResource(R.string.current_version), value = BuildConfig.VERSION_NAME)
            Preference(stringResource(R.string.update_channel))
            Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                Chips(listOf("stable" to stringResource(R.string.update_stable), "beta" to stringResource(R.string.update_beta)), channel) {
                    if (!busy && channel != it) { channel = it; state.value = null; state.error = null; prepared = false }
                }
            }
        }
        Action(R.string.update_check, Modifier.fillMaxWidth(), enabled = !busy) {
            update {
                prepared = false
                state.value = null
                state.load { ui.engine.request(query("/api/updates/check", "platform" to "android", "channel" to channel)) }
            }
        }
        LoadInfo(state)
        state.value?.let { offer ->
            if (!offer.optBoolean("available")) Panel { Preference(stringResource(R.string.update_latest)) }
            else {
                Panel {
                    Preference(offer.optString("latestVersion"), offer.optString("notes").take(20_000))
                }
                if (offer.optString("downloadUrl").isNotBlank() && offer.optString("sha256").isNotBlank()) {
                    Action(if (prepared) R.string.update_install else R.string.update_download, Modifier.fillMaxWidth(), enabled = !busy) {
                        update {
                            if (!prepared) {
                                val result = withContext(Dispatchers.IO) { ui.activity.updater.download(offer) }
                                prepared = result.optBoolean("ready")
                            } else {
                                val result = withContext(Dispatchers.IO) { ui.activity.updater.install() }
                                if (result.optBoolean("permissionRequired")) ui.message = ui.activity.getString(R.string.update_permission)
                            }
                        }
                    }
                } else Hint(stringResource(R.string.update_asset_pending))
            }
        }
        if (busy && !state.loading) Hint(stringResource(R.string.loading))
    }
}

@Composable
internal fun LogsScreen(ui: NativeUi) {
    val logs = loadState<List<JSONObject>>()
    val scope = rememberCoroutineScope()
    var level by rememberSaveable { mutableStateOf("") }
    var keyword by remember { mutableStateOf("") }
    var paused by rememberSaveable { mutableStateOf(false) }
    var page by rememberSaveable { mutableIntStateOf(1) }
    var exporting by remember { mutableStateOf(false) }
    suspend fun reload() = logs.load { ui.engine.request("/api/logs").array("data").asReversed() }
    LaunchedEffect(ui, paused) {
        if (logs.value == null) reload()
        if (!paused) ui.activity.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) { reload(); delay(3_000) }
        }
    }
    val search = keyword.trim()
    val filtered = logs.value.orEmpty().filter { row ->
        (level.isBlank() || row.optString("level") == level) &&
            listOf("requestId", "module", "message").any { row.optString(it).contains(search, ignoreCase = true) }
    }
    val pageSize = 50
    val activePage = page.coerceAtMost(((filtered.size + pageSize - 1) / pageSize).coerceAtLeast(1))
    BmatPage {
        Field(R.string.logs_search, keyword) { keyword = it.take(120); page = 1 }
        Section(stringResource(R.string.logs_filter))
        val levels = listOf("DEBUG", "INFO", "SUCCESS", "WARNING", "ERROR", "CRITICAL")
        Chips(listOf("" to stringResource(R.string.logs_filter_all)) + levels.map { it to it }, level) { level = it; page = 1 }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            FlatAction(if (paused) R.string.logs_resume else R.string.logs_pause) { paused = !paused }
            FlatAction(R.string.refresh, enabled = !logs.loading) { scope.launch { reload() } }
        }
        Action(R.string.diagnostics_export, Modifier.fillMaxWidth(), enabled = !exporting) {
            exporting = true
            scope.launch {
                try {
                    attempt {
                        val result = ui.engine.request("/api/logs/export")
                        val native = withContext(Dispatchers.IO) { ui.engine.diagnostics.read() }
                        ui.activity.export("Better-MAS-Tools-Android.txt", result.optString("content") + "\n" + native)
                    }.onFailure(ui::fail)
                } finally { exporting = false }
            }
        }
        if (logs.value == null || logs.error != null) LoadInfo(logs, retry = { scope.launch { reload() } })
        if (logs.value != null && filtered.isEmpty()) Panel { Preference(stringResource(R.string.log_empty)) }
        if (filtered.size > pageSize) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            FlatAction(R.string.gacha_previous, enabled = activePage > 1) { page = activePage - 1 }
            Hint(stringResource(R.string.gacha_page, activePage), Modifier.padding(top = 13.dp))
            FlatAction(R.string.gacha_next, enabled = activePage * pageSize < filtered.size) { page = activePage + 1 }
        }
        if (filtered.isNotEmpty()) Panel {
            SelectionContainer {
                Column { filtered.drop((activePage - 1) * pageSize).take(pageSize).forEach { row ->
                    val detail = listOf("time", "level", "module", "requestId").map(row::optString)
                        .filter(String::isNotBlank).joinToString(" · ")
                    Preference(row.optString("message"), detail)
                } }
            }
        }
    }
}

@Composable
internal fun WikiScreen(ui: NativeUi) {
    val meta = loadState<JSONObject>()
    val results = loadState<List<JSONObject>>()
    val entry = loadState<JSONObject>()
    val scope = rememberCoroutineScope()
    var requested by remember { mutableStateOf<JSONObject?>(null) }
    var keyword by rememberSaveable { mutableStateOf("") }
    var searchAgain by remember { mutableIntStateOf(0) }
    var force by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(ui) { meta.load { ui.engine.request("/api/wiki/status").getJSONObject("data") } }
    LaunchedEffect(requested) {
        entry.clear()
        requested?.let { item ->
            entry.load {
                ui.engine.request(query("/api/wiki/entry", "kind" to item.optString("kind"), "id" to item.optString("id"))).getJSONObject("data")
            }
        }
    }
    LaunchedEffect(keyword, searchAgain) {
        results.clear()
        val term = keyword.trim()
        if (term.isNotBlank()) {
            delay(300)
            results.load { ui.engine.request(query("/api/wiki/search", "q" to term, "limit" to 25)).array("data") }
        }
    }
    BmatPage {
        Panel {
            meta.value?.let { data ->
                Preference(stringResource(R.string.wiki_index), data.optString("message"), data.optString("version"))
                data.optJSONArray("problems")?.strings().orEmpty().take(5).forEach { Hint(it, Modifier.padding(horizontal = 14.dp)) }
            }
            LoadInfo(meta, retry = { scope.launch { meta.load { ui.engine.request("/api/wiki/status").getJSONObject("data") } } })
            Toggle(R.string.wiki_force, force, enabled = !meta.loading) { force = it }
            FlatAction(R.string.wiki_sync, Modifier.fillMaxWidth(), enabled = !meta.loading) {
                scope.launch { meta.load { ui.engine.request("/api/wiki/sync", "POST", json("force" to force)).getJSONObject("data") } }
            }
        }
        Field(R.string.wiki_query, keyword) { keyword = it.take(80) }
        Action(R.string.wiki_search, Modifier.fillMaxWidth(), enabled = keyword.isNotBlank() && !results.loading) {
            searchAgain++
        }
        LoadInfo(results)
        if (results.value?.isEmpty() == true) Panel { Preference(stringResource(R.string.wiki_empty)) }
        results.value.orEmpty().forEach { item ->
            Panel {
                Row {
                    if (item.optString("icon").isNotBlank()) {
                        Artwork(ui.engine, null, Modifier.padding(8.dp).size(42.dp), item.optString("icon"))
                    }
                    Column(Modifier.weight(1f)) {
                        Preference(item.optString("name"), item.optString("subtitle")) { requested = item }
                    }
                }
            }
        }
    }
    requested?.let { item ->
        Sheet(item.optString("name"), { requested = null }) {
            LoadInfo(entry)
            entry.value?.let { full ->
                Hint(full.optString("subtitle"))
                if (full.optString("icon").isNotBlank()) Artwork(ui.engine, null, Modifier.size(72.dp), full.optString("icon"))
                full.optJSONArray("tags")?.strings().orEmpty().takeIf { it.isNotEmpty() }?.let { Hint(it.joinToString(" · ")) }
                full.array("sections").forEach { section ->
                    Text(section.optString("title"))
                    section.array("fields").forEach { field -> Preference(field.optString("label"), field.optString("value")) }
                    section.optJSONObject("table")?.let { table ->
                        val header = table.optJSONArray("columns")?.strings().orEmpty()
                        val rows = table.optJSONArray("rows")
                        repeat(rows?.length() ?: 0) { index ->
                            val fields = rows?.optJSONArray(index)?.strings().orEmpty()
                            Hint(fields.mapIndexed { column, value -> listOfNotNull(header.getOrNull(column), value).joinToString(" ") }.joinToString(" · "))
                        }
                    }
                }
            }
        }
    }
}
