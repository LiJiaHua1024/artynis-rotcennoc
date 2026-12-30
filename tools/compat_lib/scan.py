"""Forbidden gate (static) and generated-code gate (pre-Mixin dump diff)."""

from __future__ import annotations

import subprocess
from pathlib import Path

from env_utils import java17_exe
from compat_lib.build import judge_tools
from compat_lib.common import FORBIDDEN_RULES, Infrastructure, RULES_FILE, read_json, write_json

PACKAGE = "io.github.lijiahua1024.rotcennoc.compatjudge"


def _java(main: str, *args: str) -> None:
    """Exit 0 and 1 are results; anything else is a broken judge."""
    proc = subprocess.run([java17_exe(), "-cp", judge_tools(), f"{PACKAGE}.{main}", *args], capture_output=True,
                          text=True, encoding="utf-8", errors="replace", check=False)
    if proc.returncode not in (0, 1):
        raise Infrastructure(f"{main} failed ({proc.returncode}): {(proc.stdout + proc.stderr)[-2000:]}")


def scan_adapter(jar: Path, *, target_classes: set[str], mod_ids: set[str], mixin_configs: list[str],
                 work: Path) -> list[dict]:
    work.mkdir(parents=True, exist_ok=True)
    scan_input = work / "scan-input.json"
    out = work / "forbidden.json"
    write_json(scan_input, {"targetClasses": sorted(target_classes), "allowedModIds": sorted(mod_ids),
                            "mixinConfigs": sorted(mixin_configs)})
    out.unlink(missing_ok=True)
    _java("AdapterScanner", str(FORBIDDEN_RULES), str(RULES_FILE), str(scan_input), str(jar), str(out))
    if not out.is_file():
        raise Infrastructure("AdapterScanner wrote no report")
    return read_json(out)


def diff_dumps(with_zip: Path, without_zip: Path, vanilla_jar: Path, out: Path) -> dict:
    out.unlink(missing_ok=True)
    _java("DumpDiff", str(FORBIDDEN_RULES), str(RULES_FILE), str(with_zip), str(without_zip), str(vanilla_jar),
          str(out))
    if not out.is_file():
        raise Infrastructure("DumpDiff wrote no report")
    return read_json(out)
