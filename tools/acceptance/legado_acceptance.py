#!/usr/bin/env python3
"""AI-friendly UI driver for the Legado acceptance setup.

Uses only `adb` + `uiautomator dump` so it works on any Windows machine with the
Android SDK platform-tools installed. Every command prints JSON (or writes the
requested file) and exits non-zero on failure, which makes it safe to call from
an AI agent or from another script.

Examples:
  python tools/acceptance/legado_acceptance.py doctor
  python tools/acceptance/legado_acceptance.py dump --out artifacts/ui.json
  python tools/acceptance/legado_acceptance.py find --text "搜索" --contains
  python tools/acceptance/legado_acceptance.py tap --text "搜索" --contains
  python tools/acceptance/legado_acceptance.py wait-text --text "星海归途" --timeout 30
  python tools/acceptance/legado_acceptance.py type --text star
  python tools/acceptance/legado_acceptance.py screenshot --out artifacts/home.png
  python tools/acceptance/legado_acceptance.py launch
  python tools/acceptance/legado_acceptance.py logcat --out artifacts/logcat.txt
"""
from __future__ import annotations

import argparse
import json
import os
import re
import shutil
import subprocess
import sys
import time
import urllib.request
import xml.etree.ElementTree as ET
from dataclasses import dataclass, field
from pathlib import Path
from typing import Iterable, Optional

REPO_ROOT = Path(__file__).resolve().parents[2]
DEFAULT_SDK = Path(
    os.environ.get("ANDROID_HOME")
    or os.environ.get("ANDROID_SDK_ROOT")
    or (Path.home() / "AppData" / "Local" / "Android" / "Sdk")
)
DEFAULT_PACKAGE = "io.legato.kazusa"  # main applicationId (debug suffix .debug added by AGP)
DEFAULT_ACTIVITY = "io.legado.app.ui.main.MainActivity"
MOCK_URL = "http://127.0.0.1:8765"

BOUNDS_RE = re.compile(r"\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]")


def find_adb() -> Path:
    env_home = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    candidates = []
    if env_home:
        candidates.append(Path(env_home) / "platform-tools" / "adb.exe")
    candidates.append(DEFAULT_SDK / "platform-tools" / "adb.exe")
    which = shutil.which("adb")
    if which:
        candidates.append(Path(which))
    for c in candidates:
        if c.exists():
            return c
    raise FileNotFoundError("adb not found; set ANDROID_HOME or install platform-tools")


@dataclass
class UiNode:
    text: str
    desc: str
    resource_id: str
    cls: str
    clickable: bool
    enabled: bool
    bounds: tuple[int, int, int, int]

    @property
    def center(self) -> tuple[int, int]:
        x1, y1, x2, y2 = self.bounds
        return (x1 + x2) // 2, (y1 + y2) // 2

    @property
    def label(self) -> str:
        return self.text or self.desc

    def as_dict(self) -> dict:
        d = {
            "text": self.text,
            "desc": self.desc,
            "resource_id": self.resource_id,
            "class": self.cls,
            "clickable": self.clickable,
            "enabled": self.enabled,
            "bounds": list(self.bounds),
            "center": list(self.center),
        }
        return d


