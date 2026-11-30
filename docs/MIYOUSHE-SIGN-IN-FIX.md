# 米游社签到失败修复说明

## 一、结论

这次是同一签到链路上的三处串联问题：

1. 修复前，扫码确认后的凭据补全仍调用已废弃接口，保存下来的凭据没有 `cookie_token`；
2. 修复前，角色列表的移动端 DS 盐值与 `MIYOUSHE_VERSION` 不配套，接口固定返回 `-10001 invalid request`；
3. 修复前，角色接口选错认证会话，把换票用的 `stoken_v2` 放进 App 会话接口，被判 `-100 登录状态失效`。

三处必须一起修，只修其中一处会把错误推进到下一层。

代码审查后又补了同一链路的两个收口：角色接口 `-100` 时先换票刷新 `cookie_token` 再重试网页接口，换票返回的 `uid` 与 Cookie 不一致时拒绝写回。

## 二、现象与关联 Issue

相关 Issue：

- [#4 米游社无法正常签到](https://github.com/Lance0174/Better-MAS-Tools/issues/4)
- [#5 扫码显示成功，但补全 cookie_token 返回 -464，签到失败](https://github.com/Lance0174/Better-MAS-Tools/issues/5)

第一段现场日志（0.2.0）：

```
GET https://api-takumi.mihoyo.com/auth/api/getCookieAccountInfoBySToken HTTP=200 retcode=-464
米游社扫码登录 | 扫码补全 cookie_token 失败（ValueError）：程序内部异常
GET https://api-takumi.mihoyo.com/binding/api/getUserGameRolesByCookie HTTP=200 retcode=-100
```

修复扫码补全后，角色列表又失败：

```
GET https://api-takumi.miyoushe.com/binding/api/getUserGameRolesByStoken HTTP=200 retcode=-10001 原因=invalid request
米游社签到任务 | 获取米游社游戏角色失败（ValueError）：米游社角色列表返回业务失败（业务码 -10001）
POST https://bbs-api.miyoushe.com/apihub/app/api/signIn HTTP=200 retcode=0
```

同一轮里米游币签到成功，说明账号凭据本身有效，失败只发生在角色列表接口。

盐值修复后，错误从 `-10001` 变成 `-100`：

```
GET https://api-takumi.miyoushe.com/binding/api/getUserGameRolesByStoken HTTP=200 retcode=-100 原因=登录状态失效，请重新登录
游戏社区活动 | 1 米游社角色发现失败：米游社登录状态已失效，请重新登录后获取角色
```

签名已经通过，剩下的是接口选错了认证会话。

## 三、根因与修复

### 3.1 扫码补全链路仍用已废弃接口

新版米游社凭据只有 `stoken_v2` 和 `mid`，不再附带 `cookie_token`；签到接口只认 `cookie_token` / `cookie_token_v2`。旧派生接口 `getCookieAccountInfoBySToken` 已被上游判废，对这类凭据固定返回 `-464`。

主分支的签到主流程已经改成通行证 V2 换票（`account/ma-cn-session/app/exchange`，`dst_token_type=4` 换 `cookie_token`、`2` 换 `ltoken`），但修复前扫码确认后的 `_supplement_qr_tokens()` 仍在调用旧接口。旧接口失败只写 warning，仍返回 `Confirmed`，前端提示“登录凭据已保存”，实际保存的凭据没有 `cookie_token`，签到时被判 `-100`。

修复：

- `_supplement_qr_tokens()` 改为复用 `miyoushe.derive_miyoushe_tokens()`：优先通行证换票，失败再走 `passport/takumi` 兜底；两代字段同进同退写回，返回是否拿到 `cookie_token`。
- Passport App、GameToken、旧版 Passport 三个确认分支在补全失败时返回 `Error` 和明确提示，不再保存半套凭据、不再误报登录成功。
- 新增 `QR_SIGN_CREDENTIAL_INCOMPLETE_MESSAGE`，统一提示“扫码确认成功，但签到凭据补全失败，登录未完成”。

涉及文件：`app/tools/miyoushe_qr.py`。

### 3.2 移动端 DS 盐值与 app 版本不配套

`app/tools/miyoushe.py` 中 `MIYOUSHE_VERSION = "2.117.0"`，但修复前 `_APP_ROLES_DS_SALT` 仍是旧值 `24cf11fb14a84f0683e7cadf7c788ba2`。米游社移动端要求 DS 盐值和 `x-rpc-app_version` 同源升级，不配套时 `getUserGameRolesByStoken` 直接返回 `-10001 invalid request`。

用伪造 token 做的对照探测（伪造 token 只能得到“登录失效”，得不到 `-10001` 才说明签名通过）：

| 盐值 | app 版本 | 随机数 | 返回 |
| --- | --- | --- | --- |
| `24cf...`（旧） | 2.117.0 | 6 位字母数字 | `-10001 invalid request` |
| `9c7b...`（新） | 2.117.0 | 6 位字母数字 | `-100 登录状态失效` |
| `24cf...`（旧） | 2.63.1 | 6 位字母数字 | `-10001 invalid request` |
| `9c7b...`（新） | 2.117.0 | 6 位数字 | `-100 登录状态失效` |
| `9c7b...`（新） | 2.117.0 | 6 位字母数字、不带 `x-rpc-app_id` | `-100 登录状态失效` |

结论：决定性因素是盐值，随机数形式与 `x-rpc-app_id` 都不是原因。旁证：BBS 模块 `miyoushe_bbs.BBS_SALT` 早已是 `9c7b896d7483e9070b27c55f1959c4d5`，所以米游币任务一直正常，只有角色列表用了旧盐。

修复：

- `_APP_ROLES_DS_SALT` 更新为 `9c7b896d7483e9070b27c55f1959c4d5`。
- 在常量与 `MIYOUSHE_VERSION` 处互相注明必须同源升级，避免下次只改版本号。
- 保持 `x-rpc-client_type=2`、`DS1` 与现有请求头不变。

涉及文件：`app/tools/miyoushe.py`。

### 3.3 角色接口选错认证会话，且缺少换票刷新兜底

`fetch_miyoushe_role_response()` 原先只要看到 `stoken_v2` 和 `mid`，就优先调 `getUserGameRolesByStoken`，并把 `stoken_v2` 原样放进 `stoken` Cookie。这个接口按 App 登录会话校验，扫码换票得到的是另一套会话凭据，所以签名通过后仍被判 `-100 登录状态失效`。

`getUserGameRolesByCookie` 用的是换票得到的 `cookie_token` / `ltoken`，与签到链路同源，才是扫码凭据的正确入口。0.2.0 第一次调它返回 `-100`，是因为当时还没有 `cookie_token`；补全逻辑修好后，这条路口才通。

更关键的是：`cookie_token` 字段存在但已经过期时，旧逻辑会直接退到 App 会话。扫码凭据的 App 会话几乎必然再判 `-100`，角色获取在签到主流程的 `-100` 续签之前就失败，根本没有机会刷新凭据。

修复后的角色接口阶梯：

1. 有 `cookie_token` / `cookie_token_v2` 时，优先请求网页接口 `getUserGameRolesByCookie`。
2. 网页接口返回 `-100` 时，若本次调用尚未刷新过凭据，先用 `stoken_v2 + mid` 走通行证换票刷新 `cookie_token` / `ltoken`，再重试网页接口一次。
3. 旧凭据只有 `stoken_v2 + mid`、没有 `cookie_token` 时，先尝试换票；换票成功后再走网页接口，换票失败则直接进入 App 兜底。
4. 网页接口其它失败、或刷新后重试仍失败时，只要有 `stoken_v2 + mid`，才用 App 会话 `getUserGameRolesByStoken` 做最后兜底；解析到网页返回码时写入 `extensions["miyoushe_web_retcode"]`，错误信息保留网页与 App 两侧 retcode。
5. `derive_miyoushe_tokens()` 在回退派生接口返回 `uid` 时，校验其与 Cookie 内 `stuid` 一致；不一致时整次拒绝，避免把另一个账号的 token 写进当前凭据。
6. 游戏签到与活动页角色发现共用这条链路。签到侧通过 `on_cookie_update` 合并并回写刷新后的 Cookie；活动页 provider 也接受可选的 `on_cookie_update`，由 `_publish_credential_update()` 转发，但当前 `collect_configured_community_activity()` 和 `discover_roles()` 都没有传入回调，因此活动页刷新只在本轮查询内生效、不落盘，下次查询会重新换票。

涉及文件：`app/tools/miyoushe.py`、`app/tools/community_activity_provider.py`。

## 四、测试

| 文件 | 覆盖 |
| --- | --- |
| `tests/test_miyoushe_qr_supplement.py` | 换票成功写两代字段、失败保留扫描字段、失败返回 `Error` 且不带 `cookies_str`、成功保存可签到 Cookie |
| `tests/test_miyoushe_ds.py` | 角色列表盐值必须等于 BBS 移动端盐值，且 DS 由该盐值计算 |
| `tests/test_miyoushe_roles.py` | 有 `cookie_token` 走网页接口、`-100` 先换票刷新再重试网页、旧凭据先换票、刷新失败退 App、非 JSON 响应退 App、错误信息保留网页与 App 两侧 retcode |
| `tests/test_miyoushe_token_exchange.py` | 通行证换票协议、回退顺序，以及派生 uid 与 Cookie 不一致时拒绝写回 |

## 五、验证结果

| 检查 | 结果 |
| --- | --- |
| `ruff check app main.py scripts` | All checks passed |
| `pytest -q`（完整后端） | 548 passed |
| `scripts/verify_upstream.py --local` | 校验通过（基线 `78bc197e5c37`，44 个文件、19 个归属文件、5 个同步提交记录） |
| `scripts/verify-desktop.py frontend/out/win-unpacked` | 上一轮安装包验证 PASS；本次只补源码，未重新打包，未重跑 |
| 真实账号手动签到（2026-11-30 14:49） | 6/6 完成；角色接口 `getUserGameRolesByCookie` retcode=0；4 个游戏角色均识别为今日已签到；云原神 `-114` 正常跳过 |

## 六、升级注意

- 旧版扫码保存的凭据如果仍有 `stoken_v2 + mid`，游戏签到和活动页角色发现会先换票尝试恢复；签到侧会回写新 Cookie，活动页当前只在本轮查询内使用刷新结果，不落盘，因此下次活动页查询仍会重新换票。
- 如果 `stoken` 本身已经失效，换票会失败，仍需要重新扫码或改用 Cookie 录入；仅替换程序不会恢复失效的登录会话。
- 扫码确认时补全失败会明确返回“登录未完成”，不再保存半套凭据。这个严格取舍会挡住“只用米游币、不需要游戏角色”的账号；当前未增加只保存米游币凭据的入口。
- 本修复不修改版本号、`CHANGELOG.md` 汇总段和 `uv.lock`；发版由维护者按 `docs/RELEASE.md` 执行。
- 真实账号已完成端到端手动签到（6/6 完成），但本次未专门构造 `cookie_token` 过期场景；`-100` 换票刷新分支仍由离线测试覆盖。上游风控、验证码和账号状态仍可能影响实际结果。
- 云原神 `webLogin -114` 属于账号未开通或未绑定云原神的正常跳过路径，不在本次修复范围。
