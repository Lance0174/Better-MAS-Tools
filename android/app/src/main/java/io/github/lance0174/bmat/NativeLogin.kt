package io.github.lance0174.bmat

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

@Composable
internal fun CommunityLogin(ui: NativeUi, community: Community, account: String, close: () -> Unit,
    manual: () -> Unit, saved: () -> Unit) {
    when (community) {
        Community.Skland, Community.Miyoushe -> QrLogin(ui, community, account, close, manual, saved)
        Community.Kuro, Community.Jiaojiaojiao -> SmsLogin(ui, community, account, close, manual, saved)
        Community.Taygedo -> PasswordLogin(ui, community, account, close, manual, saved)
        Community.CloudGenshin -> Unit
    }
}

private enum class QrStage { Creating, Waiting, Scanned, Saving, Saved, Expired, Error }

@Composable
private fun QrLogin(ui: NativeUi, community: Community, account: String, close: () -> Unit,
    manual: () -> Unit, saved: () -> Unit) {
    var generation by remember { mutableIntStateOf(0) }
    var stage by remember { mutableStateOf(QrStage.Creating) }
    var image by remember { mutableStateOf<Bitmap?>(null) }
    var issue by remember { mutableStateOf("") }
    val base = "/api/login/${community.route}/qr"
    val label = stringResource(community.label)
    // 扫码要切去米游社客户端，多数人还会把手机放下：等待期间保持亮屏，并把进程提到前台，
    // 否则锁屏或切后台后会被系统回收，回来时页面重建、扫码结果直接丢失。
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        BackgroundGuard.enter(ui.activity, ui.activity.getString(R.string.guard_qr, label))
        onDispose {
            view.keepScreenOn = false
            BackgroundGuard.leave(ui.activity)
        }
    }

    LaunchedEffect(generation) {
        stage = QrStage.Creating
        image = null
        issue = ""
        attempt {
            // 进程真被系统杀掉时，重新打开面板可以接着轮询同一张二维码，不用再扫一次。
            val pending = if (generation == 0) LoginTicket.load(ui.activity, community.route) else null
            val ticket: String
            val device: String
            if (pending != null) {
                ticket = pending.ticket
                device = pending.device
                image = withContext(Dispatchers.Default) { qrBitmap(pending.qrUrl) }
                ui.engine.diagnostics.write("继续上次未完成的扫码会话：${community.route}")
            } else {
                val session = ui.engine.request("$base/create", "POST")
                ticket = session.getString("ticket")
                device = session.getString("device")
                val qrUrl = session.getString("qr_url")
                LoginTicket.save(ui.activity, community.route, ticket, device, qrUrl)
                image = withContext(Dispatchers.Default) { qrBitmap(qrUrl) }
            }
            stage = QrStage.Waiting
            val deadline = SystemClock.elapsedRealtime() + 180_000
            while (SystemClock.elapsedRealtime() < deadline) {
                delay(2000)
                val checked = attempt { ui.engine.request("$base/check", "POST", json("ticket" to ticket, "device" to device)) }
                if (checked.isFailure) {
                    val reason = (checked.exceptionOrNull() as? LocalRequestError)?.reason.orEmpty()
                    if (listOf("失效", "过期", "expired").any { reason.contains(it, ignoreCase = true) }) break
                    issue = reason.ifBlank { ui.activity.getString(R.string.login_qr_connection) }
                    continue
                }
                val result = checked.getOrThrow()
                issue = ""
                when (result.optString("status")) {
                    "Init" -> Unit
                    "Scanned" -> stage = QrStage.Scanned
                    "Confirmed" -> {
                        val field = if (community == Community.Skland) "scan_code" else "cookie"
                        val confirmed = result.optString(if (community == Community.Skland) "scan_code" else "cookies_str")
                        if (confirmed.isBlank()) throw LocalRequestError(ui.activity.getString(R.string.login_qr_missing))
                        stage = QrStage.Saving
                        ui.engine.request("$base/save", "POST", json("account_uid" to account, field to confirmed))
                        LoginTicket.clear(ui.activity)
                        stage = QrStage.Saved
                        ui.engine.diagnostics.write("扫码凭据已保存：${community.route}")
                        saved()
                        return@attempt
                    }
                    "Expired" -> break
                    else -> throw LocalRequestError(result.optString("message"))
                }
            }
            LoginTicket.clear(ui.activity)
            stage = QrStage.Expired
        }.onFailure {
            LoginTicket.clear(ui.activity)
            stage = QrStage.Error
            issue = (it as? LocalRequestError)?.reason.orEmpty()
        }
    }

    CenterSheet(stringResource(R.string.account_bind_title, label), { if (stage != QrStage.Saving) close() }) {
        image?.let {
            Image(it.asImageBitmap(), stringResource(R.string.login_qr_open, label),
                Modifier.align(Alignment.CenterHorizontally).widthIn(max = 230.dp).fillMaxWidth().aspectRatio(1f))
        }
        val status = when (stage) {
            QrStage.Creating -> stringResource(R.string.loading)
            QrStage.Waiting -> stringResource(R.string.login_qr_open, label)
            QrStage.Scanned -> stringResource(R.string.login_qr_confirm)
            QrStage.Saving -> stringResource(R.string.login_qr_saving)
            QrStage.Saved -> stringResource(R.string.login_success)
            QrStage.Expired -> stringResource(R.string.login_qr_expired)
            QrStage.Error -> issue.ifBlank { stringResource(R.string.operation_error) }
        }
        Hint(status, Modifier.fillMaxWidth(), center = true)
        if (stage in setOf(QrStage.Waiting, QrStage.Scanned) && issue.isNotBlank()) Hint(issue)
        if (stage != QrStage.Saving && stage != QrStage.Creating) FlatAction(R.string.login_qr_refresh, Modifier.fillMaxWidth()) { generation++ }
        FlatAction(R.string.account_manual, Modifier.fillMaxWidth(), enabled = stage != QrStage.Saving, onClick = manual)
    }
}