@dataclass
class Adb:
    serial: Optional[str] = None
    adb_path: Path = field(default_factory=find_adb)

    def run(self, args: Iterable[str], timeout: int = 30, binary: bool = False):
        cmd = [str(self.adb_path)]
        if self.serial:
            cmd += ["-s", self.serial]
        cmd += list(args)
        proc = subprocess.run(cmd, capture_output=True, timeout=timeout)
        if binary:
            return proc.returncode, proc.stdout, proc.stderr
        return (
            proc.returncode,
            proc.stdout.decode("utf-8", errors="replace"),
            proc.stderr.decode("utf-8", errors="replace"),
        )

    # ---------- discovery ----------
    def online_devices(self) -> list[str]:
        code, out, _ = self.run(["devices"])
        if code != 0:
            return []
        devices = []
        for line in out.splitlines()[1:]:
            parts = line.split()
            if len(parts) >= 2 and parts[1] == "device":
                devices.append(parts[0])
        return devices

    def ensure_device(self) -> str:
        if not self.serial:
            devices = self.online_devices()
            if not devices:
                raise RuntimeError("no online adb device; start the emulator first")
            self.serial = devices[0]
        return self.serial

    def shell(self, cmd: str, timeout: int = 30) -> tuple[int, str, str]:
        return self.run(["shell", cmd], timeout=timeout)

    # ---------- basic actions ----------
    def screenshot(self, out: Path) -> Path:
        out.parent.mkdir(parents=True, exist_ok=True)
        code, data, err = self.run(["exec-out", "screencap", "-p"], timeout=30, binary=True)
        if code != 0 or not data:
            raise RuntimeError(f"screencap failed: {err.decode(errors='replace')}")
        out.write_bytes(data)
        return out

    def dump_xml(self, retries: int = 3, timeout: int = 20) -> str:
        last_err = ""
        for _ in range(retries):
            code, out, err = self.shell("uiautomator dump /sdcard/legado_ui.xml", timeout=timeout)
            if code == 0 and "dumped" in out.lower():
                c2, xml, e2 = self.run(["exec-out", "cat", "/sdcard/legado_ui.xml"], timeout=15)
                if c2 == 0 and xml.strip().startswith("<?xml"):
                    return xml
                last_err = e2 or "empty ui dump"
            else:
                last_err = out + err
            time.sleep(0.6)
        raise RuntimeError(f"uiautomator dump failed: {last_err.strip()}")

    def tap_xy(self, x: int, y: int) -> None:
        code, out, err = self.shell(f"input tap {int(x)} {int(y)}")
        if code != 0:
            raise RuntimeError(f"tap failed: {err or out}")

    def swipe(self, x1: int, y1: int, x2: int, y2: int, duration: int = 300) -> None:
        self.shell(f"input swipe {int(x1)} {int(y1)} {int(x2)} {int(y2)} {int(duration)}")

    def key(self, key: str) -> None:
        self.shell(f"input keyevent {key}")

    def input_text(self, text: str) -> None:
        # `input text` treats space specially; percent-encode spaces and shell-quote.
        escaped = text.replace(" ", "%s")
        self.shell(f"input text {json.dumps(escaped)}")

    def current_focus(self) -> str:
        _, out, _ = self.shell("dumpsys window | grep -E 'mCurrentFocus|mFocusedApp'")
        return out.strip()

    def logcat(self, out: Path, lines: int = 2000, clear: bool = False) -> Path:
        if clear:
            self.run(["logcat", "-c"])
        code, data, _ = self.run(["logcat", "-d", "-v", "time", "-t", str(lines)], timeout=30, binary=True)
        out.parent.mkdir(parents=True, exist_ok=True)
        out.write_bytes(data)
        return out


class UI:
    def __init__(self, adb: Adb):
        self.adb = adb
        self.adb.ensure_device()

    def nodes(self) -> list[UiNode]:
        xml = self.adb.dump_xml()
        root = ET.fromstring(re.sub(r'\sxmlns="[^"]+"', "", xml, count=1))
        result = []
        for el in root.iter("node"):
            bounds = el.attrib.get("bounds", "[0,0][0,0]")
            m = BOUNDS_RE.match(bounds)
            if not m:
                continue
            b = tuple(int(v) for v in m.groups())
            result.append(UiNode(
                text=el.attrib.get("text", ""),
                desc=el.attrib.get("content-desc", ""),
                resource_id=el.attrib.get("resource-id", ""),
                cls=el.attrib.get("class", ""),
                clickable=el.attrib.get("clickable") == "true",
                enabled=el.attrib.get("enabled") == "true",
                bounds=b,  # type: ignore[arg-type]
            ))
        return result

    def labels(self) -> list[str]:
        return [n.label for n in self.nodes() if n.label]

    def find(self, text: str, contains: bool = False, index: int = 0,
             clickable_only: bool = False) -> Optional[UiNode]:
        matches = self.find_all(text, contains=contains, clickable_only=clickable_only)
        if not matches:
            return None
        if index >= len(matches):
            return None
        return matches[index]

    def find_all(self, text: str, contains: bool = False,
                 clickable_only: bool = False) -> list[UiNode]:
        nodes = self.nodes()
        matches = []
        for n in nodes:
            label = n.label
            if not label:
                continue
            hit = text in label if contains else label == text
            if hit and (not clickable_only or n.clickable):
                matches.append(n)
        # Prefer clickable / smaller nodes first (Compose puts text inside clickable rows).
        matches.sort(key=lambda n: (not n.clickable, (n.bounds[2] - n.bounds[0]) * (n.bounds[3] - n.bounds[1])))
        return matches

    def wait_text(self, text: str, timeout: float = 30, contains: bool = False,
                  interval: float = 0.5) -> UiNode:
        deadline = time.time() + timeout
        while time.time() < deadline:
            node = self.find(text, contains=contains)
            if node:
                return node
            time.sleep(interval)
        visible = self.labels()
        raise TimeoutError(f"text not found within {timeout}s: {text!r}; visible={visible[:40]}")

    def tap(self, text: str, contains: bool = False, index: int = 0,
            wait_timeout: float = 0) -> UiNode:
        if wait_timeout > 0:
            node = self.wait_text(text, timeout=wait_timeout, contains=contains)
        else:
            node = self.find(text, contains=contains, index=index)
        if not node:
            raise TimeoutError(f"cannot tap, text not visible: {text!r}")
        x, y = node.center
        self.adb.tap_xy(x, y)
        return node


