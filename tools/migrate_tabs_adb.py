#!/usr/bin/env python3
"""
PrismBrowser Full Migration Companion Script
Zero-root read-only extractor for Chrome & Edge:
  - Saved Tab Groups (pure-Python LevelDB Snappy + WAL + Protobuf decoder!)
  - Bookmarks (Chrome & Edge)
  - Top Sites -> Speed Dial
  - History (top recent/frequent URLs for autocomplete)
  - Live Android open tabs via ADB DevTools socket (optional --adb)

Usage:
  python migrate_tabs_adb.py --full-migration --serial R5CY135W65K --push
  python migrate_tabs_adb.py --desktop --out prism_import.json
  python migrate_tabs_adb.py --adb --serial R5CY135W65K --push
"""

import argparse
import json
import os
import re
import shutil
import sqlite3
import struct
import subprocess
import sys
import tempfile
import urllib.request
from pathlib import Path
from typing import Any, Dict, Generator, List, Optional, Tuple

ADB_DEFAULT = r"C:\Android\Sdk\platform-tools\adb.exe"

# Chrome TabGroupColorId -> ARGB hex (long)
CHROME_COLOR_MAP = {
    0: 0xFF9AA0A6,  # grey
    1: 0xFF6E8BFF,  # blue
    2: 0xFFFF6B6B,  # red
    3: 0xFFF4C542,  # yellow
    4: 0xFF5FBF8F,  # green
    5: 0xFFD96A8B,  # pink
    6: 0xFFA98BFF,  # purple
    7: 0xFF4ECDC4,  # cyan
    8: 0xFFFF8C42,  # orange
    9: 0xFF64B5F6,  # sky/light
}


def run_adb(adb: str, serial: Optional[str], *args: str) -> str:
    cmd = [adb]
    if serial:
        cmd += ["-s", serial]
    cmd += list(args)
    res = subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8", errors="replace")
    if res.returncode != 0:
        raise RuntimeError(f"ADB failed ({' '.join(cmd)}): {res.stderr.strip() or res.stdout.strip()}")
    return res.stdout


# ── Pure-Python LevelDB + Snappy + Protobuf Decoder for Saved Tab Groups ──

def _read_varint(buf: bytes, i: int) -> Tuple[int, int]:
    val, shift = 0, 0
    while i < len(buf):
        b = buf[i]
        i += 1
        val |= (b & 0x7F) << shift
        if not (b & 0x80):
            return val, i
        shift += 7
    raise ValueError("EOF reading varint")


def _parse_pb(buf: bytes) -> Dict[int, List[Any]]:
    i, out = 0, {}
    while i < len(buf):
        tag, i = _read_varint(buf, i)
        fn, wt = tag >> 3, tag & 7
        if wt == 0:
            v, i = _read_varint(buf, i)
        elif wt == 2:
            ln, i = _read_varint(buf, i)
            v = buf[i:i + ln]
            i += ln
        elif wt == 1:
            v = buf[i:i + 8]
            i += 8
        elif wt == 5:
            v = buf[i:i + 4]
            i += 4
        else:
            break
        out.setdefault(fn, []).append(v)
    return out


def _snappy_decompress(src: bytes) -> bytes:
    i = 0
    _, i = _read_varint(src, i)
    out = bytearray()
    while i < len(src):
        tag = src[i]
        i += 1
        tt = tag & 3
        if tt == 0:
            ln = tag >> 2
            if ln < 60:
                ln += 1
            else:
                nb = ln - 59
                ln = int.from_bytes(src[i:i + nb], "little") + 1
                i += nb
            out.extend(src[i:i + ln])
            i += ln
        else:
            if tt == 1:
                ln = ((tag >> 2) & 7) + 4
                off = ((tag & 0xE0) << 3) | src[i]
                i += 1
            elif tt == 2:
                ln = (tag >> 2) + 1
                off = int.from_bytes(src[i:i + 2], "little")
                i += 2
            else:
                ln = (tag >> 2) + 1
                off = int.from_bytes(src[i:i + 4], "little")
                i += 4
            for _ in range(ln):
                out.append(out[-off])
    return bytes(out)


