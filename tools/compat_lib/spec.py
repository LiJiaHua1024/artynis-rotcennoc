"""Format gate: the submission's spec, adapter descriptor, mixin configs and sources.

Format reference: verifier/compat-judge/FORMAT.md.
"""

from __future__ import annotations

import json
import re
from pathlib import Path

from compat_lib.script import check_script

SPEC_FILE = "compat-spec.json"
SCRIPT_FILE = "script.json"
DESCRIPTOR = "src/main/resources/META-INF/artynis-compat.json"

MOD_ID_RE = re.compile(r"^[a-z][a-z0-9_-]{1,63}$")
MODRINTH_ID_RE = re.compile(r"^[A-Za-z0-9]{8}$")
SHA512_RE = re.compile(r"^[0-9a-f]{128}$")
TREE_RE = re.compile(r"^[0-9a-f]{40}$")
JAVA_NAME_RE = re.compile(r"^[A-Za-z_$][A-Za-z0-9_$]*$")
PACKAGE_RE = re.compile(r"^\s*package\s+([A-Za-z_][A-Za-z0-9_.]*)\s*;", re.M)
RESERVED_PACKAGES = ("java.", "javax.", "net.", "com.mojang.", "org.spongepowered.", "org.objectweb.", "org.slf4j.",
                     "cpw.", "io.github.lijiahua1024.rotcennoc.kernel", "io.github.lijiahua1024.rotcennoc.patches",
                     "io.github.lijiahua1024.rotcennoc.verifier", "io.github.lijiahua1024.rotcennoc.compatrunner")

DESCRIPTOR_KEYS = {"schema_version", "id", "version", "description", "environment", "targets", "rules", "mixins",
                   "entrypoints"}
RULE_KEYS = {
    "retarget_injection": {"type", "mixin", "handler", "handler_desc", "annotation", "method", "at", "slice",
                           "constant", "convert_to", "variable_index", "variable_ordinal", "local_params",
                           "cancellable", "require"},
    "skip_injection": {"type", "mixin", "handler", "handler_desc", "annotation", "reason"},
    "keep_vanilla": {"type", "target_class", "method", "field", "reason"},
    "rename": {"type", "scope", "kind", "owner", "from", "desc", "to"},
}
MIXIN_CONFIG_KEYS = {"required", "minVersion", "package", "compatibilityLevel", "mixins", "client", "server",
                     "injectors", "priority", "overwrites"}
MAX_RULES = 8  # every rule costs one game run in the needed gate


def adapter_id(name: str) -> str:
    return name.replace("-", "_")


def exact_pins(loader: str, version: str) -> set[str]:
    """version_range spellings that match this version only (kernel CompatVersionMatcher)."""
    return {version, "=" + version} if loader == "fabric" else {f"[{version}]"}


def internal_name(name: str) -> str:
    name = name.strip()
    if name.startswith("L") and name.endswith(";"):
        name = name[1:-1]
    return name.replace(".", "/")


def _load(path: Path, errors: list[str]) -> dict | None:
    if not path.is_file():
        errors.append(f"missing {path.name}")
        return None
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
    except (UnicodeDecodeError, json.JSONDecodeError) as exc:
        errors.append(f"{path.name}: not valid JSON ({exc})")
        return None
    if not isinstance(data, dict):
        errors.append(f"{path.name}: the top level must be an object")
        return None
    return data


def _check_source(source, where: str) -> list[str]:
    if not isinstance(source, dict):
        return [f"{where}: source must be an object"]
    kind = source.get("type")
    if kind == "modrinth":
        if set(source) != {"type", "project_id", "version_id", "url", "sha512"}:
            return [f"{where}: a modrinth source needs exactly type, project_id, version_id, url, sha512"]
        errors = []
        for key in ("project_id", "version_id"):
            if not MODRINTH_ID_RE.match(str(source[key])):
                errors.append(f"{where}: {key} is not a Modrinth id")
        prefix = f"https://cdn.modrinth.com/data/{source['project_id']}/versions/{source['version_id']}/"
        if not str(source["url"]).startswith(prefix):
            errors.append(f"{where}: url must start with {prefix}")
        if not SHA512_RE.match(str(source["sha512"])):
            errors.append(f"{where}: sha512 must be 128 lowercase hex digits")
        return errors
    if kind == "fixture":
        if set(source) != {"type", "name", "tree"}:
            return [f"{where}: a fixture source needs exactly type, name, tree"]
        if not re.match(r"^[a-z0-9-]+$", str(source["name"])) or not TREE_RE.match(str(source["tree"])):
            return [f"{where}: invalid fixture name or tree hash"]
        return []
    return [f"{where}: source type must be modrinth or fixture"]


