package io.github.lance0174.bmat

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal enum class Community(val route: String, val token: String, @StringRes val label: Int, val roles: Boolean = true) {
    Skland("skland", "SklandToken", R.string.community_skland),
    Miyoushe("miyoushe", "MiyousheToken", R.string.community_miyoushe),
    Kuro("kuro", "KuroToken", R.string.community_kuro),
    Taygedo("taygedo", "TaygedoToken", R.string.community_taygedo),
    Jiaojiaojiao("jiaojiaojiao", "JiaojiaojiaoToken", R.string.community_jiaojiaojiao, false),
    CloudGenshin("", "CloudGenshinToken", R.string.community_cloud_genshin, false);

    fun bound(account: JSONObject): Boolean =
        if (this == Jiaojiaojiao) account.optBoolean("jiaojiaojiaoConfigured")
        else account.optJSONObject("data")?.optString(token)?.isNotBlank() == true
}

internal fun JSONObject.accountName(): String = optJSONObject("data")?.optString("Name").orEmpty()
internal fun roleName(role: JSONObject): String = role.optString("roleName").ifBlank { role.optString("roleUid") }
internal fun roleDetail(role: JSONObject): String = listOf(role.optString("game"), serverLabel(role.optString("server")), role.optString("roleUid"))
    .filter(String::isNotBlank).distinct().joinToString(" · ")

private data class AccountRoleChoices(val roles: List<JSONObject>, val warnings: List<String>)