def _iter_ldb(raw: bytes) -> Generator[Tuple[bytes, int, int, bytes], None, None]:
    if len(raw) < 48 or raw[-8:] != b"\x57\xfb\x80\x8b\x24\x75\x47\xdb":
        return
    p = len(raw) - 48
    _, p = _read_varint(raw, p)
    _, p = _read_varint(raw, p)
    io, p = _read_varint(raw, p)
    isz, p = _read_varint(raw, p)

    def rblk(o: int, s: int) -> bytes:
        b = raw[o:o + s]
        return _snappy_decompress(b) if raw[o + s] == 1 else b

    def iblk(blk: bytes):
        nr = struct.unpack("<I", blk[-4:])[0]
        lim = len(blk) - 4 - nr * 4
        q = 0
        prev = b""
        while q < lim:
            sh, q = _read_varint(blk, q)
            nsh, q = _read_varint(blk, q)
            vl, q = _read_varint(blk, q)
            k = prev[:sh] + blk[q:q + nsh]
            q += nsh
            v = blk[q:q + vl]
            q += vl
            prev = k
            yield k, v

    for _, hv in iblk(rblk(io, isz)):
        bo, vp = _read_varint(hv, 0)
        bs, _ = _read_varint(hv, vp)
        for k, v in iblk(rblk(bo, bs)):
            if len(k) < 8:
                continue
            st = struct.unpack("<Q", k[-8:])[0]
            yield k[:-8], st >> 8, st & 0xFF, v


def _iter_log(raw: bytes) -> Generator[Tuple[bytes, int, int, bytes], None, None]:
    i = 0
    buf = bytearray()
    while i + 7 <= len(raw):
        br = 32768 - (i % 32768)
        if br < 7:
            i += br
            continue
        _, ln, rt = struct.unpack("<IHB", raw[i:i + 7])
        i += 7
        if rt == 0:
            i += br - 7
            continue
        ch = raw[i:i + ln]
        i += ln
        if rt in (1, 2):
            buf = bytearray(ch)
        else:
            buf.extend(ch)
        if rt in (1, 4) and len(buf) >= 12:
            seq = struct.unpack("<Q", buf[0:8])[0]
            cnt = struct.unpack("<I", buf[8:12])[0]
            p = 12
            for idx in range(cnt):
                if p >= len(buf):
                    break
                kt = buf[p]
                p += 1
                kl, p = _read_varint(buf, p)
                k = bytes(buf[p:p + kl])
                p += kl
                if kt == 1:
                    vl, p = _read_varint(buf, p)
                    v = bytes(buf[p:p + vl])
                    p += vl
                    yield k, seq + idx, 1, v
                elif kt == 0:
                    yield k, seq + idx, 0, b""


