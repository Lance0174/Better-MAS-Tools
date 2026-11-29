"""在独立模拟器运行真实 Android 界面和业务引擎。仅安装无联网权限的 E2E APK。"""

import argparse
import json
import re
import shlex
import subprocess
import tempfile
import time
import xml.etree.ElementTree as ET
from pathlib import Path

PACKAGE = "io.github.lance0174.bmat.e2e"
ACTIVITY = f"{PACKAGE}/io.github.lance0174.bmat.MainActivity"
VIEW_PATH = "/data/local/tmp/bmt-e2e-window.xml"
IMPORT_PATH = "/sdcard/Download/bmt-e2e-record.json"
ROOT = Path(__file__).resolve().parents[1]


def command(args, *, timeout=24, check=True):
    result = subprocess.run(
        args, check=check, capture_output=True, timeout=timeout, encoding="utf-8", errors="replace"
    )
    return result.stdout.strip()


def labels(node):
    return [re.sub(r"\s+", "", node.get(key, "")) for key in ("text", "content-desc")]


def nodes(tree, label):
    normalized = re.sub(r"\s+", "", label)
    return [node for node in tree.iter("node") if normalized in labels(node) and visible(node)]


def visible(node):
    return node.get("bounds") not in (None, "[0,0][0,0]")