private fun qrBitmap(address: String): Bitmap {
    require(address.isNotBlank() && address.length <= 4096)
    val size = 400
    val matrix = QRCodeWriter().encode(address, BarcodeFormat.QR_CODE, size, size)
    val pixels = IntArray(size * size) { offset ->
        if (matrix[offset % size, offset / size]) android.graphics.Color.BLACK else android.graphics.Color.WHITE
    }
    return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
}

@Composable
private fun SmsLogin(ui: NativeUi, community: Community, account: String, close: () -> Unit,
    manual: () -> Unit, saved: () -> Unit) {
    val scope = rememberCoroutineScope()
    val base = "/api/login/${community.route}/sms"
    val codeLength = if (community == Community.Kuro) 6..6 else 4..8
    var phone by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var session by remember { mutableStateOf("") }
    var captcha by remember { mutableStateOf<CaptchaChallenge?>(null) }
    var sent by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var auto by remember { mutableStateOf(false) }
    var issue by remember { mutableStateOf<String?>(null) }

    fun cancel(id: String) {
        if (id.isNotBlank()) ui.scope.launch {
            attempt { ui.engine.request("$base/cancel", "POST", json("sessionId" to id)) }
        }
    }
    DisposableEffect(base) { onDispose { cancel(session) } }

    fun run(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        issue = null
        scope.launch {
            try {
                attempt(action).onFailure { issue = (it as? LocalRequestError)?.reason.orEmpty() }
            } finally { busy = false; auto = false }
        }
    }

    if (captcha == null) CenterSheet(stringResource(R.string.account_bind_title, stringResource(community.label)), { if (!busy) close() }, footer = {
        Action(R.string.save, Modifier.fillMaxWidth(), enabled = !busy && sent && code.length in codeLength) {
            run {
                ui.engine.request("$base/login", "POST", json("sessionId" to session, "smsCode" to code))
                session = ""
                saved()
            }
        }
    }) {
        Hint(stringResource(R.string.login_sms_hint))
        Field(R.string.login_phone, phone, keyboard = KeyboardType.Phone, muted = true) {
            val number = it.filter { c -> c in '0'..'9' }.take(11)
            if (!busy && number != phone) {
                cancel(session)
                session = ""
                sent = false
                code = ""
                phone = number
            }
        }
        if (sent) Hint(stringResource(R.string.login_sms_sent))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Field(R.string.login_sms_code, code, Modifier.weight(1f), keyboard = KeyboardType.Number, muted = true) {
                code = it.filter { digit -> digit in '0'..'9' }.take(codeLength.last)
            }
            TintAction(R.string.login_sms_send, Modifier.widthIn(min = 96.dp), enabled = phone.length == 11 && !busy) {
                run {
                    cancel(session)
                    session = ""
                    sent = false
                    val created = ui.engine.request("$base/create", "POST", json("accountId" to account, "phone" to phone))
                    session = created.getString("sessionId")
                    val challenge = CaptchaChallenge(community == Community.Jiaojiaojiao, 4, created.getString("captchaId"))
                    if (community == Community.Kuro && ui.settings.optString("CaptchaMode", "local") != "manual") {
                        auto = true
                        val result = ui.engine.request("$base/automatic", "POST", json("sessionId" to session))
                        if (result.optBoolean("sent")) {
                            sent = true
                        } else {
                            issue = result.optString("message").takeIf(String::isNotBlank)
                            captcha = challenge
                        }
                    } else {
                        captcha = challenge
                    }
                }
            }
        }
        if (busy) Hint(stringResource(if (auto) R.string.login_sms_auto else R.string.loading))
        issue?.let { Hint(it.ifBlank { stringResource(R.string.operation_error) }) }
        LinkAction(R.string.account_manual, enabled = !busy, onClick = manual)
    }
    captcha?.let { challenge ->
        CaptchaSheet(challenge, close = { captcha = null; cancel(session); session = "" }) { solution ->
            captcha = null
            run {
                val verification: Any = if (challenge.alicom) solution.getString("verification")
                else json("captcha_id" to solution.optString("captcha_id").ifBlank { challenge.captchaId },
                    "lot_number" to solution.optString("lot_number"), "pass_token" to solution.optString("pass_token"),
                    "gen_time" to solution.optString("gen_time"), "captcha_output" to solution.optString("captcha_output"))
                ui.engine.request("$base/send", "POST", json("sessionId" to session, "verification" to verification))
                sent = true
            }
        }
    }
}