def extract_saved_tab_groups(profile_dir: Path, browser_label: str) -> List[Dict[str, Any]]:
    ldb_dir = profile_dir / "Sync Data" / "LevelDB"
    if not ldb_dir.exists():
        return []
    kv: Dict[bytes, Tuple[int, int, bytes]] = {}
    for f in sorted(os.listdir(ldb_dir)):
        if not f.endswith((".ldb", ".log")):
            continue
        tmp = tempfile.mktemp()
        try:
            shutil.copy2(ldb_dir / f, tmp)
            raw = Path(tmp).read_bytes()
            gen = _iter_ldb(raw) if f.endswith(".ldb") else _iter_log(raw)
            for k, seq, kt, v in gen:
                if k.startswith(b"saved_tab_group-dt-"):
                    prev = kv.get(k)
                    if prev is None or seq > prev[0]:
                        kv[k] = (seq, kt, v)
        except Exception as e:
            print(f"[warn] {browser_label} {f}: {e}", file=sys.stderr)
        finally:
            if os.path.exists(tmp):
                os.remove(tmp)

    groups_meta: Dict[str, Tuple[str, int]] = {}
    tabs_by_group: Dict[str, List[Tuple[int, str, str]]] = {}

    for _, (seq, kt, v) in kv.items():
        if kt != 1:
            continue
        try:
            outer = _parse_pb(v)
            if 2 not in outer or not isinstance(outer[2][0], bytes):
                continue
            spec = _parse_pb(outer[2][0])
            guid = spec.get(1, [b""])[0].decode("ascii", errors="ignore")
            if 4 in spec:
                gpb = _parse_pb(spec[4][0])
                title = gpb.get(2, [b""])[0].decode("utf-8", errors="replace").strip()
                color = int(gpb.get(3, [1])[0]) if 3 in gpb else 1
                groups_meta[guid] = (title, color)
            elif 5 in spec:
                tpb = _parse_pb(spec[5][0])
                pos = int(tpb.get(2, [0])[0]) if 2 in tpb else 999999
                gg = ""
                url = ""
                title = ""
                for fn, vals in tpb.items():
                    for x in vals:
                        if isinstance(x, bytes):
                            s = x.decode("utf-8", errors="ignore").strip()
                            if len(s) == 36 and s.count("-") == 4:
                                gg = s
                            elif s.startswith(("http://", "https://")):
                                url = s
                            elif s and fn == 4:
                                title = s
                if gg and url:
                    tabs_by_group.setdefault(gg, []).append((pos, title, url))
        except Exception:
            continue

    out_groups: List[Dict[str, Any]] = []
    for gid, (gtitle, gcolor) in groups_meta.items():
        raw_tabs = tabs_by_group.get(gid, [])
        if not gtitle and len(raw_tabs) <= 1:
            # Skip unnamed ghost entries
            continue
        raw_tabs.sort(key=lambda item: item[0])
        seen = set()
        clean_tabs = []
        for _, t, u in raw_tabs:
            if u in seen:
                continue
            seen.add(u)
            clean_tabs.append({"title": t or u, "url": u})
        label = gtitle or f"{browser_label} Group"
        out_groups.append({
            "name": f"[{browser_label}] {label}",
            "colorArgb": CHROME_COLOR_MAP.get(gcolor, 0xFF6E8BFF),
            "keepEmpty": len(clean_tabs) == 0,
            "tabs": clean_tabs,
        })
        print(f"[ok] {browser_label} Tab Group '{label}': {len(clean_tabs)} tabs")
    return out_groups


def extract_bookmarks_flat(profile_dir: Path) -> List[Dict[str, str]]:
    bm_path = profile_dir / "Bookmarks"
    if not bm_path.exists():
        return []
    seen = set()
    out: List[Dict[str, str]] = []

    def walk(node: Dict[str, Any]):
        if node.get("type") == "url":
            u = (node.get("url") or "").strip()
            if u.startswith(("http://", "https://")) and u not in seen:
                seen.add(u)
                out.append({"title": (node.get("name") or "").strip() or u, "url": u})
        elif node.get("type") == "folder":
            for ch in node.get("children") or []:
                walk(ch)

    try:
        data = json.loads(bm_path.read_text(encoding="utf-8", errors="replace"))
        for root in (data.get("roots") or {}).values():
            if isinstance(root, dict):
                walk(root)
    except Exception as e:
        print(f"[warn] Bookmarks read failed: {e}", file=sys.stderr)
    return out


