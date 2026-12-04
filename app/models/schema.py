#   AUTO-MAS: A Multi-Script, Multi-Config Management and Automation Software
#   Copyright © 2024-2025 DLmaster361
#   Copyright © 2025 MoeSnowyFox
#   Copyright © 2025-2026 AUTO-MAS Team

#   This file is part of AUTO-MAS.

#   AUTO-MAS is free software: you can redistribute it and/or modify
#   it under the terms of the GNU Affero General Public License as
#   published by the Free Software Foundation, either version 3 of
#   the License, or (at your option) any later version.

#   AUTO-MAS is distributed in the hope that it will be useful,
#   but WITHOUT ANY WARRANTY; without even the implied warranty
#   of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See
#   the GNU Affero General Public License for more details.

#   You should have received a copy of the GNU Affero General Public License
#   along with AUTO-MAS. If not, see <https://www.gnu.org/licenses/>.

#   Contact: DLmaster_361@163.com

from typing import Annotated, Literal

from pydantic import BaseModel, ConfigDict, Field, SecretStr, StringConstraints

from app.models.config import AccountData, SettingsData
from app.models.gacha import GachaGame, GachaRecord


class OutBase(BaseModel):
    code: int = Field(default=200, description="状态码")
    status: str = Field(default="success", description="操作状态")
    message: str = Field(default="操作成功", description="操作消息")


class GameSignAccountGroupConfig(BaseModel):
    """游戏社区账号组配置"""

    # 上限与存储模型 AccountData.Name（app/models/config.py）保持一致：请求模型
    # 缺约束时，超长名称会落到存储模型的校验里，被 main.py 的 ValueError 处理器
    # 当成业务错误回成 400 并带出 pydantic 原文。
    Name: str | None = Field(default=None, max_length=80, description="账号组名称")
    Enabled: bool | None = Field(default=None, description="是否启用")
    MiyousheToken: str | None = Field(default=None, description="米游社登录凭证")
    MiyousheDeviceId: str | None = Field(
        default=None,
        description="米游社安卓设备 ID，仅用于绝区零便笺",
        repr=False,
    )
    MiyousheDeviceFp: str | None = Field(
        default=None,
        description="米游社安卓设备指纹，仅用于绝区零便笺",
        repr=False,
    )
    CloudGenshinToken: str | None = Field(
        default=None,
        description="云原神 combo token",
    )
    KuroToken: str | None = Field(default=None, description="库街区登录凭证")
    SklandToken: str | None = Field(default=None, description="森空岛登录凭证")
    TaygedoToken: str | None = Field(default=None, description="塔吉多及云异环登录凭证")
    JiaojiaojiaoToken: str | None = Field(
        default=None, max_length=12500, repr=False, description="皎皎角 App 凭据 JSON，空串解绑"
    )
    LastSignDate: str | None = Field(default=None, description="账号组上次签到日期")


class CommunityActivityTaskOut(BaseModel):
    """日常活动中的单项任务。"""

    name: str = Field(..., description="任务名称")
    completed: int = Field(..., description="已完成数量")
    target: int = Field(..., description="目标数量")
    status: str = Field(..., description="任务状态")
    period: str = Field(default="daily", description="任务周期")


class CommunityActivityResourceOut(BaseModel):
    """日常活动中的可用资源。"""

    name: str = Field(..., description="资源名称")
    current: int = Field(..., description="当前数量")
    target: int = Field(..., description="容量上限")
    status: str = Field(..., description="资源状态")


class CommunityActivitySnapshotOut(BaseModel):
    """单个游戏角色的日常活动快照。"""

    account: str = Field(..., description="账号组名称")
    accountUid: str = Field(..., description="账号组 UUID")
    game: str = Field(..., description="游戏名称")
    platform: str = Field(..., description="社区平台名称")
    status: Literal["success", "empty", "limited", "unavailable", "failed"] = Field(
        ..., description="活动查询状态"
    )
    completed: int | None = Field(default=None, description="已完成数量")
    target: int | None = Field(default=None, description="目标数量")
    tasks: list[CommunityActivityTaskOut] = Field(
        default_factory=list, description="每日任务"
    )
    resources: list[CommunityActivityResourceOut] = Field(
        default_factory=list, description="可用资源"
    )
    reason: str = Field(default="", description="失败或受限原因")
    updatedAt: str = Field(default="", description="查询时间")
    roleName: str = Field(default="", description="角色名称")
    roleUid: str = Field(default="", description="角色 UID")
    server: str = Field(default="", description="角色区服")
    source: str = Field(default="", description="已确认的数据来源路径")