def check_spec(spec: dict) -> list[str]:
    errors: list[str] = []
    if spec.get("format") != 1 or not set(spec) <= {"format", "targets", "dependencies", "disabled_forge_changes"}:
        errors.append(f"{SPEC_FILE}: format must be 1 and only targets, dependencies and disabled_forge_changes are allowed")
    disabled_changes = spec.get("disabled_forge_changes", [])
    if not isinstance(disabled_changes, list) or any(not isinstance(c, str) or not c.strip() for c in disabled_changes):
        errors.append(f"{SPEC_FILE}: disabled_forge_changes must be a list of non-empty Forge change ids")
    elif len(set(disabled_changes)) != len(disabled_changes):
        errors.append(f"{SPEC_FILE}: disabled_forge_changes contains duplicate entries")
    targets = spec.get("targets")
    deps = spec.get("dependencies", [])
    if not isinstance(targets, list) or not targets or not isinstance(deps, list):
        return errors + [f"{SPEC_FILE}: targets must be a non-empty list and dependencies a list"]
    seen: set[str] = set()
    loaders: set[str] = set()
    for role, entries, keys in (("target", targets, {"mod_id", "loader", "version", "source"}),
                                ("dependency", deps, {"mod_id", "version", "source"})):
        for entry in entries:
            if not isinstance(entry, dict) or set(entry) != keys:
                errors.append(f"{SPEC_FILE}: each {role} needs exactly {', '.join(sorted(keys))}")
                continue
            mod_id = str(entry["mod_id"])
            where = f"{role} {mod_id}"
            if not MOD_ID_RE.match(mod_id):
                errors.append(f"{where}: invalid mod id")
            if mod_id in seen:
                errors.append(f"{where}: listed twice")
            seen.add(mod_id)
            version = entry["version"]
            wildcard = r"[\s|,\[\]()<>=^~*]|(^|\.)[xX](\.|$|[-+])"
            if not isinstance(version, str) or not version or re.search(wildcard, version):
                errors.append(f"{where}: version must be the plain version string of the file")
            if role == "target":
                loaders.add(str(entry["loader"]))
            errors += _check_source(entry["source"], where)
    if loaders - {"fabric", "forge"}:
        errors.append(f"{SPEC_FILE}: loader must be fabric or forge")
    if len(loaders) > 1:
        errors.append("Fabric and Forge targets together have no single original loader; a human decides (D30)")
    return errors


def _check_rule(rule, index: int) -> list[str]:
    where = f"rules[{index}]"
    if not isinstance(rule, dict) or rule.get("type") not in RULE_KEYS:
        return [f"{where}: unknown rule type"]
    kind = rule["type"]
    extra = set(rule) - RULE_KEYS[kind]
    if extra:
        return [f"{where}: unknown field(s) {', '.join(sorted(extra))}"]
    errors = []
    if "require" in rule and (not isinstance(rule["require"], int) or rule["require"] < 1):
        errors.append(f"{where}: require must be at least 1, a missed injection has to fail")
    if kind == "keep_vanilla":
        if not internal_name(str(rule.get("target_class", ""))).startswith("net/minecraft/"):
            errors.append(f"{where}: keep_vanilla only applies to net.minecraft classes")
    elif kind == "rename":
        to = str(rule.get("to", ""))
        if rule.get("kind") != "class" and not JAVA_NAME_RE.match(to):
            errors.append(f"{where}: rename target must be a plain member name")
        if to in ("getenv", "getProperty", "forName", "exec", "exit"):
            errors.append(f"{where}: rename target {to} is not allowed")
    elif not isinstance(rule.get("mixin"), str):
        errors.append(f"{where}: mixin is required")
    return errors


