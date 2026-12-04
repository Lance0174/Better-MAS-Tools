# 来源与项目归属

“更好的MAS工具包”（Better-MAS-Tools）是独立衍生项目，独立于 AUTO-MAS 团队，不代表 AUTO-MAS 团队或任何游戏公司。

社区协议、签到编排、日常便笺和部分前端组件来自 [AUTO-MAS](https://github.com/AUTO-MAS-Project/AUTO-MAS)，来源版本为 `78bc197e5c37ca4ece98f5b4f07f90fe631b814a`。迁移记录见 [来源清单](docs/upstream-files.json)：`files` 登记可核对上游摘要的移植文件，`attributed_files` 登记只有文件头归属说明的其他上游文件。原始版权头、有效注释及第三方协议参考致谢予以保留；独立适配在本项目中进行，不反向修改源仓库。

本项目继续使用 GNU Affero General Public License v3 或更新版本，全文见 [LICENSE](LICENSE)。保留上游版权不表示由原团队维护或背书。

游戏图标与背景的权利归各自权利人，相关来源说明随资源保留，软件许可证不替代游戏美术资源的许可。

2026-11-14 按用户要求恢复五款日常便笺的既有背景（明日方舟、终末地、原神、星穹铁道、绝区零）。本地资源见 `frontend/src/assets/community-notes/`，`background-manifest.json` 记录原文档站文件摘要与转换记录，`ATTRIBUTION.md` 保留用户提供、Wiki 素材的历史说明。具体 Wiki 页面与素材许可尚未补齐，不能用代码许可证替代；桌面和 Android 本地分发均附带这些说明。游戏图标仅用于小尺寸身份标记，不用作活动或便笺背景。

## 本轮登录、抽卡与远端参考

| 来源 | 核对版本 | 使用范围 |
| --- | --- | --- |
| [Womsxd/MihoyoBBSTools](https://github.com/Womsxd/MihoyoBBSTools) | `f062d1fda8fab88fd312a5ca3a89537f6351943b` | 米游社游戏签到网页 DS 与版本/Salt 配套核对，保留原平台模块中的版权与致谢 |
| [mxyooR/Kuro_login](https://github.com/mxyooR/Kuro_login) | `1ba2f995b831e32fcd9c7a03a976272765f4943f`；图标 Alpha 处理参考此前 `b69ef1a9c618325e4a4f0b4ad0372624ab0d847f` | 库街区短信协议及极验4滑块适配，保留 MX 版权；MIT 全文见 [Kuro_login.txt](docs/licenses/Kuro_login.txt) |
| [Scighost/Starward](https://github.com/Scighost/Starward) | `3e2da5ffecde252211edb74b850ee13d6b93f6dd` | 米家抽卡协议和 UIGF 兼容参考；MIT 全文见 [Starward.txt](docs/licenses/Starward.txt) |
| [Scighost/Starward](https://github.com/Scighost/Starward/tree/acb272dfc4cad2267f0e3486276633b11b478626) | `acb272dfc4cad2267f0e3486276633b11b478626` | 米游社 App 扫码会话的角色列表协议参考，采用 MIT 许可证，见 [Starward.txt](docs/licenses/Starward.txt) |
| [Ljzd-PRO/nonebot-plugin-mystool](https://github.com/Ljzd-PRO/nonebot-plugin-mystool) | `ac2e1242764282079e2d393c1dbc3168c9a40f34` | 米游币状态与人工验证协议参考 |
| [Marchen-orz/MiyoQian](https://github.com/Marchen-orz/MiyoQian) | `a46001d8840c331860aa02da7c7d6dcf356c2dff` | 过码流程调研，未复制无许可源码 |
| [erzaozi/waves-plugin](https://github.com/erzaozi/waves-plugin) | `022d9cd84425c4879311e1079137195682e8b593` | 鸣潮唤取记录协议参考 |
| [gxy12345/arknights-plugin](https://github.com/gxy12345/arknights-plugin) | `3b6683cfe72a8379c8b3e4659c932cef572d7dae` | 明日方舟角色授权与寻访协议参考 |
| [bhaoo/endfield-gacha](https://github.com/bhaoo/endfield-gacha) | `72c526d49136fd23271f77e9ef33549de3721283` | 终末地角色/武器寻访协议参考，未复制实现源码 |
| [TomyJan/Yunzai-Kuro-Plugin](https://github.com/TomyJan/Yunzai-Kuro-Plugin) | `93699159c1730a7453f28be73f5207830ed5d7d2` | 库街区鸣潮结晶波片便笺（`gamer/widget/game3/getData`）公开接口协议参考：端点、表单字段与响应字段名。**仅参考其公开接口协议，未复制其源代码**；本项目按自身的工具/解析分层重写，未修改或分发该插件代码，因此不产生 MPL-2.0 的文件级义务 |

2026-11-28 再次按参考仓库逐条核对全部社区接口：米游社 App 角色列表与 DS 盐线路对照 Starward `acb272dfc4cad2267f0e3486276633b11b478626`（`DynamicSecret.cs` 的 AppSalt1/WebSalt2，本仓唯一出处），米游币任务端点与点赞载荷对照 nonebot-plugin-mystool `ac2e124`；库街区请求版本与登录版本分档（2.2.1/2210 与 2.2.0/2200）对照 Yunzai-Kuro-Plugin `52c7b50` 与 Kuro_login `df706bb`；森空岛 AppCode、签名算法与终末地签到签名档（platform 3 / vName 1.0.0 / 空 dId）对照 arknights-plugin `67cbcde`；塔吉多与云异环参数对照 taygedo-auto-attendance `c0a4607`；终末地寻访记录端点对照 endfield-gacha `e46edea`。其中终末地签到使用独立签名档为上述参考中唯一实现的写法，本仓据此补齐；其余参考（含 Priestess-bot `fc05c2a`）走默认签名档，说明服务端对两种写法都接受，补齐只是让签名与网页会话一致。

同日按上游合并请求 [AUTO-MAS #2247](https://github.com/AUTO-MAS-Project/AUTO-MAS/pull/2247)（作者 Ruinaqaq）同步米游社换票链路：通行证换票成为主链路，passport 域与已判废的 api-takumi 域只作回退；补 `ltoken_v2` 别名；签到 `-100` 续签改按凭据值判断而不是判键存在；换票报错只保留阶段名与数值错误码，不回显上游正文；云原神同时写回两代 `cookie_token`、`ltoken` 与 `uid`。该请求以 AGPL-3.0 合并进上游，本仓按函数级移植并结合自身凭据分层重写，未整体覆盖本地实现。移植后另补几处上游没有的收敛：换票只回一代 token 时把两代字段写成同一个新值，旧格式则删掉对侧，不留残留旧值；`-100` 续签要求替代 token 与当前值不同才重发，`cookie_token_v2` 与 `ltoken` 各替代一次（两代凭据独立失效，共用一个标志会让最后一枚可用凭据永远试不到）；同一次签到最多换票一次（云原神被判认证失效后重登也只换一次），避免换完仍被拒时反复打上游；换票返回的 UID 与凭据内 UID 冲突时保留原值，不写出混号 Cookie；续签成功后的奖励查询沿用刷新后的凭据，否则刚换到的凭据还没用于查询就先被判过期。换票错误额外保留纯数字的 HTTP 状态码（上游一律吞掉），响应正文两边都不回显；换票与派生只捕获网络、解析、业务码三类异常，其余编程错误照常冒到顶层，避免把真 bug 记成一条上游失败。

2026-11-26 核对社区接口时，米游社的签名版本与奖励端点参照 MihoyoBBSTools `c401f21bf7f2816ad3b799b3cb1ce9eda8fc7c48`。库街区请求版本、鸣潮抽卡资源参数参照 Yunzai-Kuro-Plugin `52c7b50ac5e3035af9d9b8c727940c83879c6318`。明日方舟角色登录 Cookie 参照 arknights-plugin `67cbcde3fa9c2993aff5d901a90c89a369f8be52`。终末地卡池发现参照 endfield-gacha `e46edea6da91c9610ae2fe3ec119cbeb2e180977`。塔吉多绑定角色查询回退参照 [zzstar101/taygedo-auto-attendance](https://github.com/zzstar101/taygedo-auto-attendance/tree/c0a46074c9898e5017c107ab087b9c61f02a9b74)（MIT）。上述更新按公开协议在本仓实现。

鸣潮完整便笺在 2026-11-14 对照 [CM-Edelweiss/WutheringWavesUID](https://github.com/CM-Edelweiss/WutheringWavesUID/tree/ec8696f078a8451104fe501c7a64a9812eb66996) 的公开接口协议核对：`gamer/widget/game3/refresh`（type=1、sizeType=2）、`aki/roleBox/akiBox/baseData` 及活跃度、电台、周本、结晶单质字段。该参考项目为 GPL-3.0；本仓仅核对接口合同与字段含义，未复制其实现代码或素材、未新增依赖。

米游社「用登录态换抽卡 authkey」的协议（`genAuthKey`、请求体与 DS 盐版本线）在 2026-11 对照下列仍在维护的开源实现核对，均为**公开接口协议参考，未复制其实现源码**：[BTMuli/TeyvatGuide](https://github.com/BTMuli/TeyvatGuide)（MIT）、[Genshin-bots/gsuid_core](https://github.com/Genshin-bots/gsuid_core)（MIT）、[CMHopeSunshine/LittlePaimon](https://github.com/CMHopeSunshine/LittlePaimon)（MIT）、[ZZZure/ZZZ-Plugin](https://github.com/ZZZure/ZZZ-Plugin)（MIT）、[SnapHutaoRemasteringProject/Snap.Hutao.Remastered](https://github.com/SnapHutaoRemasteringProject/Snap.Hutao.Remastered)（MIT）。该链路尚未用真实账号验收，米游社换版本线后需同步更新 `_SALT_LINES`。

云码按 [官方317文档](https://www.jfbym.com/test/317.html) 的30332图片坐标接口独立适配；返回坐标不等于完整极验票据。本项目不隶属于上述项目、极验或云码。

Cloudflare 集成使用官方 workers-py/runtime SDK；实现核对 workers-py `940847dbbc250f982ccb03a5ba667aa5d70d81cb` 与 cloudflare-docs `72c81248ba0863139348650dd24be5d390d40681`，未复制其运行器源码。相关依赖继续适用各自许可证。

## 皎皎角社区贡献

皎皎角（二重螺旋社区）的短信绑定、游戏签到、社区签到及重启登录状态修复由 ZEROPOINTIX（零点是个实数）在 fork `5-in-1-auto-checkin` 实现。该 fork 把协议实现在 Electron 主进程（`frontend/electron/main.cts`）里，本仓按自身分层（`app/tools` → `app/core` → `app/api`）重写了后端，签名与登录/签到流程、人机验证通道配对规则改编自该实现；改编部分沿用 AGPL-3.0-or-later。见 [作者主页](https://github.com/ZEROPOINTIX)、[新增社区提交 bcd56d3](https://github.com/ZEROPOINTIX/5-in-1-auto-checkin/commit/bcd56d3efc7e30f7ed1fa176b7d9a2eebc6850a8)、[持久化修复提交 22c85ec](https://github.com/ZEROPOINTIX/5-in-1-auto-checkin/commit/22c85ecee410e3acaace8d9a893df5887fb456be)及 [LICENSE](LICENSE)。

本仓与原 fork 使用 dna-builder 作协议参考，该参考项目采用 MIT 许可。人机验证 SDK 从皎皎角官方站点运行时加载。见 [pa001024/dna-builder](https://github.com/pa001024/dna-builder/tree/79bff0b509404d57995e82ac2964888d0cd73717)。

## 终末地资料库与活动日历（Priestess-bot）

终末地资料库的索引构建、检索解析与数据体检移植自 [Billtranscend/Priestess-bot](https://github.com/Billtranscend/Priestess-bot)（MIT，Copyright (c) 2026 Billtranscend），来源文件为 `plugins/endfield_wiki/` 下的 `data.py`、`lookup.py`、`changes.py` 与 `aliases.json`；明日方舟活动日历移植自 `plugins/game_calendar/arknights.py`。终末地「小黑盒抽卡补录」的聚合口径与重建规则移植自 `plugins/heybox_import/plan.py`（六星用真实名字与秒级时间、其余抽数铺成四星占位行、五星补名），按本项目的 `GachaRecord` 存储模型重写。上游的 NoneBot 命令、出图与群功能未移植，只保留与机器人框架无关的数据与解析部分，并按本项目的工具/服务/接口分层重写。MIT 许可全文见 [Priestess-bot.txt](docs/licenses/Priestess-bot.txt)。

游戏数据在运行期从下列来源下载，**不随本仓库分发**；本仓库因此不构成对这些数据的再分发：

| 数据源 | 用途 | 许可与说明 |
| --- | --- | --- |
| [AKEData](https://www.akedata.wiki/)（`data.akedata.wiki`） | 终末地干员、武器、装备、关卡、敌人、活动与卡池解包数据 | 站点未公开明确条款；仅运行期下载并缓存在本机数据目录 |
| [yuanyan3060/ArknightsGameResource](https://github.com/yuanyan3060/ArknightsGameResource) | 明日方舟活动表与卡池表 | AGPL-3.0；仅运行期读取，不复制进本仓库 |
| [PRTS Wiki](https://prts.wiki/) `api.php` | 明日方舟活动与卡池的补充信息 | 内容为 CC BY-NC-SA 4.0（署名—非商业性使用—相同方式共享）；本项目仅通过其公开 API 读取并作非商业用途展示 |
| 游戏官方接口（`ef-webview.hypergryph.com`） | 卡池横幅等展示素材 | 权利归各游戏权利人，仅作功能展示 |

检索所需的干员昵称、简称与专武别名表随代码分发（`app/tools/data/endfield_aliases.json`，MIT，来自上述仓库）。若相关站点调整条款或要求停止使用，应移除对应数据源；界面中的资料库内容不改变游戏内实际数值，以游戏内公告为准。

本项目未移植 Priestess-bot 的哔哩哔哩攻略视频搜索：该接口的 `robots.txt` 声明 `Disallow: /`，在获得明确许可前不作为功能提供。

## 多游戏活动日历数据源（StarRailAssistant）

除终末地以外的活动日历（原神、崩坏：星穹铁道、绝区零、鸣潮、异环、星塔旅人、明日方舟）读取 [StarRailAssistant](https://starrailassistant.top) 托管的公开活动 JSON（`https://starrailassistant.top/api/v1/activity/{game}.json`）。该数据由 StarRailAssistant 项目方定期抓取维护，取数发生在对方服务器上；本项目只读取其公开接口，不直接抓取游戏官方站点，也不复制或再分发其数据。结果仅缓存在用户本机数据目录（`wiki/calendar-<game>.json`，默认有效期 30 分钟），随用户删除本机数据而消失。

接口不可用时一律静默降级：优先回落到本机缓存中上一次成功获取的结果，仍无数据时返回空列表并在该游戏的说明里注明原因；单个游戏失败不影响其余游戏，也不影响其它功能。终末地以本机 AKEData 解包索引为准、SRA 仅在其没有活动时补位，明日方舟另有本机解包游戏表（见上一节）作为第二降级来源。若对方调整条款或要求停止使用，应移除对应数据源。界面中的活动信息不改变游戏内实际内容，以游戏内公告为准。

## Android 本地运行时

Android 通过 Chaquopy 17.2.0（MIT）嵌入 CPython（PSF License）。ZXing 3.5.3（Apache-2.0）生成登录二维码。Pydantic Core 的 Android wheel 由 strainhzj/android-wheels 提供，使用 Pydantic 的 MIT 许可。本地滑块使用 NumPy 1.26.2（BSD-3-Clause，[全文](docs/licenses/numpy.txt)）和 Pillow 11.0.0（HPND，[全文](docs/licenses/pillow.txt)）。两种 ABI 的 wheel 在构建前核对 SHA-256，Python 依赖保留 wheel 的许可文件。旧版运行时的 MPL-2.0 文本留存于 `docs/licenses/Pyodide.txt`。 [Chaquopy](https://github.com/chaquo/chaquopy) · [MIT 许可](docs/licenses/Chaquopy.txt) · [CPython 许可](https://docs.python.org/3.12/license.html) · [ZXing](https://github.com/zxing/zxing) · [Android wheels](https://github.com/strainhzj/android-wheels)
## 界面组件与设计参考

Android 页面使用 Miuix 0.5.1（Copyright 2025, miuix-kotlin-multiplatform contributors）、Jetpack Compose、AndroidX Activity Compose 和 Kotlin 运行库，均采用 Apache-2.0。许可证全文随 APK 的 `licenses/Miuix.txt` 分发。Vue 3 与 Ant Design Vue 4 页面沿用 Miuix 的设计参考。 [Miuix 源码](https://github.com/compose-miuix-ui/miuix/tree/v0.5.1) · [Apache-2.0 全文](docs/licenses/Miuix.txt) · [组件映射](docs/UI-STANDARDS.md)

## 安全更新中的依赖

FastAPI 的新增依赖 [annotated-doc](https://github.com/fastapi/annotated-doc) 适用 MIT，[OpenTelemetry Python API](https://github.com/open-telemetry/opentelemetry-python) 适用 Apache-2.0。FastAPI（MIT）、Starlette（BSD-3-Clause）、Pillow（MIT-CMU）及前端依赖继续保留各自许可。Android wheel 的 dist-info 中附带原始许可证；桌面分发保留 Python 包元数据和本文件。前端构建用 minimatch（ISC）与 tinypool（MIT）的固定安全版本仅用于开发和打包，不进入渲染进程运行依赖。