# ------------------------- high level commands -------------------------

APP_PACKAGE_CANDIDATES = ["io.legato.kazusa.debug", "io.legato.kazusa"]


def cmd_doctor(args: argparse.Namespace) -> int:
    adb = Adb()
    report: dict = {"adb": str(adb.adb_path)}
    try:
        devices = adb.online_devices()
        report["devices"] = devices
        if devices:
            adb.serial = devices[0]
            _, boot, _ = adb.shell("getprop sys.boot_completed")
            _, release, _ = adb.shell("getprop ro.build.version.release")
            _, sdk, _ = adb.shell("getprop ro.build.version.sdk")
            report["boot_completed"] = boot.strip() == "1"
            report["android_release"] = release.strip()
            report["android_sdk"] = sdk.strip()
            _, pkgs, _ = adb.shell("pm list packages | grep -E 'legato|legado'")
            report["legado_packages"] = pkgs.strip().splitlines()
            report["current_focus"] = adb.current_focus()
    except Exception as e:  # noqa: BLE001
        report["device_error"] = str(e)
    try:
        with urllib.request.urlopen(MOCK_URL + "/__health", timeout=3) as r:
            report["mock_server"] = "up" if r.status == 200 else f"status {r.status}"
    except Exception as e:  # noqa: BLE001
        report["mock_server"] = f"down ({e})"
    print(json.dumps(report, ensure_ascii=False, indent=2))
    return 0


def cmd_dump(args: argparse.Namespace) -> int:
    ui = UI(Adb())
    nodes = [n for n in ui.nodes() if n.label or n.clickable]
    payload = [n.as_dict() for n in nodes]
    if args.out:
        Path(args.out).write_text(json.dumps(payload, ensure_ascii=False, indent=2), encoding="utf-8")
    if args.labels_only:
        print(json.dumps([n["text"] or n["desc"] for n in payload], ensure_ascii=False, indent=2))
    else:
        print(json.dumps(payload, ensure_ascii=False, indent=2))
    return 0


def cmd_screenshot(args: argparse.Namespace) -> int:
    adb = Adb()
    adb.ensure_device()
    out = adb.screenshot(Path(args.out))
    print(json.dumps({"ok": True, "path": str(out.resolve())}, ensure_ascii=False))
    return 0


def cmd_find(args: argparse.Namespace) -> int:
    ui = UI(Adb())
    matches = ui.find_all(args.text, contains=args.contains)
    print(json.dumps([n.as_dict() for n in matches], ensure_ascii=False, indent=2))
    return 0 if matches else 2


def cmd_tap(args: argparse.Namespace) -> int:
    ui = UI(Adb())
    node = ui.tap(args.text, contains=args.contains, index=args.index, wait_timeout=args.wait)
    print(json.dumps({"ok": True, "tapped": node.as_dict()}, ensure_ascii=False))
    return 0


def cmd_tap_xy(args: argparse.Namespace) -> int:
    adb = Adb()
    adb.ensure_device()
    adb.tap_xy(args.x, args.y)
    print(json.dumps({"ok": True, "x": args.x, "y": args.y}))
    return 0


def cmd_wait_text(args: argparse.Namespace) -> int:
    ui = UI(Adb())
    try:
        node = ui.wait_text(args.text, timeout=args.timeout, contains=args.contains)
    except TimeoutError as e:
        print(json.dumps({"ok": False, "error": str(e)}, ensure_ascii=False))
        return 2
    print(json.dumps({"ok": True, "node": node.as_dict()}, ensure_ascii=False))
    return 0


def cmd_type(args: argparse.Namespace) -> int:
    adb = Adb()
    adb.ensure_device()
    adb.input_text(args.text)
    print(json.dumps({"ok": True, "typed": args.text}))
    return 0


def cmd_key(args: argparse.Namespace) -> int:
    adb = Adb()
    adb.ensure_device()
    adb.key(args.key)
    print(json.dumps({"ok": True, "key": args.key}))
    return 0


def cmd_swipe(args: argparse.Namespace) -> int:
    adb = Adb()
    adb.ensure_device()
    adb.swipe(args.x1, args.y1, args.x2, args.y2, args.duration)
    print(json.dumps({"ok": True}))
    return 0


