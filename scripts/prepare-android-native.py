"""同步原生 APK 的插图、验证页、授权和 CPython 源码。"""

import argparse
import hashlib
import os
import shutil
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
OUTPUT = ROOT / "android/app/build/native-prepared"
ART = ROOT / "frontend/src/assets/community-notes"
WHEEL_INDEX = "https://strainhzj.github.io/android-wheels/simple/pydantic-core/"
WHEELS = {
    "arm64_v8a": "efd9c86a70eddd539afc38be40175165e3e6bf9af9153588ad41772d3a4fc2ee",
    "x86_64": "379d6d16ffe9a3887147410f005956fbbe892468cc20323f8272dcbb9db13681",
}
EXCLUDED = {
    "api/mas.py",
    "api/relay.py",
    "core/relay.py",
    "services/mas.py",
    "services/relay.py",
    "services/cloudflare.py",
}


def ensure_wheels(offline: bool, proxy: str | None) -> None:
    directory = OUTPUT / "wheels"
    directory.mkdir(parents=True, exist_ok=True)
    opener = urllib.request.build_opener(
        urllib.request.ProxyHandler({"https": proxy}) if proxy else urllib.request.ProxyHandler()
    )
    for abi, digest in WHEELS.items():
        name = f"pydantic_core-2.41.5-cp312-cp312-android_24_{abi}.whl"
        path = directory / name
        if path.is_file() and hashlib.sha256(path.read_bytes()).hexdigest() == digest:
            continue
        if offline:
            raise SystemExit(f"离线构建缺少已验证的 {name}")
        request = urllib.request.Request(WHEEL_INDEX + name, headers={
            "Accept-Encoding": "identity",
            "Cache-Control": "no-cache",
        })
        with opener.open(request, timeout=50) as response:
            payload = response.read(8_000_001)
        if hashlib.sha256(payload).hexdigest() != digest:
            raise RuntimeError(f"Android wheel 校验失败：{name}")
        temporary = path.with_suffix(".pending")
        temporary.write_bytes(payload)
        temporary.replace(path)


def sync() -> None:
    assets = OUTPUT / "assets"
    art = assets / "artwork"
    art.mkdir(parents=True, exist_ok=True)
    for path in sorted(ART.glob("*-background.webp")):
        shutil.copy2(path, art / path.name)
    for name in ("ATTRIBUTION.md", "background-manifest.json"):
        shutil.copy2(ART / name, art / name)
    for path in (ROOT / "android/captcha").glob("*"):
        if path.is_file():
            shutil.copy2(path, assets / path.name)
    for name in ("captcha.html", "captcha.js", "captcha.css"):
        shutil.copy2(ROOT / "frontend/public" / name, assets / name)
    captcha = assets / "assets"
    captcha.mkdir(exist_ok=True)
    for name in ("jiaojiaojiao-captcha.html", "jiaojiaojiao-captcha.js"):
        shutil.copy2(ROOT / "frontend/public/assets" / name, captcha / name)
    licenses = assets / "licenses"
    licenses.mkdir(exist_ok=True)
    for name in ("LICENSE", "NOTICE.md"):
        shutil.copy2(ROOT / name, licenses / name)
    shutil.copytree(ROOT / "docs/licenses", licenses, dirs_exist_ok=True)

    source = ROOT / "app"
    for path in source.rglob("*"):
        relative = path.relative_to(source)
        if path.suffix not in {".py", ".json"} or relative.as_posix() in EXCLUDED:
            continue
        target = OUTPUT / "python/app" / relative
        target.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(path, target)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--offline", action="store_true")
    args = parser.parse_args()
    ensure_wheels(args.offline, os.getenv("BMT_WHEEL_PROXY"))
    sync()
    print("Android 原生构建资源已校验并同步")


if __name__ == "__main__":
    main()
