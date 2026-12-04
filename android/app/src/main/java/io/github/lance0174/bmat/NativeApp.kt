package io.github.lance0174.bmat

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import org.json.JSONArray
import org.json.JSONObject
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.icons.useful.Back
import top.yukonga.miuix.kmp.icon.icons.useful.Settings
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
    var accountDeleteUid by mutableStateOf<String?>(null)
    var noteGame by mutableStateOf("")
    val noteSelections = mutableStateMapOf<String, String>()
    var noteOrder by mutableStateOf<List<String>>(emptyList())
    var noteOrdering by mutableStateOf(false)
    var noteOrderAvail by mutableStateOf(false)
    private val uiPrefs = activity.getSharedPreferences("bmat-ui", android.content.Context.MODE_PRIVATE)
    var notesHidden by mutableStateOf(uiPrefs.getStringSet("notesHidden", emptySet()).orEmpty().toSet())

    fun setNoteHidden(key: String, hidden: Boolean) {
        notesHidden = if (hidden) notesHidden + key else notesHidden - key
        uiPrefs.edit().putStringSet("notesHidden", notesHidden.toMutableSet()).apply()
    }
    var eventDate by mutableStateOf<LocalDate?>(null)
    var settings by mutableStateOf(engine.settings.value)
        private set
    var welcome by mutableStateOf(false)
    var message by mutableStateOf<String?>(null)
    val calendar = LoadState<List<JSONObject>>()
    val activities = LoadState<List<JSONObject>>()
    val sign = LoadState<JSONObject>()
    val accounts = LoadState<List<JSONObject>>()

    init {
        // 便笺是启动后的慢接口。先渲染上次成功快照，再在后台刷新；
        // 卡片自带“更新于”时间，用户能看到数据新鲜度。
        val raw = uiPrefs.getString("activities-cache-v1", null)
        val savedAt = uiPrefs.getLong("activities-cache-at", 0L)
        if (!raw.isNullOrBlank() && System.currentTimeMillis() - savedAt in 0..(12L * 60 * 60 * 1000)) {
            runCatching {
                val array = JSONArray(raw)
                buildList {
                    for (index in 0 until array.length()) add(array.getJSONObject(index))
                }
            }.onSuccess { if (it.isNotEmpty()) activities.value = it }
        }
    }

    private fun saveActivities(items: List<JSONObject>) {
        runCatching {
            val array = JSONArray()
            items.forEach { array.put(it) }
            uiPrefs.edit()
                .putString("activities-cache-v1", array.toString())
                .putLong("activities-cache-at", System.currentTimeMillis())
                .apply()
        }
    }

    suspend fun loadCalendar() = calendar.load { engine.request("/api/wiki/calendar-all").array("data") }
    suspend fun loadActivities(refresh: Boolean = false) = activities.load {
        engine.request("/api/activity", "POST", json("refresh" to refresh)).array("data").also(::saveActivities)
    }
    suspend fun loadSign() = sign.load { engine.request("/api/status") }
    suspend fun loadAccounts() = accounts.load { engine.request("/api/accounts?probe=0").array("data") }

    /** 先展示本地状态，再在后台补在线校验结果；不阻塞页面加载。 */
    suspend fun refreshAccountStatus() {
        val fresh = engine.request("/api/accounts?probe=1").array("data")
        val current = accounts.value
        if (current == null) {
            accounts.value = fresh
            return
        }
        val freshByUid = fresh.associateBy { it.optString("uid") }
        accounts.value = current.map { item ->
            val updated = freshByUid[item.optString("uid")] ?: return@map item
            JSONObject(item.toString()).apply {
                updated.optJSONObject("credentialStatus")?.let { put("credentialStatus", it) }
            }
        }
    }

    suspend fun reloadAccountData() {
        accounts.clear()
        activities.clear()
        uiPrefs.edit().remove("activities-cache-v1").remove("activities-cache-at").apply()
        sign.clear()
        loadAccounts()
        scope.launch { runCatching { refreshAccountStatus() } }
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
        if (dark) darkColorScheme(background = Color(0xff0A1018), surface = if (tinted) Color(0xff18212D) else Color(0xff1E2430),
            primary = Color(0xff9CC2FF), onPrimary = Color(0xff0A1E3C),
            primaryContainer = Color(0xff22354E), onPrimaryContainer = Color(0xffD8E6FF),
            secondaryContainer = Color(0xff243040), onSecondaryContainer = Color(0xffD6E2F5),
            secondaryVariant = Color(0xff2A3646), onSecondaryVariant = Color(0xffD6E2F5))
        else lightColorScheme(background = Color(0xffEFF3FA), surface = if (tinted) Color(0xffFBFDFF) else Color.White,
            primary = Color(0xff1C54B2), onPrimary = Color.White,
            primaryContainer = Color(0xffDCE8FB), onPrimaryContainer = Color(0xff10294D),
            secondaryContainer = Color(0xffEDF1F9), onSecondaryContainer = Color(0xff1B2B45),
            secondaryVariant = Color(0xffEDF1F9), onSecondaryVariant = Color(0xff1B2B45))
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
        // 便笺接口要串行访问多个社区，提前在应用级作用域预热；首页/便笺页
        // 只负责展示，不再因为切页把正在进行的请求取消掉。已有上次快照时
        // 也照常后台刷新，页面先显示缓存，不闪加载态。
        if (ui.settings.optBoolean("ActivityEnabled", true)) {
            scope.launch { ui.loadActivities() }
        }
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
        Scaffold(Modifier.fillMaxSize(), contentWindowInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout)) { padding ->
            Box(Modifier.fillMaxSize()
                .background(Brush.verticalGradient(BmatStyle.background(dark)))
                .padding(padding).consumeWindowInsets(padding)) {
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
            Column(Modifier.fillMaxWidth().padding(18.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(13.dp)) {
                if (!failed) CircularProgressIndicator(size = 32.dp)
                Text(stringResource(if (failed) R.string.startup_error else R.string.startup_title),
                    style = MiuixTheme.textStyles.title2, textAlign = TextAlign.Center)
                Text(stringResource(stage), Modifier.fillMaxWidth(), textAlign = TextAlign.Center,
                    style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceSecondary)
                if (failed) Action(R.string.retry, onClick = retry)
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
    CenterSheet(stringResource(R.string.onboarding_title), close = { dismiss(false) }, footer = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DialogAction(R.string.onboarding_skip, Modifier.weight(1f), enabled = !saving) { dismiss(false) }
            DialogAction(R.string.app_accounts, Modifier.weight(1f), primary = true, enabled = !saving) { dismiss(true) }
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
            Box(Modifier.fillMaxWidth().height(BmatStyle.hairline)
                .background(MiuixTheme.colorScheme.onSurface.copy(alpha = 0.06f)))
            BottomBar(primary.indexOf(ui.page)) { ui.main(primary[it]) }
        }
    }
}

@Composable
private fun BottomBar(current: Int, onSelect: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().background(MiuixTheme.colorScheme.surface).height(56.dp),
        verticalAlignment = Alignment.CenterVertically) {
        navRes.forEachIndexed { index, label ->
            val selected = index == current
            val scale by animateFloatAsState(
                targetValue = if (selected) 1.20f else 1f,
                animationSpec = spring(dampingRatio = 0.42f, stiffness = 900f),
                label = "tabScale",
            )
            Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).clickable { onSelect(index) }
                .padding(vertical = 3.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(navigationIcons[index], stringResource(label),
                    modifier = Modifier.size(21.dp).graphicsLayer { scaleX = scale; scaleY = scale },
                    tint = if (selected) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurfaceSecondary.copy(alpha = 0.82f))
                Spacer(Modifier.height(2.dp))
                Text(stringResource(label), color = if (selected) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurfaceSecondary,
                    style = MiuixTheme.textStyles.body2.copy(fontSize = 10.sp, fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal))
                Spacer(Modifier.height(3.dp))
                Box(Modifier.size(4.dp).clip(CircleShape)
                    .background(if (selected) MiuixTheme.colorScheme.primary else Color.Transparent))
            }
        }
    }
}