def resolve_package(adb: Adb, explicit: Optional[str]) -> Optional[str]:
    _, pkgs, _ = adb.shell("pm list packages | grep -E 'legato|legado'")
    installed = [line.split(":", 1)[-1].strip() for line in pkgs.splitlines() if ":" in line]
    if explicit and explicit in installed:
        return explicit
    for p in APP_PACKAGE_CANDIDATES:
        if p in installed:
            return p
    return installed[0] if installed else None


def launch_app(adb: Adb, package: Optional[str] = None) -> dict:
    adb.ensure_device()
    pkg = resolve_package(adb, package)
    if not pkg:
        raise RuntimeError("Legado is not installed on the device")
    _, out, _ = adb.shell(f"monkey -p {pkg} -c android.intent.category.LAUNCHER 1")
    ok = "Events injected: 1" in out
    if not ok:
        # Fall back to explicit activity resolution.
        adb.shell(f"am start -n {pkg}/{DEFAULT_ACTIVITY}")
    return {"ok": True, "package": pkg, "monkey": out.strip()}


def cmd_launch(args: argparse.Namespace) -> int:
    adb = Adb()
    print(json.dumps(launch_app(adb, args.package), ensure_ascii=False))
    return 0


def cmd_stop(args: argparse.Namespace) -> int:
    adb = Adb()
    adb.ensure_device()
    pkg = resolve_package(adb, args.package)
    if pkg:
        adb.shell(f"am force-stop {pkg}")
    print(json.dumps({"ok": True, "package": pkg}))
    return 0


def cmd_logcat(args: argparse.Namespace) -> int:
    adb = Adb()
    adb.ensure_device()
    out = adb.logcat(Path(args.out), lines=args.lines, clear=args.clear)
    print(json.dumps({"ok": True, "path": str(out.resolve())}, ensure_ascii=False))
    return 0


def main(argv: Optional[list[str]] = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = parser.add_subparsers(dest="cmd", required=True)

    sub.add_parser("doctor").set_defaults(func=cmd_doctor)

    p = sub.add_parser("dump")
    p.add_argument("--out")
    p.add_argument("--labels-only", action="store_true")
    p.set_defaults(func=cmd_dump)

    p = sub.add_parser("screenshot")
    p.add_argument("--out", required=True)
    p.set_defaults(func=cmd_screenshot)

    p = sub.add_parser("find")
    p.add_argument("--text", required=True)
    p.add_argument("--contains", action="store_true")
    p.set_defaults(func=cmd_find)

    p = sub.add_parser("tap")
    p.add_argument("--text", required=True)
    p.add_argument("--contains", action="store_true")
    p.add_argument("--index", type=int, default=0)
    p.add_argument("--wait", type=float, default=0)
    p.set_defaults(func=cmd_tap)

    p = sub.add_parser("tap-xy")
    p.add_argument("x", type=int)
    p.add_argument("y", type=int)
    p.set_defaults(func=cmd_tap_xy)

    p = sub.add_parser("wait-text")
    p.add_argument("--text", required=True)
    p.add_argument("--contains", action="store_true")
    p.add_argument("--timeout", type=float, default=30)
    p.set_defaults(func=cmd_wait_text)

    p = sub.add_parser("type")
    p.add_argument("--text", required=True)
    p.set_defaults(func=cmd_type)

    p = sub.add_parser("key")
    p.add_argument("--key", required=True)
    p.set_defaults(func=cmd_key)

    p = sub.add_parser("swipe")
    p.add_argument("x1", type=int)
    p.add_argument("y1", type=int)
    p.add_argument("x2", type=int)
    p.add_argument("y2", type=int)
    p.add_argument("--duration", type=int, default=300)
    p.set_defaults(func=cmd_swipe)

    p = sub.add_parser("launch")
    p.add_argument("--package")
    p.set_defaults(func=cmd_launch)

    p = sub.add_parser("stop")
    p.add_argument("--package")
    p.set_defaults(func=cmd_stop)

    p = sub.add_parser("logcat")
    p.add_argument("--out", required=True)
    p.add_argument("--lines", type=int, default=2000)
    p.add_argument("--clear", action="store_true")
    p.set_defaults(func=cmd_logcat)

    args = parser.parse_args(argv)
    try:
        return args.func(args)
    except Exception as e:  # noqa: BLE001
        print(json.dumps({"ok": False, "error": f"{type(e).__name__}: {e}"}, ensure_ascii=False))
        return 1


if __name__ == "__main__":
    sys.exit(main())