def rule_classes(descriptor: dict) -> list[tuple[str, str]]:
    """(where, class) pairs that a rule rewrites; each must belong to a declared target mod."""
    pairs: list[tuple[str, str]] = []
    for index, rule in enumerate(descriptor.get("rules", [])):
        where = f"rules[{index}]"
        kind = rule.get("type")
        if kind in ("retarget_injection", "skip_injection"):
            pairs.append((where, internal_name(str(rule.get("mixin", "")))))
        elif kind == "rename":
            scope = rule.get("scope", [])
            for name in [scope] if isinstance(scope, str) else scope:
                pairs.append((where, internal_name(str(name))))
            owner = rule.get("owner")
            if owner and not internal_name(str(owner)).startswith("net/minecraft/"):
                pairs.append((where, internal_name(str(owner))))
            if rule.get("kind") == "class":
                to = internal_name(str(rule.get("to", "")))
                if not to.startswith("net/minecraft/"):
                    pairs.append((where, to))
    return pairs


def check_descriptor(descriptor: dict, spec: dict, expected_id: str) -> list[str]:
    errors: list[str] = []
    extra = set(descriptor) - DESCRIPTOR_KEYS
    if extra:
        errors.append(f"descriptor: unknown field(s) {', '.join(sorted(extra))}")
    if descriptor.get("schema_version") != 1:
        errors.append("descriptor: schema_version must be 1")
    if descriptor.get("id") != expected_id:
        errors.append(f"descriptor: id must be {expected_id} (the directory name with - as _)")
    if descriptor.get("environment", "*") not in ("*", "server"):
        errors.append("descriptor: only server behaviour can be judged; environment must be * or server")
    wanted = {str(t.get("mod_id")): t for t in spec.get("targets", []) if isinstance(t, dict)}
    targets = descriptor.get("targets")
    if not isinstance(targets, list) or not targets:
        return errors + ["descriptor: targets must be a non-empty list"]
    declared = []
    for target in targets:
        if not isinstance(target, dict) or set(target) != {"mod_id", "loader", "version_range"}:
            errors.append("descriptor: each target needs exactly mod_id, loader and version_range")
            continue
        declared.append(str(target["mod_id"]))
        want = wanted.get(str(target["mod_id"]))
        if want is None:
            errors.append(f"descriptor: target {target['mod_id']} is not in {SPEC_FILE}")
            continue
        if target["loader"] != want.get("loader"):
            errors.append(f"descriptor: {target['mod_id']}: loader must be {want.get('loader')}")
        pins = exact_pins(str(want.get("loader")), str(want.get("version")))
        if str(target["version_range"]) not in pins:
            errors.append(f"descriptor: {target['mod_id']}: version_range {target['version_range']!r} covers more than "
                          f"the tested file; use {' or '.join(sorted(pins))}")
    if sorted(declared) != sorted(wanted):
        errors.append(f"descriptor: targets must be exactly the targets of {SPEC_FILE}")
    rules = descriptor.get("rules", [])
    mixins = descriptor.get("mixins", [])
    entrypoints = descriptor.get("entrypoints", [])
    if not all(isinstance(v, list) for v in (rules, mixins, entrypoints)):
        return errors + ["descriptor: rules, mixins and entrypoints must be lists"]
    if not (rules or mixins or entrypoints):
        errors.append("descriptor: the adapter does nothing")
    if len(rules) > MAX_RULES:
        errors.append(f"descriptor: more than {MAX_RULES} rules; a fix this wide belongs in a general rule (D30)")
    for index, rule in enumerate(rules):
        errors += _check_rule(rule, index)
    for value in mixins + entrypoints:
        if not isinstance(value, str):
            errors.append("descriptor: mixins and entrypoints must be strings")
    return errors


def _package_allowed(package: str, aid: str) -> bool:
    if not re.search(rf"(^|\.)compat\.{re.escape(aid)}(\.|$)", package):
        return False
    if package.startswith("io.github.lijiahua1024.rotcennoc.compat."):
        return True
    return not package.startswith(RESERVED_PACKAGES)


