"""Forbidden gate (static), generated-code gate (pre-Mixin dump diff), and security lists."""

from __future__ import annotations

import functools
import hashlib
import subprocess
from pathlib import Path

from env_utils import java17_exe
from compat_lib.build import judge_tools
from compat_lib.common import CACHE, FORBIDDEN_RULES, Infrastructure, ROOT, RULES_FILE, read_json, write_json

PACKAGE = "io.github.lijiahua1024.rotcennoc.compatjudge"
MOJANG_MAP = (CACHE / "forge-client" / "libraries" / "net" / "minecraft" / "client"
              / "1.20.1-20230612.114412" / "client-1.20.1-20230612.114412-mappings.txt")
MCP_ZIP = CACHE / "downloads" / "mcp_config-1.20.1-20230612.114412.zip"
INTERMEDIARY_JAR = CACHE / "downloads" / "intermediary-1.20.1-v2.jar"
VANILLA_CLIENT_SRG = (CACHE / "forge-client" / "libraries" / "net" / "minecraft" / "client"
                      / "1.20.1-20230612.114412" / "client-1.20.1-20230612.114412-srg.jar")
VANILLA_SERVER_SRG = (CACHE / "forge-server" / "libraries" / "net" / "minecraft" / "server"
                      / "1.20.1-20230612.114412" / "server-1.20.1-20230612.114412-srg.jar")
FORGE_CLIENT_JAR = (CACHE / "forge-client" / "libraries" / "net" / "minecraftforge" / "forge"
                    / "1.20.1-47.4.32" / "forge-1.20.1-47.4.32-client.jar")
MANIFEST_JSON = ROOT / "patches" / "manifest.json"
QUESTIONS_JSON = ROOT / "verifier" / "split" / "questions.json"
FORGE_USERDEV_JAR = CACHE / "downloads" / "forge-1.20.1-47.4.32-userdev.jar"
FABRIC_API_JAR = CACHE / "downloads" / "fabric-api-0.92.13+1.20.1.jar"
SECURITY_LISTS_FILE = CACHE / "compat" / "security-lists.json"


def _java(main: str, *args: str) -> None:
    """Exit 0 and 1 are results; anything else is a broken judge."""
    proc = subprocess.run([java17_exe(), "-cp", judge_tools(), f"{PACKAGE}.{main}", *args], capture_output=True,
                          text=True, encoding="utf-8", errors="replace", check=False)
    if proc.returncode not in (0, 1):
        raise Infrastructure(f"{main} failed ({proc.returncode}): {(proc.stdout + proc.stderr)[-2000:]}")


@functools.lru_cache(maxsize=None)
def ensure_security_lists() -> Path:
    """Generates client-only class and sensitive member lists from mappings and vanilla jars."""
    gen_src = ROOT / "verifier" / "compat-judge" / "java" / "src" / "io" / "github" / "lijiahua1024" / "rotcennoc" / "compatjudge" / "SecurityListGenerator.java"
    h = hashlib.sha256(RULES_FILE.read_bytes())
    if gen_src.is_file():
        h.update(gen_src.read_bytes())
    rules_sha = h.hexdigest()[:16]
    stamp = CACHE / "compat" / "security-lists.sha"
    if SECURITY_LISTS_FILE.is_file() and stamp.is_file() and stamp.read_text(encoding="utf-8").strip() == rules_sha:
        return SECURITY_LISTS_FILE
    SECURITY_LISTS_FILE.parent.mkdir(parents=True, exist_ok=True)
    SECURITY_LISTS_FILE.unlink(missing_ok=True)
    _java("SecurityListGenerator", str(RULES_FILE), str(MOJANG_MAP), str(MCP_ZIP), str(INTERMEDIARY_JAR),
          str(VANILLA_CLIENT_SRG), str(VANILLA_SERVER_SRG), str(SECURITY_LISTS_FILE))
    if not SECURITY_LISTS_FILE.is_file():
        raise Infrastructure("SecurityListGenerator wrote no output")
    stamp.write_text(rules_sha, encoding="utf-8")
    return SECURITY_LISTS_FILE