class Device:
    def __init__(self, adb, serial, port):
        self.adb = [adb, "-P", str(port), "-s", serial]

    def run(self, *args, **options):
        return command([*self.adb, *args], **options)

    def shell(self, *args, **options):
        return self.run("shell", *args, **options)

    def tree(self):
        self.shell("rm", "-f", VIEW_PATH)
        self.shell("uiautomator", "dump", VIEW_PATH, timeout=12, check=False)
        data = self.shell("cat", VIEW_PATH, check=False)
        return ET.fromstring(data[data.index("<?xml"):data.index("</hierarchy>") + 12])

    def wait(self, description, predicate, seconds=25):
        deadline = time.monotonic() + seconds
        last_labels = []
        while time.monotonic() < deadline:
            try:
                tree = self.tree()
                if predicate(tree):
                    return tree
                last_labels = [
                    text for node in tree.iter("node") if node.get("package") == PACKAGE and visible(node)
                    and node.get("password") != "true"
                    for text in labels(node) if text
                ][:35]
            except (ET.ParseError, ValueError, subprocess.CalledProcessError, subprocess.TimeoutExpired):
                pass
            time.sleep(0.3)
        raise AssertionError(f"{description}；当前界面 {last_labels}")

    def see(self, label, seconds=25):
        return self.wait(f"显示「{label}」", lambda tree: nodes(tree, label), seconds)

    def gone(self, label, seconds=25):
        return self.wait(f"关闭「{label}」", lambda tree: not nodes(tree, label), seconds)

    def tap(self, label, seconds=25):
        def targets(tree):
            return [node for node in nodes(tree, label) if node.get("enabled") != "false"]

        tree = self.wait(f"可点击「{label}」", targets, seconds)
        candidates = targets(tree)
        node = next((node for node in candidates if node.get("clickable") == "true"), candidates[0])
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds")))
        self.shell("input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))

    def fill(self, label, value):
        self.tap(label)
        self.shell("input", "text", shlex.quote(value.replace(" ", "%s")))

    def back(self):
        self.shell("input", "keyevent", "4")

    def scroll(self):
        width, height = map(int, re.findall(r"(\d+)x(\d+)", self.shell("wm", "size"))[-1])
        self.shell("input", "swipe", str(width // 2), str(height * 7 // 10),
                   str(width // 2), str(height * 3 // 10), "350")

    def restart(self):
        self.shell("am", "force-stop", PACKAGE)
        output = self.shell("am", "start", "-W", "-n", ACTIVITY, timeout=35)
        assert "Status: ok" in output, output

    def bound(self, provider):
        def row_bound(tree):
            parents = {child: parent for parent in tree.iter("node") for child in parent}
            for node in nodes(tree, provider):
                while node is not None:
                    if node.get("clickable") == "true":
                        if nodes(node, "已绑定"):
                            return True
                        break
                    node = parents.get(node)
            return False

        self.wait(f"「{provider}」显示已绑定", row_bound)


def startup(device):
    device.restart()
    device.tap("跳过", 60)
    device.gone("开始使用")
    device.see("今日签到")
    device.see("合成活动版本")
    device.restart()
    device.see("今日签到", 60)
    device.gone("开始使用")


def account(device):
    device.tap("账号管理")
    device.tap("新建账号")
    device.tap("森空岛")
    device.see("请输入账号名称")
    device.tap("确认")
    tree = device.see("保存")
    if any(node.get("enabled") != "false" for node in nodes(tree, "保存")):
        device.tap("保存")
        device.see("社区绑定")
    device.tap("返回")
    device.see("还没有账号")
    device.tap("新建账号")
    device.fill("账号名称", " BMT-e2e ")
    device.tap("保存")
    device.tap("BMT-e2e")
    device.see("社区绑定")


def skland(device):
    device.tap("森空岛")
    device.see("打开森空岛 App 扫码")
    device.back()
    device.gone("绑定森空岛")
    device.tap("森空岛")
    device.see("二维码已失效，请刷新")
    device.tap("刷新二维码")
    device.see("已扫码，请在手机上确认")
    device.gone("绑定森空岛")
    device.bound("森空岛")


def role_name(device):
    device.tap("使用游戏角色名")
    device.tap("合成博士")
    device.tap("保存")
    device.tap("合成博士")
    device.bound("森空岛")


def notes_and_sign(device):
    device.restart()
    device.see("今日签到", 60)
    device.tap("便笺")
    device.see("80 / 135")
    device.tap("合成博士")
    device.see("选择账号")
    device.tap("关闭")
    device.tap("首页")
    device.tap("今日签到")
    device.tap("立即签到")
    device.see("成功")


def open_account(device):
    device.restart()
    device.see("今日签到", 60)
    device.tap("账号管理")
    device.tap("合成博士")


def miyoushe(device):
    open_account(device)
    device.tap("米游社")
    device.see("打开米游社 App 扫码")
    device.gone("绑定米游社")
    device.bound("米游社")
    device.tap("使用游戏角色名")
    device.see("原神 · cn_gf01 · 611000002")
    device.tap("合成旅行者")
    device.tap("保存")
    device.restart()
    device.see("今日签到", 60)
    device.tap("账号管理")
    device.tap("合成旅行者")
    device.bound("米游社")
    device.tap("使用游戏角色名")
    device.see("原神 · cn_gf01 · 611000002")
    device.tap("合成博士")
    device.tap("保存")
    device.see("合成博士")


def sms(device, provider):
    open_account(device)
    device.tap(provider)
    device.fill("手机号", "19900000000")
    device.tap("获取验证码")
    device.see("完成安全验证")
    device.tap("完成测试验证", 28)
    device.see("验证码已发送")
    device.fill("短信验证码", "123456")
    device.tap("保存")
    device.gone(f"绑定{provider}")
    device.bound(provider)


def password_and_manual(device):
    open_account(device)
    device.tap("塔吉多")
    device.fill("手机号", "19900000000")
    device.fill("密码", "synthetic-password")
    device.tap("保存")
    device.gone("绑定塔吉多")
    device.bound("塔吉多")
    device.scroll()
    device.tap("云·原神")
    device.fill("手动凭据", "synthetic-combo-token")
    device.tap("保存")
    device.gone("绑定云·原神")
    device.bound("云·原神")


def gacha(device):
    device.restart()
    device.see("今日签到", 60)
    device.tap("抽卡")
    device.tap("获取记录")
    device.tap("森空岛账号")
    device.tap("合成博士")
    device.tap("明日方舟 · 100001")
    device.tap("确认读取")
    device.tap("确认")
    device.see("合成寻访记录")
    device.tap("导入 JSON")
    fixture = {"records": [{
        "game": "arknights", "playerUid": "100002", "id": "synthetic-import", "poolType": "limited",
        "name": "合成导入记录", "rarity": 6, "time": "2026-11-27 12:00:00",
    }]}
    with tempfile.TemporaryDirectory() as folder:
        source = Path(folder) / "record.json"
        source.write_text(json.dumps(fixture, ensure_ascii=False), encoding="utf-8")
        device.run("push", str(source), IMPORT_PATH)
    device.tap("选择 JSON 文件")
    tree = device.wait("打开系统文件选择器", lambda tree: any(
        "documentsui" in node.get("package", "") for node in tree.iter("node")
    ))
    if not nodes(tree, "bmt-e2e-record.json"):
        for label in ("Show roots", "显示根目录", "打开导航抽屉"):
            if nodes(tree, label):
                device.tap(label)
                break
        device.wait("打开下载目录", lambda tree: any(nodes(tree, label) for label in ("Downloads", "下载内容", "下载")))
        tree = device.tree()
        device.tap(next(label for label in ("Downloads", "下载内容", "下载") if nodes(tree, label)))
    device.tap("bmt-e2e-record.json")
    device.tap("确认导入")
    device.tap("确认")
    device.scroll()
    device.see("合成导入记录")


def calendar(device):
    device.restart()
    device.see("今日签到", 60)
    device.tap("日历")
    device.see("活动日历")
    device.scroll()
    device.tap("合成活动条目")
    device.see("关闭")
    device.back()
    device.gone("关闭")


def more(device):
    device.restart()
    device.see("今日签到", 60)
    device.tap("更多")
    for label in ("MAS 管理", "远端控制", "服务已连接"):
        device.gone(label)
    device.tap("外观与偏好")
    device.tap("深色")
    device.see("卡片色调")
    device.see("验证码处理方式")
    device.back()
    device.tap("终末地资料库")
    device.fill("搜索资料", "fixture")
    device.tap("搜索")
    device.see("暂无资料")
    device.tap("返回")
    device.tap("软件更新")
    device.tap("检查更新")
    device.see("当前已是最新版本")
    device.back()
    device.tap("运行日志")
    device.see("日志级别")
    device.tap("暂停自动刷新")
    device.see("继续自动刷新")
    device.fill("搜索日志", "does-not-match-e2e")
    device.see("暂无日志")


CASES = (
    ("首次启动与引导持久化", startup),
    ("新建及编辑账号", account),
    ("森空岛二维码取消、过期、刷新及保存", skland),
    ("发现角色并使用角色名", role_name),
    ("重启后查看便笺并执行签到", notes_and_sign),
    ("米游社扫码、发现角色、采用昵称并重启复核", miyoushe),
    ("库街区短信与极验回传", lambda device: sms(device, "库街区")),
    ("皎皎角短信与阿里云验证回传", lambda device: sms(device, "皎皎角")),
    ("塔吉多密码与云原神手动凭据", password_and_manual),
    ("明日方舟已绑定账号读取及系统文件导入", gacha),
    ("活动日历与详情返回", calendar),
    ("更多、外观、资料库、更新与日志", more),
)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True, help="独立测试模拟器的 adb 序列号")
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--adb-port", type=int, default=5037)
    parser.add_argument("--aapt", default="aapt")
    parser.add_argument("--apk", type=Path, default=ROOT / "android/app/build/outputs/apk/e2e/app-e2e.apk")
    parser.add_argument("--report", type=Path, default=ROOT / "local/android-e2e/results.json")
    args = parser.parse_args()
    badging = command([args.aapt, "dump", "badging", str(args.apk)])
    if f"package: name='{PACKAGE}'" not in badging or "android.permission.INTERNET" in badging:
        parser.error("请提供独立包名且无 INTERNET 权限的 E2E APK")
    device = Device(args.adb, args.serial, args.adb_port)
    results = []
    try:
        assert "Success" in device.run("install", "-r", str(args.apk), timeout=75)
        assert device.shell("pm", "clear", PACKAGE) == "Success"
        for name, test in CASES:
            started = time.monotonic()
            print(f"运行 {name}", flush=True)
            try:
                test(device)
            except Exception as error:
                results.append({"case": name, "passed": False, "error": str(error)})
                raise
            results.append({"case": name, "passed": True, "seconds": round(time.monotonic() - started, 1)})
            print(f"通过 {name}", flush=True)
    finally:
        args.report.parent.mkdir(parents=True, exist_ok=True)
        args.report.write_text(json.dumps(results, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        for cleanup in (("am", "force-stop", PACKAGE), ("rm", "-f", VIEW_PATH, IMPORT_PATH)):
            try:
                device.shell(*cleanup, timeout=10, check=False)
            except (OSError, subprocess.TimeoutExpired):
                pass


if __name__ == "__main__":
    main()
