"""诊断日志：重启后仍能从本机日志文件回填，避免日志页一片空白。"""

from pathlib import Path

from app.services.diagnostics import Diagnostics


def test_snapshot_restores_entries_from_log_file(tmp_path: Path):
    logs = tmp_path / "logs"
    logs.mkdir()
    (logs / "community.log").write_text(
        "2026-12-01 10:58:46.504 | WARNING  | 社区应用 | abc123 | 完成 GET /api/gacha HTTP=422 耗时=0ms\n"
        "2026-12-01 10:58:47.000 | INFO     | 社区应用 | - | 更好的MAS工具包 0.3.0-beta.1 启动\n",
        encoding="utf-8",
    )

    entries = Diagnostics(logs).snapshot()

    assert [entry.level for entry in entries] == ["WARNING", "INFO"]
    assert entries[0].requestId == "abc123"
    assert entries[1].module == "社区应用"
    assert entries[1].message.startswith("更好的MAS工具包")


def test_snapshot_without_log_file_is_empty(tmp_path: Path):
    assert Diagnostics(tmp_path / "logs").snapshot() == []


def test_snapshot_ignores_partial_lines(tmp_path: Path):
    logs = tmp_path / "logs"
    logs.mkdir()
    (logs / "community.log").write_text(
        "2026-12-01 10:58:46.504 | WARNING  | 社区应用 | - | 记录\n乱码残行\n",
        encoding="utf-8",
    )

    entries = Diagnostics(logs).snapshot()

    assert len(entries) == 1
    assert entries[0].message == "记录"