@Composable
private fun ScreenTitle(ui: NativeUi) {
    val page = ui.page
    val title = if (page == Page.EditAccount && ui.selectedAccount == null) R.string.app_new_account else page.title
    Row(Modifier.fillMaxWidth().padding(bottom = 6.dp).heightIn(min = if (page == Page.Home) 72.dp else 58.dp).padding(horizontal = BmatStyle.pageHorizontal),
        horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (page !in primary) {
            Box(Modifier.size(40.dp).clip(RoundedCornerShape(50))
                .background(MiuixTheme.colorScheme.onSurface.copy(alpha = 0.06f))
                .clickable(role = Role.Button) { ui.activity.onBackPressedDispatcher.onBackPressed() },
                contentAlignment = Alignment.Center) {
                ChevronBack(Modifier.size(22.dp), tint = MiuixTheme.colorScheme.primary)
            }
        }
        Column(Modifier.weight(1f).padding(start = 5.dp)) {
            if (page == Page.Home) Hint(LocalDate.now(chinaZone).format(DateTimeFormatter.ofPattern("M月d日 · E", Locale.SIMPLIFIED_CHINESE)))
            Text(stringResource(title), style = if (page in primary) MiuixTheme.textStyles.title2 else MiuixTheme.textStyles.title3)
        }
        if (page == Page.Home) FlatAction(R.string.app_accounts) { ui.open(Page.Accounts) }
        if (page == Page.EditAccount && ui.selectedAccount != null) {
            FlatAction(R.string.account_delete, color = Color(0xFFFF3B30)) {
                ui.accountDeleteUid = ui.selectedAccount?.optString("uid")
            }
        }
        if (page == Page.Notes && ui.noteOrderAvail) {
            Box(Modifier.size(40.dp).offset(y = 2.dp).clip(RoundedCornerShape(50))
                .background(MiuixTheme.colorScheme.onSurface.copy(alpha = 0.06f))
                .clickable(role = Role.Button) { ui.noteOrdering = true }, contentAlignment = Alignment.Center) {
                Icon(MiuixIcons.Useful.Settings, stringResource(R.string.notes_order),
                    modifier = Modifier.size(21.dp), tint = MiuixTheme.colorScheme.primary)
            }
        }
    }
}