class CommunityActivityOut(OutBase):
    """游戏社区日常活动查询响应。"""

    data: list[CommunityActivitySnapshotOut] = Field(
        default_factory=list, description="按账号和游戏拆分的活动快照"
    )


class AccountOut(BaseModel):
    uid: str
    data: AccountData
    jiaojiaojiaoConfigured: bool = False
    credentialStatus: dict[str, str] = Field(
        default_factory=dict, description="各社区凭据的本地/在线校验状态"
    )


class AccountsOut(OutBase):
    data: list[AccountOut]


class AccountCreateIn(BaseModel):
    Name: Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=80)]
    Enabled: bool = True


class AccountCreateOut(OutBase):
    data: AccountOut


class AccountUpdateIn(BaseModel):
    accountId: str
    data: GameSignAccountGroupConfig


class AccountIdIn(BaseModel):
    accountId: str


class AccountRolesIn(AccountIdIn):
    platform: Literal["森空岛", "米游社", "库街区", "塔吉多"]


class AccountRoleOut(BaseModel):
    game: str
    roleUid: str
    roleName: str = ""
    server: str = ""


class AccountRolesOut(OutBase):
    data: list[AccountRoleOut] = Field(default_factory=list)
    warnings: list[str] = Field(default_factory=list)


class AccountReorderIn(BaseModel):
    order: list[str]


class SettingsOut(OutBase):
    data: SettingsData
    yunmaConfigured: bool = False
    localConnections: bool = Field(
        default=True, description="是否能连接后端主机的 MAS 与代理；纯 Workers 为 false"
    )


class ActivityQueryIn(BaseModel):
    accountIds: list[str] | None = None
    # 手动刷新显式绕过便笺缓存；自动进入页面仍走缓存，避免反复全量查询。
    refresh: bool = False


class SignDetailInfo(BaseModel):
    """一次游戏签到或账号共享的社区签到结果。"""

    kind: Literal["game", "community"] = Field(..., description="签到任务类型")
    status: str = ""
    reward: str = ""
    reason: str = ""


class SignGameOut(BaseModel):
    account: str = ""
    game: str = ""
    status: str = ""
    reward: str = ""
    reason: str = ""
    signedAt: str = Field(default="", description="实际执行时间，ISO 8601 北京时间")
    details: list[SignDetailInfo] = Field(
        default_factory=list,
        description="分项签到结果；空列表表示旧版合并结果，共享社区签到只出现一次",
    )


class SignAccountOut(BaseModel):
    account_alias: str = ""
    account_uid: str = ""
    games: list[SignGameOut] = Field(default_factory=list)


class StatusOut(OutBase):
    running: bool = False
    activityRunning: bool = False
    revision: int = 0
    today: str = Field(default="", description="服务端北京时间日期")
    results: dict[str, list[SignAccountOut]] = Field(default_factory=dict)


class QrCreateOut(OutBase):
    ticket: str = ""
    qr_url: str = ""
    device: str = ""


class QrCheckIn(BaseModel):
    ticket: str
    device: str


class QrCheckOut(OutBase):
    cookies_str: str = Field(default="", repr=False)
    scan_code: str = Field(default="", repr=False)


class QrSaveIn(BaseModel):
    account_uid: str
    cookie: str = Field(default="", repr=False)
    scan_code: str = Field(default="", repr=False)


class TaygedoLoginIn(BaseModel):
    accountId: str
    phone: str = Field(min_length=1, repr=False)
    password: SecretStr = Field(min_length=1)


class KuroSmsCreateIn(BaseModel):
    accountId: str
    phone: SecretStr = Field(min_length=11, max_length=11)


class KuroSmsCreateOut(OutBase):
    sessionId: str
    captchaId: str
    expiresIn: int = 600


class KuroSmsSessionIn(BaseModel):
    sessionId: str = Field(min_length=1, max_length=100, repr=False)


class GeetestV4Data(BaseModel):
    captcha_id: str = Field(min_length=1, max_length=100)
    lot_number: str = Field(min_length=1, max_length=200, repr=False)
    pass_token: str = Field(min_length=1, max_length=4096, repr=False)
    gen_time: str = Field(min_length=1, max_length=100)
    captcha_output: str = Field(min_length=1, max_length=8192, repr=False)


class KuroSmsSendIn(KuroSmsSessionIn):
    verification: GeetestV4Data


class KuroSmsAutomaticOut(OutBase):
    sent: bool = False


