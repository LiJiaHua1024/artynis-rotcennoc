"""Task 19 Criterion 4: scan built release jars for any Minecraft classes or resources."""

from __future__ import annotations

import argparse
import hashlib
import json
import re
import sys
import zipfile
from pathlib import Path

FORBIDDEN_PATTERNS = [
    ("minecraft_class_or_resource", re.compile(r"^net/minecraft/(?!forge/)")),
    ("mojang_class", re.compile(r"^com/mojang/")),
    ("minecraft_assets", re.compile(r"^assets/minecraft/")),
    ("minecraft_data", re.compile(r"^data/minecraft/")),
    ("minecraft_realms_assets", re.compile(r"^assets/realms/")),
    ("nested_jar", re.compile(r"\.jar$")),
]


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1 << 16), b""):
            h.update(chunk)
    return h.hexdigest()


def scan_jar(path: Path) -> dict:
    forbidden: list[dict] = []
    entry_count = 0
    with zipfile.ZipFile(path) as zf:
        for info in zf.infolist():
            if info.is_dir():
                continue
            entry_count += 1
            for rule, pat in FORBIDDEN_PATTERNS:
                if pat.search(info.filename):
                    forbidden.append({"entry": info.filename, "rule": rule})
                    break
    return {
        "jar": str(path),
        "sha256": sha256_file(path),
        "entry_count": entry_count,
        "forbidden_count": len(forbidden),
        "forbidden": forbidden[:100],
    }


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--jars", nargs="+", required=True)
    parser.add_argument("--out", required=True)
    args = parser.parse_args()

    results = []
    passed = True
    for raw in args.jars:
        p = Path(raw)
        if not p.is_file():
            results.append({"jar": str(p), "missing": True, "forbidden_count": 1})
            passed = False
            continue
        r = scan_jar(p)
        if r["forbidden_count"] > 0:
            passed = False
        results.append(r)

    report = {"passed": passed, "jars": results}
    out_path = Path(args.out)
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(json.dumps(report, indent=2, ensure_ascii=False), encoding="utf-8")
    for r in results:
        print(
            f"[release-scan] {r.get('jar')} entries={r.get('entry_count')} forbidden={r.get('forbidden_count')}",
            flush=True,
        )
    print(f"[release-scan] passed={passed} -> {out_path}", flush=True)
    if not passed:
        sys.exit(1)


if __name__ == "__main__":
    main()