def check_rename_rules_against_security(descriptor: dict, security_lists: dict) -> list[str]:
    """Rejects rename rules that target client-only classes or sensitive MC/Mojang owners/members."""
    client_classes = set(security_lists.get("clientOnlyInterClasses", [])) | set(security_lists.get("clientOnlyMojClasses", []))
    client_prefixes = tuple(security_lists.get("clientOnlyPrefixes", []))
    sens_owners = set(security_lists.get("sensitiveInterOwners", [])) | set(security_lists.get("sensitiveMojOwners", []))
    sens_members = (set(security_lists.get("sensitiveInterMembers", []))
                    | set(security_lists.get("sensitiveMojMembers", []))
                    | set(security_lists.get("sensitiveSrgMembers", [])))
    sens_tokens = set(security_lists.get("sensitiveMethodStringTokens", []))
    errors: list[str] = []
    for index, rule in enumerate(descriptor.get("rules", [])):
        if rule.get("type") != "rename":
            continue
        where = f"rules[{index}]"
        owner = str(rule.get("owner") or "").strip().replace(".", "/")
        to = str(rule.get("to") or "").strip().replace(".", "/")
        if owner and (owner in client_classes or owner.startswith(client_prefixes) or owner in sens_owners):
            errors.append(f"{where}: rename owner {owner} is client-only or sensitive")
        if rule.get("kind") == "class":
            if to in client_classes or to.startswith(client_prefixes) or to in sens_owners:
                errors.append(f"{where}: rename class target {to} is client-only or sensitive")
        else:
            if (owner and f"{owner}#{to}" in sens_members) or to in sens_tokens:
                errors.append(f"{where}: rename member target {to} is sensitive")
    return errors


def scan_adapter(jar: Path, *, target_classes: set[str], mod_ids: set[str], mixin_configs: list[str],
                 work: Path, security_lists_path: Path | None = None) -> list[dict]:
    work.mkdir(parents=True, exist_ok=True)
    sec_path = security_lists_path or ensure_security_lists()
    scan_input = work / "scan-input.json"
    out = work / "forbidden.json"
    write_json(scan_input, {"targetClasses": sorted(target_classes), "allowedModIds": sorted(mod_ids),
                            "mixinConfigs": sorted(mixin_configs)})
    out.unlink(missing_ok=True)
    _java("AdapterScanner", str(FORBIDDEN_RULES), str(RULES_FILE), str(sec_path), str(scan_input), str(jar), str(out))
    if not out.is_file():
        raise Infrastructure("AdapterScanner wrote no report")
    return read_json(out)


def diff_dumps(with_zip: Path, without_zip: Path, vanilla_jar: Path, out: Path,
               *, security_lists_path: Path | None = None, allowed_classes: set[str] | None = None) -> dict:
    sec_path = security_lists_path or ensure_security_lists()
    out.unlink(missing_ok=True)
    args = [str(FORBIDDEN_RULES), str(RULES_FILE), str(sec_path), str(with_zip), str(without_zip),
            str(vanilla_jar), str(out)]
    if allowed_classes:
        extra = out.parent / "dump-allowed-classes.json"
        write_json(extra, {"allowedClasses": sorted(allowed_classes)})
        args.append(str(extra))
    _java("DumpDiff", *args)
    if not out.is_file():
        raise Infrastructure("DumpDiff wrote no report")
    return read_json(out)


def scan_checkpoints(loader: str, targets: list[dict], mods_dir: Path, out: Path) -> dict:
    """Scans target mod jars for mixins targeting Forge-modified or Forge-removed-call methods."""
    out.parent.mkdir(parents=True, exist_ok=True)
    inp = out.parent / "checkpoint-input.json"
    write_json(inp, {
        "loader": loader,
        "fabricApiJar": str(FABRIC_API_JAR) if FABRIC_API_JAR.is_file() else "",
        "targets": [{"mod_id": t["mod_id"], "jar": str(mods_dir / t["file"])} for t in targets],
    })
    out.unlink(missing_ok=True)
    _java("CheckpointScanner", str(MANIFEST_JSON), str(MOJANG_MAP), str(MCP_ZIP), str(INTERMEDIARY_JAR),
          str(VANILLA_SERVER_SRG), str(FORGE_CLIENT_JAR), str(inp), str(out))
    if not out.is_file():
        raise Infrastructure("CheckpointScanner wrote no report")
    return read_json(out)


def analyze_forge_cost(with_zip: Path, without_zip: Path, vanilla_jar: Path, adapter_jar: Path, out: Path) -> dict:
    """Classifies every Forge atomic change on every Minecraft method touched by an adapter (D33)."""
    out.parent.mkdir(parents=True, exist_ok=True)
    out.unlink(missing_ok=True)
    _java("ForgeCostAnalyzer", str(QUESTIONS_JSON), str(MANIFEST_JSON), str(FORGE_USERDEV_JAR),
          str(with_zip), str(without_zip), str(vanilla_jar), str(adapter_jar), str(out))
    if not out.is_file():
        raise Infrastructure("ForgeCostAnalyzer wrote no report")
    return read_json(out)
