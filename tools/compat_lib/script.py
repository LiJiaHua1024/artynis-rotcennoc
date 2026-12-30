"""Action-only operation script validation (D33, task 30 item 3).

Scripts may only specify actions; entities, blocks, scoreboard, events, packets, and mod-injected
code execution/return values are recorded automatically by the judge.
"""

from __future__ import annotations

import re

MAX_STEPS = 200
MAX_TICKS = 1200
MAX_RADIUS = 32
REF_RE = re.compile(r"^[a-z][a-z0-9_]{0,15}$")
# World and entity commands only. Nothing that stops the server, writes files or changes permissions.
COMMAND_ROOTS = {"setblock", "fill", "clone", "summon", "kill", "tp", "teleport", "damage", "effect", "data",
                 "scoreboard", "tag", "item", "loot", "execute", "attribute", "ride", "gamerule", "time",
                 "weather", "enchant", "experience", "xp"}
FACES = {"down", "up", "north", "south", "west", "east"}
HANDS = {"main", "off"}
GAMEMODES = {"survival", "creative", "adventure", "spectator"}

# Action-only ops: op -> (required fields, optional fields)
OPS = {
    "command": ({"cmd"}, set()),
    "summon": ({"ref", "type", "pos"}, {"nbt", "yaw"}),
    "player": ({"ref", "pos"}, {"gamemode", "yaw", "pitch"}),
    "hold": ({"ref", "hand", "item"}, {"count", "nbt"}),
    "use_item": ({"ref", "hand"}, set()),
    "use_item_on": ({"ref", "hand", "pos", "face"}, set()),
    "start_using": ({"ref", "hand"}, set()),
    "stop_using": ({"ref"}, set()),
    "release_using": ({"ref"}, set()),
    "attack": ({"ref", "target"}, set()),
    "interact": ({"ref", "target", "hand"}, set()),
    "break_block": ({"ref", "pos"}, set()),
    "move": ({"ref", "pos"}, set()),
    "tick": ({"count"}, set()),
}


def is_read(op: str) -> bool:
    return op.startswith("read_")


def _number(value) -> bool:
    return isinstance(value, (int, float)) and not isinstance(value, bool)


def _position(value, radius: int, integers: bool) -> bool:
    if not isinstance(value, list) or len(value) != 3:
        return False
    if not all(_number(v) and (not integers or isinstance(v, int)) for v in value):
        return False
    return abs(value[0]) <= radius and abs(value[2]) <= radius and abs(value[1]) <= 64


def _command_ok(command: str) -> str | None:
    text = command.lstrip("/").strip()
    roots = [text.split(" ", 1)[0]] + re.findall(r"\brun\s+/?([a-z_:-]+)", text)
    bad = [r for r in roots if r not in COMMAND_ROOTS]
    if len(text) > 400 or "\n" in text:
        return "command too long or has a line break"
    return f"command {bad[0]!r} is not allowed" if bad else None


def _check_step(step, radius: int, refs: set[str], players: set[str]) -> str | None:
    if not isinstance(step, dict):
        return "step must be an object"
    op = step.get("op")
    if isinstance(op, str) and is_read(op):
        return f"{op} is not allowed; scripts only write actions and the judge records all observations (D33)"
    if op not in OPS:
        return "unknown op"
    required, optional = OPS[op]
    keys = set(step) - {"op"}
    if not required <= keys or not keys <= required | optional:
        return f"{op} needs {sorted(required)} and allows {sorted(optional)}"
    if "cmd" in step:
        return _command_ok(str(step["cmd"]))
    if op in ("summon", "player"):
        if not REF_RE.match(str(step["ref"])) or step["ref"] in refs:
            return "ref must be new and lowercase"
        refs.add(step["ref"])
        if op == "player":
            players.add(step["ref"])
            if step.get("gamemode", "survival") not in GAMEMODES:
                return "unknown gamemode"
    elif "ref" in step and step["ref"] not in refs:
        return f"unknown ref {step['ref']!r}"
    if op in ("use_item", "use_item_on", "attack", "interact", "break_block") \
            and step["ref"] not in players:
        return f"{op} needs a player ref"
    if "target" in step and step["target"] not in refs:
        return f"unknown target {step['target']!r}"
    if "hand" in step and step["hand"] not in HANDS:
        return "hand must be main or off"
    if "face" in step and step["face"] not in FACES:
        return "unknown face"
    if "pos" in step and not _position(step["pos"], radius, op in ("break_block", "use_item_on")):
        return "pos must be three numbers inside the arena (whole numbers for blocks)"
    if op == "tick" and not (isinstance(step["count"], int) and 1 <= step["count"] <= 200):
        return "tick count must be 1..200"
    if op == "hold" and not (isinstance(step.get("count", 1), int) and 1 <= step.get("count", 1) <= 64):
        return "item count must be 1..64"
    for key in ("yaw", "pitch"):
        if key in step and not _number(step[key]):
            return f"{key} must be a number"
    for key in ("type", "item", "nbt"):
        if key in step and not isinstance(step[key], str):
            return f"{key} must be a string"
    return None


def check_script(script: dict, label: str = "script.json") -> list[str]:
    if script.get("format") != 1 or not set(script) <= {"format", "description", "radius", "steps"}:
        return [f"{label}: format must be 1 and only description, radius and steps are allowed"]
    radius = script.get("radius", 8)
    steps = script.get("steps")
    if not isinstance(radius, int) or not 1 <= radius <= MAX_RADIUS:
        return [f"{label}: radius must be 1..{MAX_RADIUS}"]
    if not isinstance(steps, list) or not 1 <= len(steps) <= MAX_STEPS:
        return [f"{label}: 1..{MAX_STEPS} steps are required"]
    errors: list[str] = []
    refs: set[str] = set()
    players: set[str] = set()
    ticks = 0
    actions = 0
    for index, step in enumerate(steps):
        problem = _check_step(step, radius, refs, players)
        if problem:
            errors.append(f"{label} step {index}: {problem}")
        elif step["op"] == "tick":
            ticks += step["count"]
        else:
            actions += 1
    if ticks > MAX_TICKS:
        errors.append(f"{label}: more than {MAX_TICKS} ticks")
    if actions == 0 and not errors:
        errors.append(f"{label}: the script performs no actions (only tick)")
    return errors