class KuroSmsLoginIn(KuroSmsSessionIn):
    smsCode: SecretStr = Field(min_length=6, max_length=6)


class JiaojiaojiaoSmsCreateIn(AccountIdIn):
    phone: SecretStr = Field(min_length=11, max_length=11)


class JiaojiaojiaoSmsCreateOut(OutBase):
    sessionId: str
    captchaId: str


class JiaojiaojiaoSmsSessionIn(BaseModel):
    sessionId: str = Field(min_length=32, max_length=128)


class JiaojiaojiaoSmsSendIn(JiaojiaojiaoSmsSessionIn):
    verification: SecretStr = Field(min_length=3, max_length=8192)


class JiaojiaojiaoSmsLoginIn(JiaojiaojiaoSmsSessionIn):
    smsCode: SecretStr = Field(min_length=4, max_length=8)


class MiyousheVerificationOut(BaseModel):
    sessionId: str
    accountId: str
    label: str
    gt: str
    challenge: str = Field(repr=False)


class MiyousheVerificationsOut(OutBase):
    data: list[MiyousheVerificationOut] = Field(default_factory=list)


class GeetestV3Data(BaseModel):
    geetest_challenge: str = Field(min_length=1, max_length=300, repr=False)
    geetest_validate: str = Field(min_length=1, max_length=4096, repr=False)
    geetest_seccode: str = Field(min_length=1, max_length=4096, repr=False)


class MiyousheVerificationIn(BaseModel):
    sessionId: str = Field(min_length=1, max_length=100, repr=False)
    verification: GeetestV3Data


class GachaFetchIn(BaseModel):
    game: GachaGame
    source: SecretStr = Field(default=SecretStr(""), max_length=16000)
    accountId: str = ""
    playerUid: str = Field(default="", max_length=120)
    timezone: int = Field(default=8, ge=-12, le=14)
    maxPages: int = Field(default=100, ge=1, le=500)


class GachaImportIn(BaseModel):
    game: GachaGame
    payload: SecretStr = Field(min_length=2, max_length=20_000_000)


class GachaHeyboxIn(BaseModel):
    """小黑盒「抽卡分析」响应文本：只做纯转换，不联网、不保存原始内容。"""

    game: Literal["endfield"] = "endfield"
    # 与前端校验、app/tools/gacha_heybox.py 的 HEYBOX_ID_PATTERN 保持一致。
    heyboxId: str = Field(
        min_length=4, max_length=12, pattern=r"^[0-9]{4,12}$", description="小黑盒 ID"
    )
    playerUid: str = Field(min_length=1, max_length=120, description="游戏 UID")
    # 与 GachaImportIn 的上限同量级；小黑盒单账号 overview 通常不到 1MB。
    payload: SecretStr = Field(min_length=2, max_length=2_000_000)


class GachaCookieFetchIn(BaseModel):
    """米游社 Cookie 换 authkey 的读取入参；cookie 只在本次请求内使用。"""

    game: Literal["genshin", "starrail", "zzz"]
    accountId: str = Field(
        default="", description="账号组 ID；cookie 留空时从这里取已绑定的米游社凭据"
    )
    playerUid: str = Field(
        min_length=1, max_length=120, description="游戏 UID（纯数字）"
    )
    # 与 GachaFetchIn 的 source 同一上限；只在内存里用于换 authkey，不落盘。
    cookie: SecretStr = Field(
        default=SecretStr(""),
        max_length=16000,
        description="米游社 Cookie；留空则用账号组里保存的那份",
    )
    region: str = Field(
        default="",
        max_length=32,
        description="区域，如 cn_gf01/prod_gf_cn；留空按 UID 推断",
    )
    timezone: int = Field(default=8, ge=-12, le=14)
    maxPages: int = Field(default=100, ge=1, le=500)


class GachaUpdateOut(OutBase):
    added: int = 0
    fetched: int = 0
    warnings: list[str] = Field(default_factory=list)


class GachaHeyboxOut(OutBase):
    """小黑盒补录结果：added 是新增、replaced 是被替换的旧补录行。"""

    added: int = 0
    replaced: int = 0
    skipped: list[str] = Field(default_factory=list)
    warnings: list[str] = Field(default_factory=list)


class GachaPoolOut(BaseModel):
    poolType: str
    poolName: str
    total: int
    topRarity: int
    topCount: int
    sinceTop: int


class GachaRecordsOut(OutBase):
    data: list[GachaRecord] = Field(default_factory=list)
    total: int = 0
    players: list[str] = Field(default_factory=list)
    pools: list[GachaPoolOut] = Field(default_factory=list)


