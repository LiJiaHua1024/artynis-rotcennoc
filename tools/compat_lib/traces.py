"""Comparison of script traces between the mods' own loader and Artynis."""

from __future__ import annotations

import json
from pathlib import Path

from compat_lib.script import is_read

# Data only the Forge-patched game writes. Everything else must be equal.
FORGE_ONLY_KEYS = {"ForgeCaps", "ForgeData", "UUID", "CanUpdate"}


def normalize(value):
    if isinstance(value, dict):
        return {k: normalize(v) for k, v in value.items()
                if k not in FORGE_ONLY_KEYS and not k.startswith(("forge:", "Forge"))}
    if isinstance(value, list):
        return [normalize(v) for v in value
                if not (isinstance(v, dict) and str(v.get("Name", "")).startswith("forge:"))]
    return value


def load_trace(path: Path) -> dict | None:
    if not path.is_file():
        return None
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
    except (UnicodeDecodeError, json.JSONDecodeError):
        return None
    return data if isinstance(data, dict) and isinstance(data.get("steps"), list) else None


def completed(trace: dict | None) -> bool:
    return bool(trace and trace.get("completed"))


def _first_difference(a, b, path: str) -> str:
    if isinstance(a, dict) and isinstance(b, dict):
        for key in sorted(set(a) | set(b)):
            if a.get(key, "<absent>") != b.get(key, "<absent>"):
                return _first_difference(a.get(key, "<absent>"), b.get(key, "<absent>"), f"{path}.{key}")
    if isinstance(a, list) and isinstance(b, list) and len(a) == len(b):
        for index, (x, y) in enumerate(zip(a, b)):
            if x != y:
                return _first_difference(x, y, f"{path}[{index}]")
    return f"{path}: {json.dumps(a)[:200]} != {json.dumps(b)[:200]}"


def differences(expected: dict, got: dict, *, reads_only: bool = False) -> list[str]:
    def steps(trace):
        return [normalize(s) for s in trace["steps"] if not reads_only or is_read(str(s.get("op", "")))]

    a, b = steps(expected), steps(got)
    found = []
    if len(a) != len(b):
        found.append(f"{len(a)} step(s) expected, {len(b)} recorded")
    for x, y in zip(a, b):
        if x != y:
            label = x.get("label") or x.get("op")
            found.append(_first_difference(x, y, f"step {x.get('i')} ({label})"))
    return found
