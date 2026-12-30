"""Comparison of machine-recorded traces between the mods' own loader and Artynis (D33).

Only Forge-structural extras (ForgeCaps/ForgeData/CanUpdate/forge: attributes and channels) are
normalized across loaders; run-to-run volatile fields are discovered dynamically by comparing the
two runs on the original loader (truth-a vs truth-b) and nothing else is masked.
"""

from __future__ import annotations

import json
from pathlib import Path

# Structural NBT/attribute keys that only the Forge-patched runtime writes (not present on pure Fabric).
FORGE_ONLY_KEYS = {"ForgeCaps", "ForgeData", "CanUpdate"}

# Fields that must never be masked even if they vary between truth-a and truth-b.
PROTECTED_LEAF_KEYS = {
    "type", "alive", "removed", "health", "maxHealth", "isBlocking", "isUsingItem",
    "onClimbable", "sleeping", "hurtTime", "armor", "onGround", "onFire", "food",
    "xpLevel", "state", "packetId", "name", "op", "count", "hits", "item", "broken",
    "result", "using", "canceled",
}
MAX_VOLATILE_PATHS = 64
MAX_VOLATILE_RATIO = 0.15


def normalize(value):
    if isinstance(value, dict):
        return {k: normalize(v) for k, v in value.items()
                if k not in FORGE_ONLY_KEYS and not k.startswith(("forge:", "Forge"))}
    if isinstance(value, list):
        out = []
        for item in value:
            if isinstance(item, dict):
                if str(item.get("Name", "")).startswith("forge:"):
                    continue
                if str(item.get("channel", "")).startswith(("forge:", "fml:")):
                    continue
            out.append(normalize(item))
        return out
    return value


def load_trace(path: Path) -> dict | None:
    if not path.is_file():
        return None
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
    except (UnicodeDecodeError, json.JSONDecodeError):
        return None
    if not isinstance(data, dict):
        return None
    if isinstance(data.get("scripts"), dict) or isinstance(data.get("steps"), list):
        return data
    return None


def completed(trace: dict | None) -> bool:
    return bool(trace and trace.get("completed"))


def _trace_view(trace: dict, *, include_mod_injections: bool) -> dict:
    """Canonical normalized script map {script_name: {steps, final, events, packets, [modInjections]}}."""
    if isinstance(trace.get("scripts"), dict):
        scripts = {}
        for name in sorted(trace["scripts"]):
            s = trace["scripts"][name]
            view = {
                "steps": normalize(s.get("steps", [])),
                "final": normalize(s.get("final", {})),
                "events": normalize(s.get("events", [])),
                "packets": normalize(s.get("packets", [])),
            }
            if include_mod_injections:
                view["modInjections"] = s.get("modInjections", {})
            scripts[name] = view
        return scripts
    return {"script.json": {"steps": normalize(trace.get("steps", []))}}


def _is_scalar(v) -> bool:
    return v is None or isinstance(v, (bool, int, float, str))


def _is_primitive_vector(v) -> bool:
    """Short fixed-length array of primitives, such as Minecraft's 4-int UUID tag."""
    return isinstance(v, list) and 0 < len(v) <= 8 and all(_is_scalar(x) for x in v)


def _is_protected_path(path: str) -> bool:
    if ".modInjections" in path or path.endswith(".modInjections"):
        return True
    last = path.rsplit(".", 1)[-1]
    if "[" in last:
        last = last.split("[", 1)[0]
    return last in PROTECTED_LEAF_KEYS


def _count_leaves(value) -> int:
    if isinstance(value, dict):
        return sum(_count_leaves(v) for v in value.values())
    if isinstance(value, list):
        if _is_primitive_vector(value):
            return 1
        return sum(_count_leaves(v) for v in value)
    return 1


def _collect_volatile(a, b, path: str, volatile: set[str], fatal: list[str]) -> None:
    if a == b:
        return
    if _is_protected_path(path):
        fatal.append(f"{path}: {json.dumps(a)[:160]} != {json.dumps(b)[:160]}")
        return
    if type(a) is not type(b):
        fatal.append(f"{path}: type mismatch {type(a).__name__} != {type(b).__name__}")
        return
    if _is_scalar(a) or (_is_primitive_vector(a) and _is_primitive_vector(b) and len(a) == len(b)):
        volatile.add(path)
        return
    if isinstance(a, dict):
        if set(a) != set(b):
            missing = sorted(set(a) - set(b))
            extra = sorted(set(b) - set(a))
            fatal.append(f"{path}: keys differ (missing={missing[:5]}, extra={extra[:5]})")
            return
        for key in sorted(a):
            _collect_volatile(a[key], b[key], f"{path}.{key}" if path else key, volatile, fatal)
        return
    if isinstance(a, list):
        if len(a) != len(b):
            fatal.append(f"{path}: list length {len(a)} != {len(b)}")
            return
        for idx, (x, y) in enumerate(zip(a, b)):
            _collect_volatile(x, y, f"{path}[{idx}]", volatile, fatal)
        return
    fatal.append(f"{path}: {json.dumps(a)[:160]} != {json.dumps(b)[:160]}")


def find_volatile_paths(trace_a: dict, trace_b: dict) -> tuple[list[str], list[str]]:
    """Compares two runs on the original loader (truth-a vs truth-b).

    Returns (masked_paths, fatal_diffs). Only non-protected leaf paths that differ between the two
    runs on the original loader are returned in masked_paths; structural or protected diffs are
    returned in fatal_diffs and cause the truth gate to reject.
    """
    va = _trace_view(trace_a, include_mod_injections=True)
    vb = _trace_view(trace_b, include_mod_injections=True)
    volatile: set[str] = set()
    fatal: list[str] = []
    _collect_volatile(va, vb, "", volatile, fatal)
    if not fatal and volatile:
        total_leaves = max(1, _count_leaves(va))
        if len(volatile) > MAX_VOLATILE_PATHS or (total_leaves >= 40 and (len(volatile) / total_leaves) > MAX_VOLATILE_RATIO):
            fatal.append(f"too many volatile fields between truth runs ({len(volatile)}/{total_leaves})")
    return sorted(volatile), fatal


def _diff(a, b, path: str, masked: set[str], out: list[str], limit: int = 20) -> None:
    if len(out) >= limit or path in masked or a == b:
        return
    if isinstance(a, dict) and isinstance(b, dict):
        for key in sorted(set(a) | set(b)):
            child = f"{path}.{key}" if path else key
            if child in masked:
                continue
            if key not in a:
                out.append(f"{child}: <absent> != {json.dumps(b[key])[:180]}")
            elif key not in b:
                out.append(f"{child}: {json.dumps(a[key])[:180]} != <absent>")
            else:
                _diff(a[key], b[key], child, masked, out, limit)
            if len(out) >= limit:
                return
        return
    if isinstance(a, list) and isinstance(b, list):
        if len(a) != len(b):
            out.append(f"{path}: length {len(a)} != {len(b)}")
            return
        for idx, (x, y) in enumerate(zip(a, b)):
            _diff(x, y, f"{path}[{idx}]", masked, out, limit)
            if len(out) >= limit:
                return
        return
    out.append(f"{path}: {json.dumps(a)[:180]} != {json.dumps(b)[:180]}")


def differences(expected: dict, got: dict, *, masked_paths: list[str] | set[str] = (),
                include_mod_injections: bool = True) -> list[str]:
    va = _trace_view(expected, include_mod_injections=include_mod_injections)
    vb = _trace_view(got, include_mod_injections=include_mod_injections)
    found: list[str] = []
    _diff(va, vb, "", set(masked_paths), found)
    return found