class GachaExportOut(OutBase):
    filename: str
    content: str


class MasQueueOut(BaseModel):
    id: str
    name: str


class MasTaskOut(BaseModel):
    id: str
    mode: str
    stopping: bool = False


class MasSnapshotOut(OutBase):
    baseUrl: str
    queues: list[MasQueueOut] = Field(default_factory=list)
    tasks: list[MasTaskOut] = Field(default_factory=list)


class MasStartIn(BaseModel):
    taskId: str = Field(min_length=1, max_length=120)
    mode: Literal["AutoProxy", "CycleRun"] = "AutoProxy"


class MasStopIn(BaseModel):
    taskId: str = Field(min_length=1, max_length=120)


class MasStartOut(OutBase):
    taskId: str


class SessionLoginIn(BaseModel):
    password: SecretStr = Field(min_length=1, max_length=512)


class SessionOut(OutBase):
    key: str = Field(default="", repr=False)
    loginRequired: bool = False


class CloudAccountIn(BaseModel):
    """本地账号上传到云端执行；token 只用于本次请求，云端不持久化。"""

    uid: str = Field(min_length=1, max_length=120)
    name: str = Field(default="", max_length=80)
    tokens: dict[str, str] = Field(default_factory=dict)
    enabled: bool = True


class CloudSyncIn(BaseModel):
    """云端签到同步请求：本地把账号 token 与执行开关交给云端。"""

    # 每个账号都会在云端逐个发起签到，列表不设上限等于接受任意规模的扇出。
    accounts: list[CloudAccountIn] = Field(default_factory=list, max_length=200)
    miyoushe_bbs: bool = True


class CloudSyncResult(BaseModel):
    """云端签到单个结果。"""

    account_uid: str = ""
    account: str = ""
    game: str = ""
    platform: str = ""
    status: str = ""
    reward: str = ""
    reason: str = ""
    signedAt: str = ""


class CloudSyncOut(OutBase):
    # message 沿用 OutBase 的同名同默认字段，此处不再重复声明。
    data: list[CloudSyncResult] = Field(default_factory=list)


RelayCommandType = Literal["mas.snapshot", "mas.start", "mas.stop", "sign.run"]


class RelayCommandIn(BaseModel):
    """控制端下发的转发指令；类型受白名单限制，payload 形状由执行层校验。"""

    type: RelayCommandType
    payload: dict = Field(default_factory=dict)


class RelayCommandOut(BaseModel):
    """转发层下发给执行层的指令信封；version 供通道升级使用。"""

    id: str = Field(min_length=1, max_length=80)
    type: str = Field(min_length=1, max_length=40)
    payload: dict = Field(default_factory=dict)
    createdAt: str = ""
    expireAt: str = ""
    version: int = 1


class RelayPollIn(BaseModel):
    nodeId: str = Field(min_length=1, max_length=80)


class RelayPollOut(OutBase):
    data: RelayCommandOut | None = None


class RelayCommandAcceptedOut(OutBase):
    id: str


class RelayResultIn(BaseModel):
    """执行层回传的指令结果；data 只允许 JSON 兼容值。"""

    nodeId: str = Field(min_length=1, max_length=80)
    commandId: str = Field(min_length=1, max_length=80)
    ok: bool
    data: dict = Field(default_factory=dict)
    error: str = Field(default="", max_length=2000)
    finishedAt: str = ""


class RelayNodeOut(BaseModel):
    nodeId: str
    online: bool
    lastSeenAt: str = ""


class RelayNodesOut(OutBase):
    data: list[RelayNodeOut] = Field(default_factory=list)


class RelayCommandStatusOut(OutBase):
    id: str
    type: str = ""
    commandStatus: str = "unknown"
    result: dict | None = None


class LogEntryInfo(BaseModel):
    id: int
    time: str
    level: str
    module: str
    requestId: str
    message: str


class LogsOut(OutBase):
    data: list[LogEntryInfo] = Field(default_factory=list)
    capacity: int = 2000
    fileAvailable: bool = False


class LogExportOut(OutBase):
    filename: str
    content: str


class ClientLogIn(BaseModel):
    level: Literal["DEBUG", "INFO", "WARNING", "ERROR"]
    module: str = Field(min_length=1, max_length=80)
    message: str = Field(min_length=1, max_length=12000, repr=False)


# ── 终末地资料库与活动日历 ─────────────────────────────────────────────
# 资料卡片统一为 sections / fields（可选 table），前端只做通用渲染；取不到的数值一律
# 用空字符串或空列表，不用 None，避免前端渲染出 "null"。