def extract_edge_collections(profile_dir: Path) -> List[Dict[str, Any]]:
    col_path = profile_dir / "Collections" / "collectionsSQLite"
    if not col_path.exists():
        return []
    tmp = tempfile.mktemp(suffix=".db")
    out: List[Dict[str, Any]] = []
    try:
        shutil.copy2(col_path, tmp)
        con = sqlite3.connect(tmp)
        cols = con.execute(
            "SELECT id, title FROM collections WHERE COALESCE(is_marked_for_deletion, 0) = 0 ORDER BY position ASC"
        ).fetchall()
        for cid, ctitle in cols:
            rows = con.execute(
                """
                SELECT i.title, i.source
                FROM collections_items_relationship r
                INNER JOIN items i ON i.id = r.item_id
                WHERE r.parent_id = ? AND COALESCE(i.is_marked_for_deletion, 0) = 0
                ORDER BY r.position ASC
                """,
                (cid,),
            ).fetchall()
            tabs = []
            seen = set()
            for ititle, source in rows:
                url = ""
                if source:
                    try:
                        s_text = source.decode("utf-8", errors="ignore") if isinstance(source, bytes) else str(source)
                        src_obj = json.loads(s_text)
                        url = (src_obj.get("url") or "").strip()
                    except Exception:
                        pass
                if url.startswith(("http://", "https://")) and url not in seen:
                    seen.add(url)
                    tabs.append({"title": (ititle or "").strip() or url, "url": url})
            if tabs:
                label = (ctitle or "").strip() or "Collection"
                out.append({
                    "name": f"[Edge Collection] {label}",
                    "colorArgb": 0xFF4ECDC4,
                    "keepEmpty": False,
                    "tabs": tabs,
                })
                print(f"[ok] Edge Collection '{label}': {len(tabs)} items")
        con.close()
    except Exception as e:
        print(f"[warn] Edge Collections read failed: {e}", file=sys.stderr)
    finally:
        if os.path.exists(tmp):
            os.remove(tmp)
    return out


def extract_top_sites(profile_dir: Path, limit: int = 24) -> List[Dict[str, str]]:
    p = profile_dir / "Top Sites"
    if not p.exists():
        return []
    tmp = tempfile.mktemp(suffix=".db")
    out: List[Dict[str, str]] = []
    try:
        shutil.copy2(p, tmp)
        con = sqlite3.connect(tmp)
        for url, title in con.execute("SELECT url, title FROM top_sites ORDER BY url_rank ASC LIMIT ?", (limit,)):
            if url and url.startswith(("http://", "https://")):
                out.append({"title": (title or "").strip() or url, "url": url})
        con.close()
    except Exception as e:
        print(f"[warn] Top Sites read failed: {e}", file=sys.stderr)
    finally:
        if os.path.exists(tmp):
            os.remove(tmp)
    return out


def extract_history(profile_dir: Path, limit: int = 2000) -> List[Dict[str, Any]]:
    p = profile_dir / "History"
    if not p.exists():
        return []
    tmp = tempfile.mktemp(suffix=".db")
    out: List[Dict[str, Any]] = []
    try:
        shutil.copy2(p, tmp)
        con = sqlite3.connect(tmp)
        q = """
            SELECT url, title, last_visit_time, visit_count
            FROM urls
            WHERE url LIKE 'http%'
            ORDER BY last_visit_time DESC
            LIMIT ?
        """
        for url, title, lvt, vc in con.execute(q, (limit,)):
            # Convert WebKit microsecond epoch (1601) -> Unix ms
            ms = int((lvt / 1000.0) - 11644473600000.0) if lvt and lvt > 0 else 0
            out.append({
                "title": (title or "").strip() or url,
                "url": url,
                "visitTime": max(ms, 0),
                "_score": int(vc or 0),
            })
        con.close()
    except Exception as e:
        print(f"[warn] History read failed: {e}", file=sys.stderr)
    finally:
        if os.path.exists(tmp):
            os.remove(tmp)
    return out


def _norm_url(url: str) -> str:
    return url.strip().rstrip("/").lower()


