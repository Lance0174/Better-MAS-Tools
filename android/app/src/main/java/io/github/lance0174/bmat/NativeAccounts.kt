package io.github.lance0174.bmat

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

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
internal fun roleDetail(role: JSONObject): String = listOf(role.optString("game"), role.optString("server"), role.optString("roleUid"))
    .filter(String::isNotBlank).distinct().joinToString(" · ")

private data class AccountRoleChoices(val roles: List<JSONObject>, val warnings: List<String>)

@Composable
internal fun AccountsScreen(ui: NativeUi) {
    var menu by remember { mutableStateOf<JSONObject?>(null) }
    var deleting by remember { mutableStateOf<JSONObject?>(null) }
    var busy by remember { mutableStateOf(false) }
    val accounts = ui.accounts.value.orEmpty()
    LaunchedEffect(ui) { if (ui.accounts.value == null) ui.loadAccounts() }

    fun change(path: String, body: JSONObject) {
        if (busy) return
        busy = true
        menu = null
        deleting = null
        ui.scope.launch {
            try {
                attempt {
                    ui.engine.request("/api/accounts/$path", "POST", body)
                    ui.reloadAccountData()
                }.onFailure(ui::fail)
            } finally { busy = false }
        }
    }

    BmatPage {
        Section(stringResource(R.string.account_count, accounts.size)) {
            Action(R.string.app_new_account, enabled = !busy) { ui.selectedAccount = null; ui.open(Page.EditAccount) }
        }
        LoadInfo(ui.accounts, retry = { ui.scope.launch { ui.loadAccounts() } })
        if (accounts.isEmpty() && ui.accounts.value != null) Panel { Preference(stringResource(R.string.account_none)) }
        accounts.forEach { account ->
            val platforms = Community.entries.filter { it.bound(account) }.map { stringResource(it.label) }.joinToString(" · ")
            Panel {
                Preference(account.accountName(), platforms.ifBlank { stringResource(R.string.account_unbound) },
                    value = if (account.optJSONObject("data")?.optBoolean("Enabled") == false) stringResource(R.string.disabled) else "") {
                    if (!busy) { ui.selectedAccount = account; ui.open(Page.EditAccount) }
                }
                FlatAction(R.string.account_options, Modifier.padding(horizontal = 8.dp), enabled = !busy) { menu = account }
            }
        }
    }
    menu?.let { account ->
        val ids = accounts.map { it.optString("uid") }
        val index = ids.indexOf(account.optString("uid"))
        fun move(delta: Int) {
            val target = index + delta
            if (index !in ids.indices || target !in ids.indices) return
            val order = ids.toMutableList().apply { add(target, removeAt(index)) }
            change("reorder", json("order" to JSONArray(order)))
        }
        Sheet(account.accountName(), close = { menu = null }) {
            FlatAction(R.string.account_move_up, Modifier.fillMaxWidth(), enabled = index > 0) { move(-1) }
            FlatAction(R.string.account_move_down, Modifier.fillMaxWidth(), enabled = index in 0 until ids.lastIndex) { move(1) }
            FlatAction(R.string.account_delete, Modifier.fillMaxWidth()) { menu = null; deleting = account }
        }
    }
    deleting?.let { account ->
        ConfirmSheet(stringResource(R.string.account_delete), stringResource(R.string.account_delete_detail, account.accountName()),
            R.string.delete, { deleting = null }) { change("delete", json("accountId" to account.optString("uid"))) }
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
    val roles = loadState<AccountRoleChoices>()
    val dirty = name != savedName || enabled != savedEnabled
    val bound = Community.entries.filter { it.roles && it.bound(account) }

    fun leave() {
        if (busy) return
        if (dirty) discard = true else ui.back()
    }
    BackHandler { leave() }

    fun persist(community: Community? = null) {
        if (busy) return
        if (name.isBlank()) { ui.message = context.getString(R.string.account_name_required); return }
        busy = true
        val newName = name.trim()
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
                    savedName = newName
                    savedEnabled = newEnabled
                    name = newName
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
                    Field(R.string.account_name, name) { if (!busy) name = it.take(80) }
                    Preference(stringResource(R.string.account_role_name), stringResource(R.string.account_role_hint)) {
                        choosing = true
                        if (roles.value == null && uid.isNotBlank()) discover()
                    }
                }
                Toggle(R.string.account_enabled, enabled, enabled = !busy) { enabled = it }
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
            enabled = !busy && name.isNotBlank()) { persist() }
    }
    if (choosing) Sheet(stringResource(R.string.account_role_name), { choosing = false }) {
        LoadInfo(roles)
        val choices = roles.value
        choices?.warnings.orEmpty().forEach { Hint(it) }
        choices?.roles.orEmpty().forEach { role ->
            Preference(roleName(role), roleDetail(role)) { name = roleName(role).take(80); choosing = false }
            val roleUid = role.optString("roleUid")
            if (roleUid != roleName(role)) {
                FlatAction(R.string.account_role_use_uid) { name = roleUid.take(80); choosing = false }
            }
        }
        if (!roles.loading && choices?.roles.isNullOrEmpty() && choices?.warnings.isNullOrEmpty()) {
            Hint(stringResource(if (bound.isEmpty()) R.string.account_roles_empty else R.string.account_roles_unavailable))
        }
        if (bound.isNotEmpty()) FlatAction(R.string.account_role_discover, enabled = !roles.loading) { discover() }
    }
    if (discard) ConfirmSheet(stringResource(R.string.account_discard), stringResource(R.string.account_discard_detail),
        R.string.discard, { discard = false }) { discard = false; ui.back() }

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
