package io.github.lance0174.bmat

import android.util.Base64
import android.webkit.WebResourceResponse
import java.net.URI
import java.security.KeyPairGenerator
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import org.json.JSONArray
import org.json.JSONObject

class E2eApplication : BmatApplication() {
    override fun platformNetwork(): NativeNetwork = FixtureNetwork()

    override fun captchaResource(address: String): WebResourceResponse? {
        val asset = when (address) {
            "https://static.geetest.com/v4/gt4.js" -> "e2e-captcha.js"
            "https://dnabbs.yingxiong.com/lib/ct4.js" -> "e2e-captcha.js"
            else -> return null
        }
        return WebResourceResponse("application/javascript", "UTF-8", assets.open(asset))
    }
}

private class FixtureNetwork : NativeNetwork() {
    private val ticketCount = AtomicInteger()
    private val scans = ConcurrentHashMap<String, AtomicInteger>()
    private val publicKey by lazy {
        val key = KeyPairGenerator.getInstance("RSA").apply { initialize(1024) }.generateKeyPair().public
        Base64.encodeToString(key.encoded, Base64.NO_WRAP)
    }

    override fun exchange(data: JSONObject, url: String, method: String): JSONObject {
        val uri = URI.create(url)
        val path = uri.path
        val body by lazy { String(Base64.decode(data.optString("body"), Base64.DEFAULT), Charsets.UTF_8) }
        val result = when (uri.host) {
            "as.hypergryph.com" -> when (path) {
                "/general/v1/gen_scan/login" -> {
                    val ticket = "e2e-scan-${ticketCount.incrementAndGet()}"
                    scans[ticket] = AtomicInteger()
                    json("status" to 0, "data" to json("scanId" to ticket, "scanUrl" to "https://example.invalid/$ticket"))
                }
                "/general/v1/scan_status" -> {
                    val ticket = uri.query.substringAfter("scanId=")
                    val count = scans[ticket]?.incrementAndGet() ?: 0
                    when {
                        ticket.endsWith("-1") -> json("status" to 1, "msg" to "未扫码")
                        ticket.endsWith("-2") -> json("status" to 1, "msg" to "二维码已过期")
                        count <= 3 -> json("status" to 1, "msg" to "已扫码，待确认")
                        else -> json("status" to 0, "data" to json("scanCode" to "synthetic-scan"))
                    }
                }
                "/user/auth/v1/token_by_scan_code" -> {
                    if (JSONObject(body).optString("scanCode") != "synthetic-scan") return response("{}", 400)
                    json("status" to 0, "data" to json("token" to "synthetic-oauth"))
                }
                "/user/oauth2/v2/grant" ->
                    json("status" to 0, "data" to json("code" to "synthetic-grant", "token" to "synthetic-game"))
                else -> null
            }
            "fp-it.portal101.cn" -> if (path == "/deviceprofile/v4")
                json("code" to 1100, "detail" to json("deviceId" to "synthetic-device")) else null
            "zonai.skland.com" -> when (path) {
                "/web/v1/user/auth/generate_cred_by_code" ->
                    json("code" to 0, "data" to json("cred" to "synthetic-cred", "token" to "synthetic-sign"))
                "/web/v1/auth/refresh" -> json("code" to 0, "data" to json("token" to "synthetic-refresh"))
                "/api/v1/game/player/binding" -> json("code" to 0, "data" to json("list" to JSONArray().put(json(
                    "appCode" to "arknights",
                    "bindingList" to JSONArray().put(json("uid" to "100001", "nickName" to "合成博士"))
                ))))
                "/api/v1/game/player/info" -> json("code" to 0, "data" to json(
                    "status" to json("ap" to json("current" to 80, "max" to 135))
                ))
                "/api/v1/game/attendance" -> json("code" to 0, "data" to
                    json((if (method == "GET") "records" else "awards") to JSONArray()))
                else -> null
            }
            "binding-api-account-prod.hypergryph.com" -> when (path) {
                "/account/binding/v1/u8_token_by_uid" -> json("status" to 0, "data" to json("token" to "synthetic-role"))
                else -> null
            }
            "ak.hypergryph.com" -> when {
                path == "/user/api/role/login" ->
                    return response("""{"code":0}""", cookie = "ak-user-center=synthetic-session; Path=/; Secure; HttpOnly")
                path.endsWith("/gacha/cate") -> json("code" to 0, "data" to JSONArray().put(json("id" to "normal")))
                path.endsWith("/gacha/history") -> json("code" to 0, "data" to json("hasMore" to false, "list" to
                    JSONArray().put(json("gachaTs" to 1794614400, "pos" to 1, "charName" to "合成寻访记录",
                        "charId" to "synthetic-char", "rarity" to 5))))
                else -> null
            }
            "passport-api.mihoyo.com" -> when (path) {
                "/account/ma-cn-passport/app/createQRLogin" ->
                    json("retcode" to 0, "data" to json("ticket" to "synthetic-passport",
                        "url" to "https://user.mihoyo.com/login-platform/mobile.html?tk=synthetic-passport"))
                "/account/ma-cn-passport/app/queryQRLoginStatus" ->
                    json("retcode" to 0, "data" to json("status" to "Confirmed",
                        "user_info" to json("aid" to "100002", "mid" to "synthetic-mid"),
                        "tokens" to JSONArray().put(json("token_type" to 1, "token" to "v2_synthetic-stoken"))))
                "/account/auth/api/getLTokenBySToken" -> json("retcode" to 0, "data" to json("ltoken" to "synthetic-ltoken"))
                else -> null
            }
            "api-takumi.miyoushe.com" -> {
                val headers = data.getJSONArray("headers")
                val cookie = (0 until headers.length()).asSequence().map(headers::getJSONArray)
                    .firstOrNull { it.getString(0).equals("cookie", ignoreCase = true) }?.getString(1).orEmpty()
                if (path != "/binding/api/getUserGameRolesByStoken" || method != "GET") return response("{}", 404)
                if (cookie.split("; ").toSet() != setOf("stuid=100002", "stoken=v2_synthetic-stoken", "mid=synthetic-mid")) {
                    return response("""{"retcode":-100}""")
                }
                json("retcode" to 0, "data" to json("list" to JSONArray().put(json(
                    "game_biz" to "hk4e_cn", "region" to "cn_gf01", "game_uid" to "611000002", "nickname" to "合成旅行者"
                ))))
            }
            "api.kurobbs.com" -> when (path) {
                "/user/getSmsCode" -> if (body.contains("synthetic-lot")) json("code" to 200) else json("code" to 400)
                "/user/sdkLogin" -> if (body.contains("code=123456")) json("code" to 200,
                    "data" to json("token" to "synthetic-kuro", "userId" to "100003")) else json("code" to 400)
                else -> null
            }
            "dnabbs-api.yingxiong.com" -> when (path) {
                "/config/switchAll" -> json("code" to 0, "data" to json("captcha" to "synthetic-captcha"))
                "/config/getRsaPublicKey" -> json("code" to 0, "data" to json("key" to publicKey))
                "/user/getSmsCode" -> json("code" to if (body.contains("synthetic-proof")) 0 else 400)
                "/user/sdkLogin" -> if (body.contains("code=123456"))
                    json("code" to 0, "data" to json("token" to "synthetic-jiao", "refreshToken" to "synthetic-jiao-refresh").toString())
                    else json("code" to 400)
                "/user/login/log" -> json("code" to 0)
                else -> null
            }
            "user.laohu.com" -> if (path == "/openApi/secureLogin")
                json("code" to 0, "result" to json("token" to "synthetic-laohu", "userId" to "100004")) else null
            "bbs-api.tajiduo.com" -> if (path == "/usercenter/api/login")
                json("code" to 0, "data" to json("accessToken" to "synthetic-tay", "refreshToken" to "synthetic-tay-refresh", "uid" to "100004")) else null
            "starrailassistant.top" -> calendar(path)
            "api.github.com" -> return response("[]")
            else -> null
        }
        return if (result == null) response("{}", 404) else response(result.toString())
    }

    override fun artwork(address: String): ByteArray? = null

    private fun calendar(path: String): JSONObject {
        val today = LocalDate.now(ZoneId.of("Asia/Shanghai"))
        val activities = JSONArray()
        if (path.endsWith("/ys.json")) activities.put(json(
            "name" to "合成活动条目", "startTime" to today.toString(), "endTime" to today.plusDays(3).toString()
        ))
        return json("versionName" to "合成活动版本", "activities" to activities)
    }

    private fun response(content: String, status: Int = 200, cookie: String? = null): JSONObject {
        val headers = JSONArray().put(JSONArray().put("content-type").put("application/json"))
        if (cookie != null) headers.put(JSONArray().put("set-cookie").put(cookie))
        return json("status" to status, "headers" to headers,
            "body" to Base64.encodeToString(content.toByteArray(Charsets.UTF_8), Base64.NO_WRAP))
    }
}
