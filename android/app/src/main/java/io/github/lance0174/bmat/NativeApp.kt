package io.github.lance0174.bmat

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.NavigationItem
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme

internal val chinaZone: ZoneId = ZoneId.of("Asia/Shanghai")

internal enum class Page(@StringRes val title: Int) {
    Home(R.string.app_home), Notes(R.string.app_notes), Gacha(R.string.app_gacha),
    Calendar(R.string.app_calendar), More(R.string.app_more), Accounts(R.string.app_accounts),
    EditAccount(R.string.app_edit_account), Sign(R.string.app_sign), Wiki(R.string.app_wiki),
    Settings(R.string.app_settings), Update(R.string.app_update), Logs(R.string.app_logs),
}

internal class NativeUi(val activity: NativeMainActivity, val engine: EmbeddedEngine, val scope: CoroutineScope) {
    private val stack = mutableStateListOf(Page.Home)
    val page: Page get() = stack.last()
    val canBack get() = stack.size > 1 || page != Page.Home
    var selectedAccount by mutableStateOf<JSONObject?>(null)
    var noteGame by mutableStateOf("")
    val noteSelections = mutableStateMapOf<String, String>()
    var noteOrder by mutableStateOf<List<String>>(emptyList())
    var eventDate by mutableStateOf<LocalDate?>(null)
    var settings by mutableStateOf(engine.settings.value)
        private set
    var welcome by mutableStateOf(false)
    var message by mutableStateOf<String?>(null)
    val calendar = LoadState<List<JSONObject>>()
    val activities = LoadState<List<JSONObject>>()
    val sign = LoadState<JSONObject>()
    val accounts = LoadState<List<JSONObject>>()

    suspend fun loadCalendar() = calendar.load { engine.request("/api/wiki/calendar-all").array("data") }
    suspend fun loadActivities(refresh: Boolean = false) = activities.load {
        engine.request("/api/activity", "POST", json("refresh" to refresh)).array("data")
    }
    suspend fun loadSign() = sign.load { engine.request("/api/status") }
    suspend fun loadAccounts() = accounts.load { engine.request("/api/accounts").array("data") }

    suspend fun reloadAccountData() {
        accounts.clear()
        activities.clear()
        sign.clear()
        loadAccounts()
    }

    fun main(page: Page) {
        if (this.page == page) return
        stack.clear()
        stack.add(page)
    }

    fun open(page: Page) {
        if (this.page != page) stack.add(page)
    }

    fun back() {
        if (stack.size > 1) stack.removeAt(stack.lastIndex) else main(Page.Home)
    }

    val pages: List<Page> get() = stack

    /** 进程重建后恢复页面栈；编辑页依赖内存中的账号对象，无法还原，退回上一页。 */
    fun restore(restored: List<Page>) {
        val target = restored.filter { it != Page.EditAccount }
        if (target.isEmpty() || target == stack) return
        stack.clear()
        stack.addAll(target)
    }

    fun fail(error: Throwable) {
        message = (error as? LocalRequestError)?.reason?.takeIf { it.isNotBlank() }
            ?: activity.getString(R.string.operation_error)
    }

    suspend fun setPreference(key: String, value: Any) = engine.setPreference(key, value)

    fun applySettings(value: JSONObject) { settings = value }

    fun preference(key: String, value: Any) {
        scope.launch { attempt { setPreference(key, value) }.onFailure(::fail) }
    }
}

private val primary = listOf(Page.Home, Page.Notes, Page.Gacha, Page.Calendar, Page.More)
private val navRes = listOf(R.string.app_home, R.string.nav_notes, R.string.nav_gacha, R.string.nav_calendar, R.string.app_more)
private val navPaths = listOf(
    "M4,10 L12,3 L20,10 L20,20 L15,20 L15,14 L9,14 L9,20 L4,20 Z",
    "M5,4 L19,4 L19,20 L5,20 Z M8,8 L16,8 M8,12 L16,12 M8,16 L13,16",
    "M12,3 L14.5,9.5 L21,12 L14.5,14.5 L12,21 L9.5,14.5 L3,12 L9.5,9.5 Z",
    "M4,6 L20,6 L20,20 L4,20 Z M8,3 L8,8 M16,3 L16,8 M4,10 L20,10 M8,15 L9,15 M14,15 L15,15",
    "M5,12 L7,12 M11,12 L13,12 M17,12 L19,12",
)
private val navigationIcons = navPaths.mapIndexed { index, path ->
    ImageVector.Builder("bmat-tab-$index", 24.dp, 24.dp, 24f, 24f)
        .addPath(PathParser().parsePathString(path).toNodes(), stroke = SolidColor(Color.Black), strokeLineWidth = 1.8f)
        .build()
}