def main() -> int:
    parser = argparse.ArgumentParser(description="Full read-only Chrome & Edge migrator for PrismBrowser")
    parser.add_argument("--full-migration", action="store_true", help="Export Chrome + Edge Saved Tab Groups, Edge Collections, Bookmarks, Top Sites & merged History")
    parser.add_argument("--desktop", action="store_true", help="Export Saved Tab Groups only")
    parser.add_argument("--serial", help="Specific ADB device serial (e.g. R5CY135W65K)")
    parser.add_argument("--adb-path", default=ADB_DEFAULT if os.path.exists(ADB_DEFAULT) else "adb")
    parser.add_argument("--out", default="prism_full_migration.json")
    parser.add_argument("--push", action="store_true", help="Push JSON to /sdcard/Download/ on the Android device")
    args = parser.parse_args()

    la = Path(os.environ.get("LOCALAPPDATA", ""))
    chrome_dir = la / "Google" / "Chrome" / "User Data" / "Default"
    edge_dir = la / "Microsoft" / "Edge" / "User Data" / "Default"

    tab_groups: List[Dict[str, Any]] = []
    if chrome_dir.exists():
        tab_groups.extend(extract_saved_tab_groups(chrome_dir, "Chrome"))
    if edge_dir.exists():
        tab_groups.extend(extract_saved_tab_groups(edge_dir, "Edge"))
        if args.full_migration:
            tab_groups.extend(extract_edge_collections(edge_dir))

    payload: Dict[str, Any] = {
        "format": "prismbrowser-full-migration",
        "version": 3,
        "tabGroups": tab_groups,
    }
    if args.full_migration:
        # Merge & deduplicate Bookmarks (Chrome + Edge, incl. Edge workspaces_v2)
        seen_bm = set()
        bookmarks: List[Dict[str, str]] = []
        for src_dir in (chrome_dir, edge_dir):
            if src_dir.exists():
                for bm in extract_bookmarks_flat(src_dir):
                    k = _norm_url(bm["url"])
                    if k not in seen_bm:
                        seen_bm.add(k)
                        bookmarks.append(bm)
        payload["bookmarks"] = bookmarks

        # Merge & deduplicate Top Sites (Chrome + Edge)
        seen_ts = set()
        top_sites: List[Dict[str, str]] = []
        for src_dir in (chrome_dir, edge_dir):
            if src_dir.exists():
                for site in extract_top_sites(src_dir, limit=24):
                    k = _norm_url(site["url"])
                    if k not in seen_ts:
                        seen_ts.add(k)
                        top_sites.append(site)
        payload["topSites"] = top_sites[:24]

        # Merge & deduplicate History (Chrome + Edge, prioritize frequent + recent, cap 3,000)
        hist_map: Dict[str, Dict[str, Any]] = {}
        for src_dir in (chrome_dir, edge_dir):
            if src_dir.exists():
                for h in extract_history(src_dir, limit=2500):
                    k = _norm_url(h["url"])
                    prev = hist_map.get(k)
                    if prev is None:
                        hist_map[k] = h
                    else:
                        prev["visitTime"] = max(prev["visitTime"], h["visitTime"])
                        prev["_score"] = prev.get("_score", 0) + h.get("_score", 0)
                        if len(h["title"]) > len(prev["title"]):
                            prev["title"] = h["title"]
        merged_hist = sorted(
            hist_map.values(),
            key=lambda x: (x.get("_score", 0) * 10_000_000 + x.get("visitTime", 0)),
            reverse=True,
        )[:3000]
        payload["history"] = [
            {"title": h["title"], "url": h["url"], "visitTime": h["visitTime"]}
            for h in merged_hist
        ]
        print(f"[ok] Merged Bookmarks: {len(payload['bookmarks'])} | Top Sites: {len(payload['topSites'])} | History: {len(payload['history'])}")

    out_path = Path(args.out).resolve()
    out_path.write_text(json.dumps(payload, ensure_ascii=False), encoding="utf-8")
    total_tabs = sum(len(g["tabs"]) for g in tab_groups)
    print(f"[done] Wrote {len(tab_groups)} groups ({total_tabs} tabs) to {out_path} ({out_path.stat().st_size / 1024:.1f} KB)")

    if args.push:
        remote = "/sdcard/Download/prism_full_migration.json"
        run_adb(args.adb_path, args.serial, "push", str(out_path), remote)
        print(f"[ok] Pushed to device: {remote}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
