"""打包数据文件回归测试：随包分发的非 Python 文件必须被显式收集。

背景：只收集 Python 源文件的打包器会漏掉 app/tools/data/endfield_aliases.json。漏掉不会崩，
但资料库检索会静默退化成"只能按索引里的正式名搜索"，昵称/简称/同音字全部
失效——用户看到的是"搜不到"，日志里什么都没有。这里把"必须显式收集"钉住。
"""

from __future__ import annotations

import json
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DATA_DIR = ROOT / "app" / "tools" / "data"
ALIASES = DATA_DIR / "endfield_aliases.json"


def test_aliases_file_exists_and_is_complete():
    """昵称表必须存在且内容可用：空表等同于检索能力失效。"""

    assert ALIASES.is_file(), "缺少昵称表 app/tools/data/endfield_aliases.json"
    payload = json.loads(ALIASES.read_text(encoding="utf-8"))
    assert payload.get("operators"), "昵称表缺少 operators"
    assert payload.get("weapons"), "昵称表缺少 weapons"


def test_windows_build_bundles_tool_data():
    """Windows 打包脚本必须用 --add-data 带上数据目录。"""

    script = (ROOT / "scripts" / "build-desktop.ps1").read_text(encoding="utf-8")
    assert "--add-data" in script, "build-desktop.ps1 未使用 --add-data 收集数据文件"
    assert "app/tools/data" in script or "app\\tools\\data" in script, (
        "build-desktop.ps1 的 --add-data 未指向 app/tools/data"
    )


def test_android_build_bundles_tool_data(tmp_path, monkeypatch):
    """原生 APK 保留静态资料，同时排除 Android 不提供的服务模块。"""
    import runpy

    script = runpy.run_path(str(ROOT / "scripts" / "prepare-android-native.py"))
    sync = script["sync"]
    monkeypatch.setitem(sync.__globals__, "OUTPUT", tmp_path)
    sync()
    assert (tmp_path / "python/app/tools/data/endfield_aliases.json").read_bytes() == ALIASES.read_bytes()
    assert not (tmp_path / "python/app/api/mas.py").exists()
    assert not (tmp_path / "assets/index.html").exists()


def test_desktop_bundle_includes_tray_icon():
    """托盘图标必须随包进 resources：轻量模式靠它唤回窗口。"""

    config = (ROOT / "frontend" / "electron-builder.cjs").read_text(encoding="utf-8")
    assert "community.ico" in config, "electron-builder.cjs 未把托盘图标放进 extraResources"
    assert "to: 'community.ico'" in config or 'to: "community.ico"' in config, (
        "托盘图标没有落到 resources 根目录，main.cts 的 trayIconPath() 找不到它"
    )


def test_light_mode_refuses_to_hide_without_tray_icon():
    """托盘图标不可用时不能进入轻量模式：窗口销毁后就没有唤回入口了。"""

    main = (ROOT / "frontend" / "electron" / "main.cts").read_text(encoding="utf-8")
    assert "trayHasIcon" in main, "main.cts 没有记录托盘图标是否可用"
    assert "无法进入轻量模式" in main, "托盘图标缺失时应拒绝进入轻量模式并提示"


def test_desktop_verifier_checks_bundled_data():
    """发行校验要能在打包漏文件时失败，而不是等用户发现搜不到。"""

    script = (ROOT / "scripts" / "verify-desktop.py").read_text(encoding="utf-8")
    assert "endfield_aliases.json" in script, (
        "verify-desktop.py 未校验随包数据文件"
    )
    assert "community.ico" in script, "verify-desktop.py 未校验托盘图标是否随包"