@Composable
internal fun NativeApp(activity: NativeMainActivity, engine: EmbeddedEngine) {
    val scope = rememberCoroutineScope()
    // 进程被系统回收后重建时，Android 会带回过 Activity 的保存状态；把页面栈一起带回，
    // 免得冷启动后一律弹回首页，看起来像“扫码完 App 自己刷新了”。
    val restoredPages = rememberSaveable { mutableStateOf("") }
    val ui = remember {
        NativeUi(activity, engine, scope).apply {
            restore(restoredPages.value.split(',').mapNotNull { name -> Page.entries.firstOrNull { it.name == name } })
        }
    }
    SideEffect { restoredPages.value = ui.pages.joinToString(",") { it.name } }
    // 安卓 13 起前台服务的通知需要用户授权；没授权服务照样能跑，只是看不到通知。
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        BackgroundGuard.channel(activity)
        // 用户开过“后台常驻”就按偏好恢复，打开 App 即生效。
        BackgroundGuard.setResident(activity, NativePrefs.resident(activity), persist = false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    val startup by engine.startup.collectAsState()
    LaunchedEffect(startup) {
        if (startup is StartupState.Ready) engine.setResident(NativePrefs.resident(activity))
    }
    val settings by engine.settings.collectAsState()
    val systemDark = isSystemInDarkTheme()
    val dark = when (settings.optString("Theme")) { "dark" -> true; "light" -> false; else -> systemDark }
    val tinted = settings.optBoolean("GlassEffect", true)
    val colors = remember(dark, tinted) {
        if (dark) darkColorScheme(background = Color(0xff111821), surface = if (tinted) Color(0xff1b2532) else Color(0xff21242a),
            primary = Color(0xffa2c2ff), onPrimary = Color(0xff0c2248))
        else lightColorScheme(background = Color(0xffedf1f7), surface = if (tinted) Color(0xfff7faff) else Color.White,
            primary = Color(0xff184dad))
    }
    var diagnostics by remember { mutableStateOf<String?>(null) }
    val readDiagnostics = {
        scope.launch {
            diagnostics = withContext(Dispatchers.IO) {
                runCatching { engine.diagnostics.read() }.getOrDefault("")
            }
        }
    }
    LaunchedEffect(engine) {
        withFrameNanos { }
        engine.start()
    }
    SideEffect { ui.applySettings(settings) }
    LaunchedEffect(startup) {
        if (startup != StartupState.Ready) return@LaunchedEffect
        ui.welcome = !engine.settings.value.optBoolean("OnboardingDismissed")
        activity.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                engine.foreground()
                delay(30_000)
            }
        }
    }
    SideEffect {
        val bars = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        bars.isAppearanceLightStatusBars = !dark
        bars.isAppearanceLightNavigationBars = !dark
    }
    MiuixTheme(colors = colors) {
        Scaffold(Modifier.fillMaxSize(), contentWindowInsets = WindowInsets.safeDrawing) { padding ->
            Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
                if (startup == StartupState.Ready) NativeContent(ui)
                else StartupScreen(startup, retry = { scope.launch { engine.start() } }, diagnostics = { readDiagnostics() })
            }
        }
        diagnostics?.let { report ->
            Sheet(stringResource(R.string.diagnostics_title), close = { diagnostics = null },
                footer = { Action(R.string.diagnostics_export, Modifier.fillMaxWidth()) { activity.export("Better-MAS-Tools-startup.txt", report) } }) {
                Hint(report.takeLast(40_000).ifBlank { stringResource(R.string.diagnostics_empty) })
            }
        }
        if (ui.welcome) WelcomeSheet(ui)
        ui.message?.let { message ->
            Sheet(message, close = { ui.message = null }, footer = { Action(R.string.confirm, Modifier.fillMaxWidth()) { ui.message = null } }) { }
        }
    }
}

