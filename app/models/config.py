"""独立项目的持久化数据定义，不携带 MAS 专项任务配置。"""

from typing import Literal

from pydantic import BaseModel, ConfigDict, Field, model_validator

from app.models.gacha import GachaRecord


class AccountData(BaseModel):
    model_config = ConfigDict(extra="forbid")

    Name: str = Field(default="新账号", max_length=80)
    Enabled: bool = True
    MiyousheToken: str = Field(default="", repr=False)
    MiyousheDeviceId: str = Field(default="", repr=False)
    MiyousheDeviceFp: str = Field(default="", repr=False)
    CloudGenshinToken: str = Field(default="", repr=False)
    KuroToken: str = Field(default="", repr=False)
    SklandToken: str = Field(default="", repr=False)
    TaygedoToken: str = Field(default="", repr=False)
    JiaojiaojiaoToken: str = Field(default="", repr=False)
    LastSignDate: str = ""


class SettingsData(BaseModel):
    model_config = ConfigDict(extra="forbid")

    Enabled: bool = True
    ActivityEnabled: bool = True
    MiyousheBbsEnabled: bool = True
    RunOnStartup: bool = False
    ScheduledRun: bool = False
    ScheduledTime: str = Field(default="08:00", pattern=r"^([01]\d|2[0-3]):[0-5]\d$")
    Theme: Literal["light", "dark", "system"] = "system"
    Proxy: str = Field(default="", repr=False)
    CaptchaMode: Literal["manual", "local", "local_yunma"] = "local"
    YunmaToken: str | None = Field(default=None, repr=False)
    MasBaseUrl: str = Field(default="http://127.0.0.1:36163", max_length=200)
    CloudMode: bool = False
    CloudBaseUrl: str = Field(default="", max_length=300)
    CloudPassword: str = Field(default="", repr=False, max_length=512)
    RelayEnabled: bool = False
    LightMode: bool = False
    OnboardingDismissed: bool = Field(
        default=False, description="已完成或跳过首次引导；更换桌面端口后仍然生效"
    )
    # 液态玻璃材质开关：关闭后界面退化为半透明实色面板（低端机与远程桌面更省性能）。
    GlassEffect: bool = True

    @model_validator(mode="before")
    @classmethod
    def _drop_legacy_keys(cls, data: object) -> object:
        """旧持久化数据含已废除的 LowPerformanceMode；extra=forbid 下需先清洗。"""
        if isinstance(data, dict):
            data.pop("LowPerformanceMode", None)
        return data


class SavedState(BaseModel):
    model_config = ConfigDict(extra="forbid")

    version: Literal[1] = 1
    settings: SettingsData = Field(default_factory=SettingsData)
    accounts: dict[str, AccountData] = Field(default_factory=dict)
    results: list[dict[str, object]] = Field(default_factory=list)
    lastScheduledDate: str = ""
    gacha: list[GachaRecord] = Field(default_factory=list)
