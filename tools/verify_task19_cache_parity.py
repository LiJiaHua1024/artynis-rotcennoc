"""Task 19 Criterion 2: compare every generated class byte-hash between the dev cache
(tools/setup_cache.py / verifier) and the player-provisioned cache (.artynis-cache).

Compares all .class entries of every .jar under downloads/, forge-client/ and forge-server/.
Also records whole-file hashes and data file hashes (mappings.txt, mcp_config zip, etc.).
"""

from __future__ import annotations

import argparse
import hashlib
import json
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


def sha256_bytes(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1 << 16), b""):
            h.update(chunk)
    return h.hexdigest()


def collect_jars(cache_dir: Path) -> dict[str, Path]:
    out: dict[str, Path] = {}
    for sub in MANAGED_DIRS:
        root = cache_dir / sub
        if not root.is_dir():
            continue
        for p in root.rglob("*.jar"):
            if p.is_file():
                out[p.relative_to(cache_dir).as_posix()] = p
    return out


def class_hashes(jar_path: Path) -> dict[str, str]:
    result: dict[str, str] = {}
    with zipfile.ZipFile(jar_path) as zf:
        for info in zf.infolist():
            if info.is_dir() or not info.filename.endswith(".class"):
                continue
            result[info.filename] = sha256_bytes(zf.read(info))
    return result


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--dev-cache", default=str(Path(__file__).resolve().parent.parent / ".cache"))
    parser.add_argument("--player-cache", required=True)
    parser.add_argument("--out", required=True)
    args = parser.parse_args()

    dev_cache = Path(args.dev_cache).resolve()
    player_cache = Path(args.player_cache).resolve()
    out_path = Path(args.out)

    dev_jars = collect_jars(dev_cache)
    player_jars = collect_jars(player_cache)
    all_rels = sorted(set(dev_jars) | set(player_jars))

    jar_details: list[dict] = []
    class_mismatches: list[dict] = []
    missing_classes: list[dict] = []
    extra_classes: list[dict] = []
    total_classes = 0
    equal_classes = 0
    total_jars_compared = 0
    jars_whole_equal = 0

    for rel in all_rels:
        dev_p = dev_jars.get(rel)
        player_p = player_jars.get(rel)
        if dev_p is None or player_p is None:
            jar_details.append(
                {
                    "jar": rel,
                    "present_in_dev": dev_p is not None,
                    "present_in_player": player_p is not None,
                    "classes": 0,
                    "equal": 0,
                    "mismatched": 0,
                    "missing": 0,
                    "extra": 0,
                    "whole_file_equal": False,
                }
            )
            continue
        total_jars_compared += 1
        dev_classes = class_hashes(dev_p)
        player_classes = class_hashes(player_p)
        whole_equal = sha256_file(dev_p) == sha256_file(player_p)
        if whole_equal:
            jars_whole_equal += 1
        mismatched = 0
        missing = 0
        extra = 0
        for name in sorted(set(dev_classes) | set(player_classes)):
            dh = dev_classes.get(name)
            ph = player_classes.get(name)
            if dh is None:
                extra += 1
                extra_classes.append({"jar": rel, "class": name, "player_sha256": ph})
            elif ph is None:
                missing += 1
                missing_classes.append({"jar": rel, "class": name, "dev_sha256": dh})
            elif dh != ph:
                mismatched += 1
                class_mismatches.append(
                    {"jar": rel, "class": name, "dev_sha256": dh, "player_sha256": ph}
                )
            else:
                equal_classes += 1
        total_classes += len(dev_classes)
        jar_details.append(
            {
                "jar": rel,
                "present_in_dev": True,
                "present_in_player": True,
                "classes": len(dev_classes),
                "player_classes": len(player_classes),
                "equal": sum(
                    1 for n in set(dev_classes) & set(player_classes) if dev_classes[n] == player_classes[n]
                ),
                "mismatched": mismatched,
                "missing": missing,
                "extra": extra,
                "whole_file_equal": whole_equal,
                "dev_whole_sha256": sha256_file(dev_p),
                "player_whole_sha256": sha256_file(player_p),
            }
        )

    data_checks: list[dict] = []
    for rel in DATA_FILES:
        dev_p = dev_cache / rel
        player_p = player_cache / rel
        entry = {
            "file": rel,
            "present_in_dev": dev_p.is_file(),
            "present_in_player": player_p.is_file(),
            "equal": False,
        }
        if dev_p.is_file() and player_p.is_file():
            dh = sha256_file(dev_p)
            ph = sha256_file(player_p)
            entry["dev_sha256"] = dh
            entry["player_sha256"] = ph
            entry["equal"] = dh == ph
        data_checks.append(entry)

    all_classes_equal = (
        not class_mismatches
        and not missing_classes
        and not extra_classes
        and all(j["present_in_dev"] and j["present_in_player"] for j in jar_details)
    )
    report = {
        "passed": all_classes_equal,
        "dev_cache": str(dev_cache),
        "player_cache": str(player_cache),
        "summary": {
            "jars_in_dev": len(dev_jars),
            "jars_in_player": len(player_jars),
            "jars_compared": total_jars_compared,
            "jars_whole_file_equal": jars_whole_equal,
            "classes_total_dev": total_classes,
            "classes_equal": equal_classes,
            "classes_mismatched": len(class_mismatches),
            "classes_missing_in_player": len(missing_classes),
            "classes_extra_in_player": len(extra_classes),
        },
        "jars": jar_details,
        "class_mismatches": class_mismatches[:200],
        "missing_classes": missing_classes[:200],
        "extra_classes": extra_classes[:200],
        "data_files": data_checks,
        "explanation": "Any class mismatch must be explained individually; expected count is 0.",
    }
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(json.dumps(report, indent=2, ensure_ascii=False), encoding="utf-8")
    print(json.dumps(report["summary"], indent=2, ensure_ascii=False), flush=True)
    print(f"[parity] passed={all_classes_equal} -> {out_path}", flush=True)
    if not all_classes_equal:
        sys.exit(1)


if __name__ == "__main__":
    main()
