package io.github.lance0174.bmat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import org.json.JSONObject

@Composable
internal fun SignSummary(status: JSONObject?, open: () -> Unit) {
    val today = status?.optString("today").orEmpty()
    val groups = status?.optJSONObject("results")
    val accounts = groups?.keys()?.asSequence()?.flatMap { groups.array(it) }?.toList().orEmpty()
    var done = 0
    var failed = 0
    var pending = 0
    accounts.forEach { account ->
        val games = account.array("games")
        if (games.isEmpty()) pending++
        games.forEach { game ->
            game.array("details").ifEmpty { listOf(game) }.forEach { step ->
                when {
                    today.isBlank() || !game.optString("signedAt").startsWith(today) -> pending++
                    step.optString("status") in setOf("成功", "已签到") -> done++
                    else -> failed++
                }
            }
        }
    }
    Panel {
        Preference(stringResource(R.string.today_sign), value = if (status?.optBoolean("running") == true)
            stringResource(R.string.sign_executing) else "", onClick = open)
        Row(Modifier.fillMaxWidth().padding(horizontal = 7.dp, vertical = 2.dp)) {
            listOf(R.string.sign_done to done, R.string.sign_action to failed, R.string.sign_pending to pending)
                .forEach { (label, value) ->
                    Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                        .clickable(role = Role.Button, onClick = open)
                        .padding(vertical = 7.dp),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(stringResource(label), style = MiuixTheme.textStyles.body2,
                            color = MiuixTheme.colorScheme.onSurfaceSecondary)
                        Text(value.toString(), Modifier.padding(top = 2.dp),
                            style = MiuixTheme.textStyles.title3, fontWeight = FontWeight.SemiBold)
                    }
                }
        }
    }
}

@Composable
internal fun SignScreen(ui: NativeUi) {
    val scope = rememberCoroutineScope()
    val verifications = loadState<List<JSONObject>>()
    var verify by remember { mutableStateOf<JSONObject?>(null) }
    var signing by remember { mutableStateOf(false) }
    val status = ui.sign.value
    val running = status?.optBoolean("running") == true || signing
    val enabled = ui.settings.optBoolean("Enabled", true)
    suspend fun refresh() {
        ui.loadSign()
        verifications.load { ui.engine.request("/api/miyoushe/verification").array("data") }
    }
    LaunchedEffect(ui) {
        while (true) { refresh(); delay(5_000) }
    }
    BmatPage {
        Action(if (running) R.string.sign_executing else R.string.sign_now, Modifier.fillMaxWidth(), enabled = !running && enabled) {
            signing = true
            ui.scope.launch {
                // 签到要跑十几个平台，几十秒到几分钟；期间切走 App 也不能被系统回收。
                BackgroundGuard.enter(ui.activity, ui.activity.getString(R.string.guard_sign))
                try {
                    attempt { ui.engine.request("/api/sign", "POST") }.onFailure(ui::fail)
                    refresh()
                } finally {
                    BackgroundGuard.leave(ui.activity)
                    signing = false
                }
            }
        }
        if (!enabled) Panel { Preference(stringResource(R.string.sign_disabled)) { ui.open(Page.Settings) } }
        val history = status?.optJSONObject("results")
        val platforms = history?.keys()?.asSequence()?.toList().orEmpty()
        LoadInfo(ui.sign)
        if (status != null && platforms.isEmpty() && !running) Panel { Preference(stringResource(R.string.sign_empty)) }
        verifications.value.orEmpty().forEach { item ->
            Panel { Preference(stringResource(R.string.sign_verify), item.optString("label")) { verify = item } }
        }
        platforms.forEach { platform ->
            val accounts = history?.array(platform).orEmpty()
            if (accounts.isNotEmpty()) Section(platform)
            accounts.forEach { account ->
                Panel {
                    Preference(account.optString("account_alias"))
                    account.array("games").forEach { game ->
                        Preference(game.optString("game"), game.optString("signedAt"), game.optString("status"))
                        if (game.array("details").isEmpty() && signDetail(game).isNotBlank()) {
                            Hint(signDetail(game), Modifier.padding(horizontal = 14.dp))
                        }
                        game.array("details").forEach { detail ->
                            Preference(detail.optString("kind"), signDetail(detail), detail.optString("status"))
                        }
                    }
                }
            }
        }
    }
    verify?.let { row ->
        CaptchaSheet(CaptchaChallenge(gt = row.optString("gt"), challenge = row.optString("challenge")), { verify = null }) { solution ->
            verify = null
            scope.launch {
                attempt { ui.engine.request("/api/miyoushe/verification/submit", "POST",
                    json("sessionId" to row.optString("sessionId"), "verification" to solution)) }.onFailure(ui::fail)
                refresh()
            }
        }
    }
}

private fun signDetail(result: JSONObject) = listOf(result.optString("reward"), result.optString("reason"))
    .filter(String::isNotBlank).joinToString(" · ")
