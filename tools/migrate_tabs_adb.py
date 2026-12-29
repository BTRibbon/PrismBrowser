#!/usr/bin/env python3
"""
PrismBrowser Migration Companion Script
Export open tabs from Chrome/Edge Android (zero-root via ADB DevTools socket)
or synced Tab Groups / Bookmark folders from Windows desktop Chrome & Edge
into a clean `prism_import.json` file for PrismBrowser.

Usage:
  python migrate_tabs_adb.py --adb [--serial SERIAL] [--push] [--out prism_import.json]
  python migrate_tabs_adb.py --desktop [--out prism_import.json]
  python migrate_tabs_adb.py --both [--serial SERIAL] [--push] [--out prism_import.json]
"""

import argparse
import json
import os
import re
import subprocess
import sys
import urllib.request
from pathlib import Path
from typing import Any, Dict, List, Optional

ADB_DEFAULT = r"C:\Android\Sdk\platform-tools\adb.exe"


def run_adb(adb: str, serial: Optional[str], *args: str) -> str:
    cmd = [adb]
    if serial:
        cmd += ["-s", serial]
    cmd += list(args)
    res = subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8", errors="replace")
    if res.returncode != 0:
        raise RuntimeError(f"ADB failed ({' '.join(cmd)}): {res.stderr.strip() or res.stdout.strip()}")
    return res.stdout


def discover_devtools_sockets(adb: str, serial: Optional[str]) -> List[str]:
    sockets: List[str] = []
    try:
        out = run_adb(adb, serial, "shell", "cat", "/proc/net/unix")
        for line in out.splitlines():
            m = re.search(r"@([^\s]*devtools_remote[^\s]*)", line)
            if m:
                sock = m.group(1).strip()
                if sock not in sockets:
                    sockets.append(sock)
    except Exception as e:
        print(f"[warn] Could not scan /proc/net/unix: {e}", file=sys.stderr)
    if not sockets:
        sockets.append("chrome_devtools_remote")
    return sockets


def fetch_tabs_from_socket(adb: str, serial: Optional[str], sock: str, port: int = 9222) -> List[Dict[str, str]]:
    run_adb(adb, serial, "forward", f"tcp:{port}", f"localabstract:{sock}")
    try:
        with urllib.request.urlopen(f"http://127.0.0.1:{port}/json", timeout=5) as resp:
            data = json.loads(resp.read().decode("utf-8", errors="replace"))
        tabs: List[Dict[str, str]] = []
        seen = set()
        for entry in data:
            url = (entry.get("url") or "").strip()
            if not url.startswith(("http://", "https://")) or url in seen:
                continue
            seen.add(url)
            tabs.append({
                "title": (entry.get("title") or "").strip(),
                "url": url,
            })
        return tabs
    finally:
        try:
            run_adb(adb, serial, "forward", "--remove", f"tcp:{port}")
        except Exception:
            pass


def collect_adb_groups(adb: str, serial: Optional[str]) -> List[Dict[str, Any]]:
    groups: List[Dict[str, Any]] = []
    sockets = discover_devtools_sockets(adb, serial)
    for idx, sock in enumerate(sockets):
        try:
            tabs = fetch_tabs_from_socket(adb, serial, sock, port=9222 + idx)
            if tabs:
                label = "Edge Android Tabs" if "edge" in sock.lower() or "emmx" in sock.lower() else "Chrome Android Tabs"
                if idx > 0:
                    label = f"{label} ({sock})"
                groups.append({"name": label, "tabs": tabs})
                print(f"[ok] {label}: {len(tabs)} tabs from @{sock}")
        except Exception as e:
            print(f"[skip] @{sock}: {e}", file=sys.stderr)
    return groups


def walk_bookmark_node(node: Dict[str, Any], prefix: str, out_groups: List[Dict[str, Any]]) -> None:
    if node.get("type") != "folder":
        return
    name = (node.get("name") or "").strip()
    full_name = f"{prefix} / {name}" if prefix and name else (name or prefix)
    direct_tabs: List[Dict[str, str]] = []
    subfolders: List[Dict[str, Any]] = []
    for child in node.get("children") or []:
        if child.get("type") == "url":
            url = (child.get("url") or "").strip()
            if url.startswith(("http://", "https://")):
                direct_tabs.append({"title": (child.get("name") or "").strip(), "url": url})
        elif child.get("type") == "folder":
            subfolders.append(child)
    if direct_tabs:
        out_groups.append({"name": full_name or "Imported", "tabs": direct_tabs})
    for sf in subfolders:
        walk_bookmark_node(sf, full_name, out_groups)


def collect_desktop_groups() -> List[Dict[str, Any]]:
    local_app = os.environ.get("LOCALAPPDATA", "")
    if not local_app:
        return []
    candidates = [
        ("Chrome", Path(local_app) / "Google" / "Chrome" / "User Data" / "Default" / "Bookmarks"),
        ("Edge", Path(local_app) / "Microsoft" / "Edge" / "User Data" / "Default" / "Bookmarks"),
    ]
    groups: List[Dict[str, Any]] = []
    for browser_name, path in candidates:
        if not path.exists():
            continue
        try:
            data = json.loads(path.read_text(encoding="utf-8", errors="replace"))
            roots = data.get("roots") or {}
            before = len(groups)
            for root_node in roots.values():
                if isinstance(root_node, dict):
                    walk_bookmark_node(root_node, browser_name, groups)
            print(f"[ok] {browser_name} Desktop Bookmarks: {len(groups) - before} folders")
        except Exception as e:
            print(f"[warn] Failed reading {path}: {e}", file=sys.stderr)
    return groups


def main() -> int:
    parser = argparse.ArgumentParser(description="Export Chrome/Edge tabs & folders to PrismBrowser JSON")
    parser.add_argument("--adb", action="store_true", help="Pull open tabs from Chrome/Edge Android via ADB DevTools socket (no root)")
    parser.add_argument("--desktop", action="store_true", help="Export Windows Chrome & Edge Bookmarks / synced Tab Group folders")
    parser.add_argument("--both", action="store_true", help="Run both --adb and --desktop")
    parser.add_argument("--serial", help="Specific ADB device serial (recommended when multiple devices/emulators are attached)")
    parser.add_argument("--adb-path", default=ADB_DEFAULT if os.path.exists(ADB_DEFAULT) else "adb", help="Path to adb executable")
    parser.add_argument("--out", default="prism_import.json", help="Output JSON file path")
    parser.add_argument("--push", action="store_true", help="Push output JSON to /sdcard/Download/ on the Android device")
    args = parser.parse_args()

    if not (args.adb or args.desktop or args.both):
        parser.print_help()
        return 1

    groups: List[Dict[str, Any]] = []
    if args.adb or args.both:
        groups.extend(collect_adb_groups(args.adb_path, args.serial))
    if args.desktop or args.both:
        groups.extend(collect_desktop_groups())

    payload = {
        "format": "prismbrowser-tab-groups",
        "version": 1,
        "groups": groups,
    }
    out_path = Path(args.out).resolve()
    out_path.write_text(json.dumps(payload, indent=2, ensure_ascii=False), encoding="utf-8")
    total_tabs = sum(len(g["tabs"]) for g in groups)
    print(f"[done] Wrote {len(groups)} groups ({total_tabs} tabs) to {out_path}")

    if args.push:
        remote = "/sdcard/Download/prism_import.json"
        run_adb(args.adb_path, args.serial, "push", str(out_path), remote)
        print(f"[ok] Pushed to device: {remote}")
        print("Open PrismBrowser -> Tab Groups -> Import -> Select File -> Download/prism_import.json")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
