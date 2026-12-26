"""Count non-blank, non-comment Java LOC per sample and strategy for Part 4."""

from __future__ import annotations

import json
from pathlib import Path

ROOT = Path(r"e:\artynis-rotcennoc\pilot\fabric-pilot\src\main\java")


def count_code_lines(path: Path) -> int:
    in_block = False
    n = 0
    for raw in path.read_text(encoding="utf-8").splitlines():
        s = raw.strip()
        if not s:
            continue
        if in_block:
            if "*/" in s:
                in_block = False
            continue
        if s.startswith("/*"):
            if "*/" not in s:
                in_block = True
            continue
        if s.startswith("//") or s.startswith("*"):
            continue
        n += 1
    return n


def count_section_lines(path: Path, start_marker: str, end_marker: str) -> int:
    lines = path.read_text(encoding="utf-8").splitlines()
    collecting = False
    n = 0
    for raw in lines:
        if start_marker in raw:
            collecting = True
            continue
        if collecting and end_marker in raw:
            break
        if collecting:
            s = raw.strip()
            if s and not s.startswith("//"):
                n += 1
    return n


def main() -> None:
    ins_dir = ROOT / "dev/artynis/pilot/insert/mixin"
    engine = ROOT / "dev/artynis/pilot/replace/ForgePatchEngine.java"

    insert_loc = {
        "S1": count_code_lines(ins_dir / "S1LivingEntityInsertMixin.java"),
        "S2": count_code_lines(ins_dir / "S2ServerPlayerGameModeInsertMixin.java")
              + count_code_lines(ins_dir / "BlockPopExperienceInvoker.java"),
        "S3": count_code_lines(ins_dir / "S3ItemStackInsertMixin.java"),
        "S4": count_code_lines(ins_dir / "S4ExplosionInsertMixin.java")
              + count_code_lines(ROOT / "dev/artynis/pilot/insert/PilotExplosionAccess.java"),
        "S5": count_code_lines(ins_dir / "S5ChatScreenInsertMixin.java"),
        "shared_plugin": count_code_lines(ROOT / "dev/artynis/pilot/insert/PilotInsertMixinPlugin.java"),
    }

    replace_loc = {
        "S1": count_section_lines(engine, "// S1:", "// S2:"),
        "S2": count_section_lines(engine, "// S2:", "// Supporting probe interface on BlockState"),
        "S3": count_section_lines(engine, "// S3:", "// S4:"),
        "S4": count_section_lines(engine, "// S4:", "// S5:"),
        "S5": count_section_lines(engine, "// S5:", "return changed;"),
        "shared_engine_and_hook": count_code_lines(engine)
                                  + count_code_lines(ROOT / "dev/artynis/pilot/replace/PilotPreLaunch.java"),
    }

    out = {"insert_loc": insert_loc, "replace_sample_config_loc": replace_loc}
    print(json.dumps(out, indent=2))


if __name__ == "__main__":
    main()