def source_classes(adir: Path, aid: str) -> tuple[set[str], list[str]]:
    """Fully qualified names of the adapter's top-level classes, with layout errors."""
    errors: list[str] = []
    names: set[str] = set()
    root = adir / "src/main/java"
    for path in sorted(root.rglob("*.java")) if root.is_dir() else []:
        relative = path.relative_to(root)
        match = PACKAGE_RE.search(path.read_text(encoding="utf-8", errors="replace"))
        package = match.group(1) if match else ""
        if package.replace(".", "/") != relative.parent.as_posix():
            errors.append(f"{relative}: package does not match the directory")
        elif not _package_allowed(package, aid):
            errors.append(f"{relative}: package must contain compat.{aid} and stay outside reserved namespaces")
        names.add(f"{package}.{path.stem}")
    return names, errors


def check_code(adir: Path, descriptor: dict, aid: str) -> list[str]:
    """Mixin configs and entry points against the sources."""
    classes, errors = source_classes(adir, aid)
    resources = adir / "src/main/resources"
    listed = [m for m in descriptor.get("mixins", []) if isinstance(m, str)]
    present = sorted(p.name for p in resources.glob("*.mixins.json")) if resources.is_dir() else []
    for name in present:
        if name not in listed:
            errors.append(f"{name}: not listed in the descriptor")
    for name in listed:
        if name not in present:
            errors.append(f"descriptor: mixin config {name} does not exist")
            continue
        if not name.startswith(aid):
            errors.append(f"descriptor: mixin config {name} must be named after the adapter ({aid}*.mixins.json)")
        errors += _check_mixin_config(resources / name, classes, aid)
    for entry in descriptor.get("entrypoints", []):
        if entry not in classes:
            errors.append(f"descriptor: entrypoint {entry} has no source file")
    if classes and not (descriptor.get("mixins") or descriptor.get("entrypoints")):
        errors.append("sources without an entrypoint or mixin config are never loaded")
    return errors


def _check_mixin_config(path: Path, classes: set[str], aid: str) -> list[str]:
    errors: list[str] = []
    config = _load(path, errors)
    if config is None:
        return errors
    extra = set(config) - MIXIN_CONFIG_KEYS
    if extra:
        errors.append(f"{path.name}: field(s) not allowed: {', '.join(sorted(extra))}")
    if config.get("required") is not True:
        errors.append(f"{path.name}: required must be true")
    injectors = config.get("injectors")
    if not isinstance(injectors, dict) or not isinstance(injectors.get("defaultRequire"), int) \
            or injectors["defaultRequire"] < 1:
        errors.append(f"{path.name}: injectors.defaultRequire must be at least 1")
    package = config.get("package")
    if not isinstance(package, str) or not _package_allowed(package, aid):
        return errors + [f"{path.name}: package must be inside the adapter's own packages"]
    for key in ("mixins", "client", "server"):
        for name in config.get(key, []):
            if f"{package}.{name}" not in classes:
                errors.append(f"{path.name}: mixin {name} has no source file")
    return errors


def check_format(adir: Path, name: str) -> tuple[list[str], dict]:
    """Returns (errors, {spec, descriptor, script, scripts})."""
    errors: list[str] = []
    spec = _load(adir / SPEC_FILE, errors)
    descriptor = _load(adir / DESCRIPTOR, errors)
    script = _load(adir / SCRIPT_FILE, errors)
    scripts: dict[str, dict] = {}
    if script is not None:
        scripts[SCRIPT_FILE] = script
    scripts_dir = adir / "scripts"
    if scripts_dir.is_dir():
        for extra_path in sorted(scripts_dir.glob("*.json")):
            rel = f"scripts/{extra_path.name}"
            loaded = _load(extra_path, errors)
            if loaded is not None:
                scripts[rel] = loaded
    if errors:
        return errors, {}
    aid = adapter_id(name)
    errors += check_spec(spec)
    if not errors:
        errors += check_descriptor(descriptor, spec, aid)
    if not errors:
        errors += check_code(adir, descriptor, aid)
    for rel, sdoc in scripts.items():
        errors += check_script(sdoc, label=rel)
    return errors, {"spec": spec, "descriptor": descriptor, "script": script, "scripts": scripts}