@Composable
private fun StartupScreen(state: StartupState, retry: () -> Unit, diagnostics: () -> Unit) {
    val failed = state == StartupState.Failed
    val stage = when (state) {
        StartupState.Preparing -> R.string.startup_preparing
        StartupState.Interpreter -> R.string.startup_interpreter
        StartupState.Storage -> R.string.startup_storage
        else -> R.string.startup_error_detail
    }
    Box(Modifier.fillMaxSize().padding(20.dp), contentAlignment = Alignment.Center) {
        Panel {
            Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
                if (!failed) CircularProgressIndicator(size = 32.dp)
                Text(stringResource(if (failed) R.string.startup_error else R.string.startup_title), style = MiuixTheme.textStyles.title2)
                Hint(stringResource(stage))
                if (failed) Action(R.string.retry, Modifier.fillMaxWidth(), onClick = retry)
                FlatAction(R.string.startup_diagnostics, onClick = diagnostics)
            }
        }
    }
}

@Composable
private fun WelcomeSheet(ui: NativeUi) {
    var saving by remember { mutableStateOf(false) }
    fun dismiss(accounts: Boolean) {
        if (saving) return
        saving = true
        ui.scope.launch {
            attempt { ui.setPreference("OnboardingDismissed", true) }.onSuccess {
                ui.welcome = false
                if (accounts) ui.open(Page.Accounts)
            }.onFailure(ui::fail)
            saving = false
        }
    }
    Sheet(stringResource(R.string.onboarding_title), close = { dismiss(false) }, footer = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FlatAction(R.string.onboarding_skip, Modifier.weight(1f), !saving) { dismiss(false) }
            Action(R.string.app_accounts, Modifier.weight(1f), !saving) { dismiss(true) }
        }
    }) { Hint(stringResource(R.string.onboarding_detail)) }
}

@Composable
private fun NativeContent(ui: NativeUi) {
    BackHandler(ui.canBack) { ui.back() }
    val pageState = rememberSaveableStateHolder()
    Column(Modifier.fillMaxSize()) {
        ScreenTitle(ui)
        Box(Modifier.weight(1f)) {
            val screen = ui.page
            if (screen == Page.EditAccount) EditAccountScreen(ui)
            else pageState.SaveableStateProvider(screen.name) {
                when (screen) {
                    Page.Home -> HomeScreen(ui)
                    Page.Notes -> NotesScreen(ui)
                    Page.Gacha -> GachaScreen(ui)
                    Page.Calendar -> CalendarScreen(ui)
                    Page.More -> MoreScreen(ui)
                    Page.Accounts -> AccountsScreen(ui)
                    Page.EditAccount -> Unit
                    Page.Sign -> SignScreen(ui)
                    Page.Wiki -> WikiScreen(ui)
                    Page.Settings -> SettingsScreen(ui)
                    Page.Update -> UpdateScreen(ui)
                    Page.Logs -> LogsScreen(ui)
                }
            }
        }
        if (ui.page in primary) {
            val items = navRes.zip(navigationIcons).map { (label, icon) -> NavigationItem(stringResource(label), icon) }
            NavigationBar(items, primary.indexOf(ui.page), { ui.main(primary[it]) }, color = MiuixTheme.colorScheme.surface, defaultWindowInsetsPadding = false)
        }
    }
}

@Composable
private fun ScreenTitle(ui: NativeUi) {
    val page = ui.page
    val title = if (page == Page.EditAccount && ui.selectedAccount == null) R.string.app_new_account else page.title
    Row(Modifier.fillMaxWidth().heightIn(min = if (page == Page.Home) 70.dp else 56.dp).padding(horizontal = 11.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (page !in primary) FlatAction(R.string.go_back) { ui.activity.onBackPressedDispatcher.onBackPressed() }
        Column(Modifier.weight(1f).padding(start = 5.dp)) {
            if (page == Page.Home) Hint(LocalDate.now(chinaZone).format(DateTimeFormatter.ofPattern("M月d日 · E", Locale.SIMPLIFIED_CHINESE)))
            Text(stringResource(title), style = if (page in primary) MiuixTheme.textStyles.title2 else MiuixTheme.textStyles.title3)
        }
        if (page == Page.Home) FlatAction(R.string.app_accounts) { ui.open(Page.Accounts) }
    }
}