@Composable
private fun PasswordLogin(ui: NativeUi, community: Community, account: String, close: () -> Unit, manual: () -> Unit, saved: () -> Unit) {
    val scope = rememberCoroutineScope()
    var phone by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    CenterSheet(stringResource(R.string.account_bind_title, stringResource(community.label)), { if (!busy) close() }, footer = {
        Action(R.string.save, Modifier.fillMaxWidth(), enabled = !busy && phone.isNotBlank() && password.isNotBlank()) {
            busy = true
            scope.launch {
                try {
                    attempt {
                        ui.engine.request("/api/login/taygedo", "POST", json("accountId" to account, "phone" to phone.trim(), "password" to password))
                        saved()
                    }.onFailure(ui::fail)
                } finally { busy = false }
            }
        }
    }) {
        Field(R.string.login_phone, phone, keyboard = KeyboardType.Phone, muted = true) { phone = it.take(30) }
        Field(R.string.login_password, password, secret = true, keyboard = KeyboardType.Password, muted = true) { password = it.take(128) }
        LinkAction(R.string.account_manual, enabled = !busy, onClick = manual)
    }
}

@Composable
internal fun ManualCredential(ui: NativeUi, community: Community, account: String, bound: Boolean, close: () -> Unit, saved: () -> Unit) {
    val scope = rememberCoroutineScope()
    var credential by remember { mutableStateOf("") }
    var device by remember { mutableStateOf("") }
    var fingerprint by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var clearing by remember { mutableStateOf(false) }
    fun save(unbind: Boolean) {
        if (busy) return
        busy = true
        val fields = json(community.token to if (unbind) "" else credential.trim())
        if (community == Community.Miyoushe) {
            if (unbind || device.isNotBlank()) fields.put("MiyousheDeviceId", if (unbind) "" else device.trim())
            if (unbind || fingerprint.isNotBlank()) fields.put("MiyousheDeviceFp", if (unbind) "" else fingerprint.trim())
        }
        scope.launch {
            try {
                attempt {
                    ui.engine.request("/api/accounts/update", "POST", json("accountId" to account, "data" to fields))
                    saved()
                }.onFailure(ui::fail)
            } finally { busy = false }
        }
    }
    CenterSheet(stringResource(R.string.account_bind_title, stringResource(community.label)), { if (!busy) close() }, footer = {
        Action(R.string.save, Modifier.fillMaxWidth(), enabled = !busy && credential.isNotBlank()) { save(false) }
    }) {
        Hint(stringResource(R.string.manual_credential_hint))
        Field(R.string.manual_credential_label, credential, secret = true, multiline = true, revealable = true,
            keyboard = KeyboardType.Password, muted = true) { credential = it.take(16000) }
        if (community == Community.Miyoushe) {
            Hint(stringResource(R.string.manual_credential_device_hint))
            Field(R.string.login_device, device, muted = true) { device = it.take(128) }
            Field(R.string.login_fingerprint, fingerprint, muted = true) { fingerprint = it.take(128) }
        }
        if (bound) LinkAction(R.string.account_unbind, enabled = !busy, danger = true) { clearing = true }
    }
    if (clearing) ConfirmSheet(stringResource(R.string.account_unbind), stringResource(R.string.account_unbind_detail),
        R.string.account_unbind, close = { clearing = false }, danger = true,
        accept = { clearing = false; save(true) })
}