WikiEntryKind = Literal["character", "weapon", "equipSuit", "dungeon", "enemy"]
# 日历覆盖的游戏，对应 SRA 的 end/ak/ys/sr/zzz/ww/nte/xtlr/infinitynikki
# （见 app/tools/sra_activity.py）。
# 终末地也在其中：它的权威数据是本机 AKEData 索引里的日历，SRA 只在索引缺活动时补位，
# 降级顺序写在 app/services/game_calendar.py 与 WikiStore.calendar_outcomes。
WikiCalendarGame = Literal[
    "endfield",
    "arknights",
    "genshin",
    "starrail",
    "zenless",
    "wutheringwaves",
    "nte",
    "stellasora",
    "infinitynikki",
]


class WikiCountsOut(BaseModel):
    """资料库各类条目的数量。"""

    characters: int = 0
    weapons: int = 0
    equipSuits: int = 0
    dungeons: int = 0
    enemies: int = 0
    activities: int = 0


class WikiStatusDataOut(BaseModel):
    """资料库状态；ready=false 时 counts 全为 0，problems 为空。"""

    # 契约字段名为 schema；BaseModel 上已有同名方法，因此用别名映射，序列化仍输出 schema。
    model_config = ConfigDict(populate_by_name=True)

    ready: bool = False
    version: str = ""
    updatedAt: str = Field(default="", description="上次同步时间，ISO 8601 北京时间")
    schema_: int = Field(
        default=0,
        alias="schema",
        description="本机索引的布局版本，与程序不一致时需要重建",
    )
    counts: WikiCountsOut = Field(default_factory=WikiCountsOut)
    problems: list[str] = Field(default_factory=list, description="数据体检发现的问题")
    message: str = ""


class WikiStatusOut(OutBase):
    data: WikiStatusDataOut = Field(default_factory=WikiStatusDataOut)


class WikiSyncIn(BaseModel):
    """手动同步请求；force=true 时即使版本未变也重建索引。"""

    force: bool = False


class WikiSearchItemOut(BaseModel):
    kind: WikiEntryKind
    id: str
    name: str
    subtitle: str = ""
    icon: str = ""


class WikiSearchOut(OutBase):
    data: list[WikiSearchItemOut] = Field(default_factory=list)


class WikiFieldOut(BaseModel):
    label: str
    value: str = ""


class WikiTableOut(BaseModel):
    columns: list[str] = Field(default_factory=list)
    rows: list[list[str]] = Field(default_factory=list)


class WikiSectionOut(BaseModel):
    title: str
    fields: list[WikiFieldOut] = Field(default_factory=list)
    table: WikiTableOut | None = None


class WikiEntryDataOut(BaseModel):
    kind: WikiEntryKind
    id: str
    name: str
    subtitle: str = ""
    icon: str = ""
    tags: list[str] = Field(default_factory=list)
    sections: list[WikiSectionOut] = Field(default_factory=list)


class WikiEntryOut(OutBase):
    data: WikiEntryDataOut


class WikiCalendarRowOut(BaseModel):
    game: WikiCalendarGame
    kind: Literal["activity", "gacha"]
    title: str
    subtitle: str = ""
    startsAt: str = Field(default="", description="ISO 8601 北京时间；常驻活动为空")
    endsAt: str = ""
    banner: str = ""
    status: str = Field(default="", description="进行中 / 即将开始 / 已结束 / 常驻")


class WikiCalendarOut(OutBase):
    data: list[WikiCalendarRowOut] = Field(default_factory=list)


class WikiCalendarGameOut(BaseModel):
    """单个游戏的日历；某个游戏取不到数据时只影响它自己。"""

    game: WikiCalendarGame
    # 中文展示名用后端常量给出，前端不必再维护一份游戏名映射。
    name: str = ""
    source: str = Field(
        default="",
        description="数据来源：sra / cache（TTL 内缓存）/ stale-cache（回落到上次成功结果）"
        " / local（本机解包索引）/ none（无数据）",
    )
    version: str = Field(default="", description="SRA 上的版本号；没有时为空")
    versionName: str = Field(default="", description="当前版本名，前端可作卡片标题")
    cover: str = Field(default="", description="当前版本主视觉；缺失是常态，前端需自备占位")
    activities: list[WikiCalendarRowOut] = Field(default_factory=list)
    message: str = ""


class WikiCalendarAllOut(OutBase):
    data: list[WikiCalendarGameOut] = Field(default_factory=list)
