"""Task 24 Criterion 2: cross-OS (Linux vs Windows) per-class SHA-256 parity check.

Exports a complete per-class SHA-256 snapshot from a Linux player-provisioned
.artynis-cache (covering downloads/, forge-client/, forge-server/, remapped/, and
data files) and compares every generated jar and .class entry against a Windows
player-provisioned .artynis-cache.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import re
import sys
import zipfile
from pathlib import Path

MANAGED_DIRS = ["downloads", "forge-client", "forge-server"]
DATA_FILES = [
    "forge-client/libraries/net/minecraft/client/1.20.1-20230612.114412/client-1.20.1-20230612.114412-mappings.txt",
    "downloads/mcp_config-1.20.1-20230612.114412.zip",
    "downloads/intermediary-1.20.1-v2.jar",
    "downloads/forge-1.20.1-47.4.32-universal.jar",
]
MOD_HASH_SUFFIX_RE = re.compile(r"^(remapped/mods/.+?)-[0-9a-f]{12,64}(\.jar)$")


def sha256_bytes(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1 << 16), b""):
            h.update(chunk)
    return h.hexdigest()


def jar_class_hashes(jar_path: Path) -> dict[str, str]:
    out: dict[str, str] = {}
    with zipfile.ZipFile(jar_path) as zf:
        for info in zf.infolist():
            if info.is_dir() or not info.filename.endswith(".class"):
                continue
            out[info.filename] = sha256_bytes(zf.read(info))
    return out


def normalize_remapped_key(rel_posix: str) -> str:
    m = MOD_HASH_SUFFIX_RE.match(rel_posix)
    if m:
        return f"{m.group(1)}{m.group(2)}"
    return rel_posix


def build_snapshot(cache_dir: Path) -> dict:
    if not cache_dir.is_dir():
        raise SystemExit(f"Player cache directory does not exist: {cache_dir}")

    managed_jars: dict[str, dict] = {}
    for sub in MANAGED_DIRS:
        root = cache_dir / sub
        if not root.is_dir():
            continue
        for p in sorted(root.rglob("*.jar")):
            if not p.is_file():
                continue
            rel = p.relative_to(cache_dir).as_posix()
            ch = jar_class_hashes(p)
            managed_jars[rel] = {
                "size": p.stat().st_size,
                "whole_sha256": sha256_file(p),
                "class_count": len(ch),
                "classes": ch,
            }

    remapped_jars: dict[str, dict] = {}
    remapped_root = cache_dir / "remapped"
    if remapped_root.is_dir():
        for p in sorted(remapped_root.rglob("*.jar")):
            if not p.is_file():
                continue
            rel = p.relative_to(cache_dir).as_posix()
            key = normalize_remapped_key(rel)
            ch = jar_class_hashes(p)
            remapped_jars[key] = {
                "raw_rel": rel,
                "size": p.stat().st_size,
                "whole_sha256": sha256_file(p),
                "class_count": len(ch),
                "classes": ch,
            }

    data_files: dict[str, dict] = {}
    for rel in DATA_FILES:
        p = cache_dir / rel
        if p.is_file():
            data_files[rel] = {
                "size": p.stat().st_size,
                "sha256": sha256_file(p),
            }

    manifest_path = cache_dir / ".artynis-cache-manifest.json"
    manifest_summary = None
    if manifest_path.is_file():
        mdata = json.loads(manifest_path.read_text(encoding="utf-8"))
        files = mdata.get("files", [])
        manifest_summary = {
            "file_count": len(files),
            "total_bytes": sum(int(e.get("size", 0)) for e in files),
        }

    return {
        "managed_jars": managed_jars,
        "remapped_jars": remapped_jars,
        "data_files": data_files,
        "manifest_summary": manifest_summary,
    }


def compare_jar_maps(linux_map: dict[str, dict], win_map: dict[str, dict]) -> dict:
    all_keys = sorted(set(linux_map) | set(win_map))
    jar_rows: list[dict] = []
    mismatches: list[dict] = []
    missing_on_win: list[dict] = []
    extra_on_win: list[dict] = []
    missing_jars: list[str] = []
    extra_jars: list[str] = []
    jars_compared = 0
    jars_whole_equal = 0
    total_linux_classes = 0
    equal_classes = 0

    for key in all_keys:
        lj = linux_map.get(key)
        wj = win_map.get(key)
        if lj is None:
            extra_jars.append(key)
            jar_rows.append({"jar": key, "present_linux": False, "present_windows": True})
            continue
        if wj is None:
            missing_jars.append(key)
            jar_rows.append({"jar": key, "present_linux": True, "present_windows": False})
            continue
        jars_compared += 1
        whole_eq = lj["whole_sha256"] == wj["whole_sha256"]
        if whole_eq:
            jars_whole_equal += 1
        lc: dict[str, str] = lj["classes"]
        wc: dict[str, str] = wj["classes"]
        total_linux_classes += len(lc)
        j_mis = 0
        j_miss = 0
        j_ext = 0
        j_eq = 0
        for cname in sorted(set(lc) | set(wc)):
            lh = lc.get(cname)
            wh = wc.get(cname)
            if lh is None:
                j_ext += 1
                extra_on_win.append({"jar": key, "class": cname, "windows_sha256": wh})
            elif wh is None:
                j_miss += 1
                missing_on_win.append({"jar": key, "class": cname, "linux_sha256": lh})
            elif lh != wh:
                j_mis += 1
                mismatches.append({"jar": key, "class": cname, "linux_sha256": lh, "windows_sha256": wh})
            else:
                j_eq += 1
                equal_classes += 1
        jar_rows.append({
            "jar": key,
            "linux_raw_rel": lj.get("raw_rel", key),
            "windows_raw_rel": wj.get("raw_rel", key),
            "present_linux": True,
            "present_windows": True,
            "linux_classes": len(lc),
            "windows_classes": len(wc),
            "equal": j_eq,
            "mismatched": j_mis,
            "missing_on_windows": j_miss,
            "extra_on_windows": j_ext,
            "whole_file_equal": whole_eq,
        })

    ok = (
        not missing_jars
        and not extra_jars
        and not mismatches
        and not missing_on_win
        and not extra_on_win
    )
    return {
        "passed": ok,
        "summary": {
            "jars_linux": len(linux_map),
            "jars_windows": len(win_map),
            "jars_compared": jars_compared,
            "jars_whole_file_equal": jars_whole_equal,
            "missing_jars_on_windows": missing_jars,
            "extra_jars_on_windows": extra_jars,
            "classes_total_linux": total_linux_classes,
            "classes_equal": equal_classes,
            "classes_mismatched": len(mismatches),
            "classes_missing_on_windows": len(missing_on_win),
            "classes_extra_on_windows": len(extra_on_win),
        },
        "jars": jar_rows,
        "class_mismatches": mismatches[:200],
        "missing_classes_on_windows": missing_on_win[:200],
        "extra_classes_on_windows": extra_on_win[:200],
    }


def main() -> None:
    parser = argparse.ArgumentParser()
    sub = parser.add_subparsers(dest="cmd", required=True)

    p_exp = sub.add_parser("export")
    p_exp.add_argument("--player-cache", required=True)
    p_exp.add_argument("--out", required=True)

    p_cmp = sub.add_parser("compare")
    p_cmp.add_argument("--linux-snapshot", required=True)
    p_cmp.add_argument("--windows-cache", required=True)
    p_cmp.add_argument("--out", required=True)

    args = parser.parse_args()
    if args.cmd == "export":
        snap = build_snapshot(Path(args.player_cache).resolve())
        out_p = Path(args.out).resolve()
        out_p.parent.mkdir(parents=True, exist_ok=True)
        out_p.write_text(json.dumps(snap, separators=(",", ":"), ensure_ascii=False), encoding="utf-8")
        m_cls = sum(v["class_count"] for v in snap["managed_jars"].values())
        r_cls = sum(v["class_count"] for v in snap["remapped_jars"].values())
        print(
            f"[win-parity-export] managed_jars={len(snap['managed_jars'])} managed_classes={m_cls} "
            f"remapped_jars={len(snap['remapped_jars'])} remapped_classes={r_cls} -> {out_p}",
            flush=True,
        )
        return

    linux_snap = json.loads(Path(args.linux_snapshot).resolve().read_text(encoding="utf-8"))
    win_snap = build_snapshot(Path(args.windows_cache).resolve())

    managed_cmp = compare_jar_maps(linux_snap["managed_jars"], win_snap["managed_jars"])
    remapped_cmp = compare_jar_maps(linux_snap["remapped_jars"], win_snap["remapped_jars"])

    data_rows: list[dict] = []
    data_ok = True
    for rel in DATA_FILES:
        ld = linux_snap.get("data_files", {}).get(rel)
        wd = win_snap.get("data_files", {}).get(rel)
        eq = bool(ld and wd and ld["sha256"] == wd["sha256"])
        if not eq:
            data_ok = False
        data_rows.append({
            "file": rel,
            "present_linux": ld is not None,
            "present_windows": wd is not None,
            "equal": eq,
            "linux_sha256": ld["sha256"] if ld else None,
            "windows_sha256": wd["sha256"] if wd else None,
        })

    passed = managed_cmp["passed"] and remapped_cmp["passed"] and data_ok
    report = {
        "passed": passed,
        "linux_manifest_summary": linux_snap.get("manifest_summary"),
        "windows_manifest_summary": win_snap.get("manifest_summary"),
        "managed": managed_cmp,
        "remapped": remapped_cmp,
        "data_files": data_rows,
    }
    out_p = Path(args.out).resolve()
    out_p.parent.mkdir(parents=True, exist_ok=True)
    out_p.write_text(json.dumps(report, indent=2, ensure_ascii=False), encoding="utf-8")
    print("[win-vs-linux-parity] managed:", json.dumps(managed_cmp["summary"], indent=2), flush=True)
    print("[win-vs-linux-parity] remapped:", json.dumps(remapped_cmp["summary"], indent=2), flush=True)
    print(f"[win-vs-linux-parity] data_files_ok={data_ok} overall_passed={passed}", flush=True)
    if not passed:
        sys.exit(1)


if __name__ == "__main__":
    main()