@Composable
private fun RoleRow(role: JSONObject, current: String, useName: () -> Unit, useUid: () -> Unit) {
    val label = roleName(role)
    val uid = role.optString("roleUid")
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
        .background(MiuixTheme.colorScheme.onSurface.copy(alpha = 0.045f))
        .clickable(role = Role.Button, onClick = useName)
        .padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Hint(roleDetail(role))
        }
        if (uid.isNotBlank() && uid != label) {
            Box(Modifier.clip(RoundedCornerShape(50))
                .background(MiuixTheme.colorScheme.primary.copy(alpha = 0.10f))
                .clickable(role = Role.Button, onClick = useUid)
                .padding(horizontal = 10.dp, vertical = 5.dp)) {
                Text(stringResource(R.string.account_role_use_uid_short), color = MiuixTheme.colorScheme.primary,
                    style = MiuixTheme.textStyles.footnote2, fontWeight = FontWeight.Medium)
            }
        } else if (current == label) {
            Text("✓", color = MiuixTheme.colorScheme.primary, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun CommunityTag(label: String, state: String) {
    val background = when (state) {
        "valid" -> Color(0xFF149C55)
        "invalid", "incomplete" -> Color(0xFFD92D20)
        else -> Color(0xFF8E8E93)
    }
    Text(label,
        Modifier.clip(RoundedCornerShape(50)).background(background)
            .padding(horizontal = 5.dp, vertical = 1.dp),
        style = MiuixTheme.textStyles.footnote2, color = Color.White, fontWeight = FontWeight.Medium)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AccountsScreen(ui: NativeUi) {
    var pending by remember { mutableStateOf("") }
    val accounts = ui.accounts.value.orEmpty()
    LaunchedEffect(ui) {
        ui.loadAccounts()
        runCatching { ui.refreshAccountStatus() }
    }

    fun toggle(account: JSONObject, on: Boolean) {
        val uid = account.optString("uid")
        if (pending == uid) return
        val list = ui.accounts.value ?: return
        val previous = account.optJSONObject("data")?.optBoolean("Enabled", true) ?: true
        fun render(value: Boolean) {
            ui.accounts.value = list.map { item ->
                if (item.optString("uid") != uid) item
                else JSONObject(item.toString()).also { it.optJSONObject("data")?.put("Enabled", value) }
            }
        }
        render(on)
        pending = uid
        ui.scope.launch {
            try {
                val result = attempt {
                    ui.engine.request("/api/accounts/update", "POST",
                        json("accountId" to uid, "data" to json("Enabled" to on)))
                }
                result.onFailure { error ->
                    render(previous)
                    ui.fail(error)
                }
                if (result.isSuccess && on) {
                    pending = ""
                    runCatching { ui.refreshAccountStatus() }
                }
            } finally { if (pending == uid) pending = "" }
        }
    }

    BmatPage {
        Section(stringResource(R.string.account_count, accounts.size)) {
            Action(R.string.app_new_account) { ui.selectedAccount = null; ui.open(Page.EditAccount) }
        }
        LoadInfo(ui.accounts, retry = { ui.scope.launch { ui.loadAccounts() } })
        if (accounts.isEmpty() && ui.accounts.value != null) Panel { Preference(stringResource(R.string.account_none)) }
        accounts.forEach { account ->
            val disabled = account.optJSONObject("data")?.optBoolean("Enabled") == false
            val statuses = account.optJSONObject("credentialStatus")
            val labels = Community.entries.filter { it.bound(account) }.map { it to stringResource(it.label) }
            Panel {
                Preference(account.accountName(),
                    minHeight = 70.dp,
                    detailContent = {
                        if (labels.isEmpty()) {
                            Hint(stringResource(R.string.account_unbound))
                        } else {
                            FlowRow(modifier = Modifier.offset(y = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                labels.forEach { (platform, label) ->
                                    val state = if (disabled) "invalid" else statuses?.optString(platform.token).orEmpty()
                                    CommunityTag(label, state)
                                }
                            }
                        }
                    },
                    trailing = {
                        Switch(checked = !disabled, onCheckedChange = { on -> toggle(account, on) })
                    }, quiet = true) {
                    ui.selectedAccount = account; ui.open(Page.EditAccount)
                }
            }
        }
    }
}

@Composable
internal fun EditAccountScreen(ui: NativeUi) {
    val initial = ui.selectedAccount
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val context = ui.activity
    var uid by remember { mutableStateOf(initial?.optString("uid").orEmpty()) }
    val account = ui.accounts.value.orEmpty().firstOrNull { it.optString("uid") == uid } ?: initial ?: JSONObject()
    var name by remember { mutableStateOf(account.accountName()) }
    var savedName by remember { mutableStateOf(name) }
    var enabled by remember { mutableStateOf(account.optJSONObject("data")?.optBoolean("Enabled", true) ?: true) }
    var savedEnabled by remember { mutableStateOf(enabled) }
    var current by remember { mutableStateOf<Community?>(null) }
    var manual by remember { mutableStateOf<Community?>(null) }
    var choosing by remember { mutableStateOf(false) }
    var discard by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var nameError by remember { mutableStateOf(false) }
    val shake = remember { Animatable(0f) }
    val roles = loadState<AccountRoleChoices>()
    val dirty = name != savedName || enabled != savedEnabled
    val bound = Community.entries.filter { it.roles && it.bound(account) }

    fun manage(path: String, body: JSONObject, after: () -> Unit) {
        if (busy) return
        busy = true
        ui.accountDeleteUid = null
        scope.launch {
            try {
                val result = attempt {
                    ui.engine.request("/api/accounts/$path", "POST", body)
                    ui.reloadAccountData()
                }
                result.onFailure(ui::fail)
                if (result.isSuccess) after()
            } finally { busy = false }
        }
    }

    fun rejectName() {
        nameError = true
        scope.launch {
            shake.snapTo(0f)
            repeat(3) {
                shake.animateTo(6f, tween(55))
                shake.animateTo(-6f, tween(110))
            }
            shake.animateTo(0f, tween(55))
        }
    }

    fun leave() {
        if (busy) return
        if (dirty) discard = true else ui.back()
    }
    BackHandler { leave() }

    fun persist(community: Community? = null) {
        if (busy) return
        val typed = name.trim()
        if (community == null && typed.isBlank()) {
            rejectName()
            return
        }
        busy = true
        val newName = typed.ifBlank { context.getString(R.string.account_new_default) }
        val keepBlank = typed.isBlank()
        val newEnabled = enabled
        scope.launch {
            try {
                attempt {
                    if (uid.isBlank()) {
                        val created = ui.engine.request("/api/accounts", "POST", json("Name" to newName, "Enabled" to newEnabled))
                            .getJSONObject("data")
                        uid = created.getString("uid")
                        ui.selectedAccount = created
                    } else {
                        ui.engine.request("/api/accounts/update", "POST",
                            json("accountId" to uid, "data" to json("Name" to newName, "Enabled" to newEnabled)))
                    }
                    savedName = if (keepBlank) "" else newName
                    savedEnabled = newEnabled
                    name = if (keepBlank) "" else newName
                    ui.reloadAccountData()
                    if (community == null) ui.back()
                    else if (community == Community.CloudGenshin) manual = community else current = community
                }.onFailure(ui::fail)
            } finally { busy = false }
        }
    }

    fun discover() {
        if (roles.loading || uid.isBlank() || bound.isEmpty()) return
        scope.launch {
            roles.load {
                val linked = coroutineScope {
                    bound.map { community ->
                        async {
                            val platform = context.getString(community.label)
                            attempt {
                                val result = ui.engine.request("/api/accounts/roles", "POST", json("accountId" to uid, "platform" to platform))
                                AccountRoleChoices(result.array("data"), result.optJSONArray("warnings")?.strings().orEmpty())
                            }.getOrElse { error ->
                                val reason = (error as? LocalRequestError)?.reason.orEmpty()
                                    .ifBlank { context.getString(R.string.load_error) }
                                AccountRoleChoices(emptyList(), listOf(context.getString(R.string.account_role_error, platform, reason)))
                            }
                        }
                    }.awaitAll()
                }
                val discovered = linked.flatMap { it.roles }.filter { it.optString("roleUid").isNotBlank() }
                    .distinctBy { Triple(it.optString("game"), it.optString("server"), it.optString("roleUid")) }
                AccountRoleChoices(discovered, linked.flatMap { it.warnings }.distinct())
            }
        }
    }

    Column {
        BmatPage(Modifier.weight(1f)) {
            Panel {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Field(R.string.account_name, name,
                        modifier = Modifier.offset(x = shake.value.dp), error = nameError) {
                        if (!busy) {
                            name = it.take(80)
                            if (it.isNotBlank()) nameError = false
                        }
                    }
                    Preference(stringResource(R.string.account_role_name), stringResource(R.string.account_role_hint)) {
                        choosing = true
                        if (roles.value == null && uid.isNotBlank()) discover()
                    }
                }
            }
            Section(stringResource(R.string.account_links))
            Panel {
                Community.entries.forEach { platform ->
                    Preference(stringResource(platform.label), value = stringResource(if (platform.bound(account)) R.string.account_bound else R.string.account_unbound)) {
                        if (!busy) {
                            if (uid.isBlank()) persist(platform)
                            else if (platform == Community.CloudGenshin) manual = platform
                            else current = platform
                        }
                    }
                }
            }
        }
        Action(R.string.save, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            enabled = !busy) { persist() }
    }
    if (choosing) CenterSheet(stringResource(R.string.account_role_name), { choosing = false }) {
        Hint(stringResource(R.string.account_role_pick_hint))
        LoadInfo(roles)
        val choices = roles.value
        val warnings = choices?.warnings.orEmpty()
        if (warnings.isNotEmpty()) {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                .background(Color(0x14D92D20)).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                warnings.forEach {
                    Text(it, style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurface.copy(alpha = 0.72f))
                }
            }
        }
        val roleList = choices?.roles.orEmpty()
        if (roleList.isNotEmpty()) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                roleList.forEach { role ->
                    RoleRow(role, name,
                        useName = { name = roleName(role).take(80); choosing = false },
                        useUid = { name = role.optString("roleUid").take(80); choosing = false })
                }
            }
        }
        if (!roles.loading && roleList.isEmpty() && warnings.isEmpty()) {
            Hint(stringResource(if (bound.isEmpty()) R.string.account_roles_empty else R.string.account_roles_unavailable))
        }
        if (bound.isNotEmpty()) TintAction(R.string.account_role_discover, Modifier.fillMaxWidth(), enabled = !roles.loading) { discover() }
    }
    if (discard) ConfirmSheet(stringResource(R.string.account_discard), stringResource(R.string.account_discard_detail),
        R.string.discard, close = { discard = false }, accept = { discard = false; ui.back() }, danger = true)
    if (ui.accountDeleteUid == uid) ConfirmSheet(stringResource(R.string.account_delete),
        stringResource(R.string.account_delete_detail, account.accountName()),
        R.string.delete, close = { ui.accountDeleteUid = null }, danger = true,
        accept = { manage("delete", json("accountId" to uid)) { ui.selectedAccount = null; ui.back() } })

    fun boundChanged() {
        current = null
        manual = null
        roles.clear()
        scope.launch { attempt { ui.reloadAccountData() }.onFailure(ui::fail) }
    }
    current?.let { platform ->
        CommunityLogin(ui, platform, uid, close = { current = null },
            manual = { current = null; manual = platform }, saved = ::boundChanged)
    }
    manual?.let { platform -> ManualCredential(ui, platform, uid, platform.bound(account), { manual = null }, ::boundChanged) }
}
