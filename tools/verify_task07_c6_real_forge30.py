"""Task 07 Criterion 6 verifier:
Selects the top 30 most-downloaded genuine Forge 1.20.1 mods from Modrinth STRICTLY obeying D22:
  - Compute SHA-256 of Modrinth project_id.
  - If hex digest[0] in '0123' -> HOLDOUT group: SKIP IMMEDIATELY without querying versions,
    downloading, testing, or inspecting source.
  - Only public-group ('4'-'f') projects are eligible for the 30-mod list.
  - Dual Fabric+Forge jars (containing fabric.mod.json) are skipped because they load as Fabric
    mods per Requirement 1; only genuine Forge mod jars (META-INF/mods.toml, no fabric.mod.json)
    are selected.
  - Required Forge 1.20.1 dependencies are resolved recursively. Per D22, if a public mod requires
    a holdout dependency, it may be installed solely as a runtime dependency and is flagged
    (is_holdout_dep=True) so we never inspect or troubleshoot it.

Each selected mod (+ its dependencies) is launched individually on BOTH Real Forge 47.4.32 and
Fabric+Artynis using the symmetric ForgeWorldEnterDriver mod to enter a world and tick 40 ticks.
Failures are classified by root cause with counts (Criterion 6 has no pass-rate requirement).

Supports sharded execution on GitHub Actions:
  --select-only [--manifest <path>]
  --shard <i>/<n> [--manifest <path>] [--out <shard.json>]
  --merge-dir <dir> --expected-shards <n> [--out <merged.json>]
"""

from __future__ import annotations

import argparse
import hashlib
import json
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import zipfile
from collections import Counter
from pathlib import Path

from env_utils import (
    default_low_priority,
    default_max_threads,
    parse_shard,
    require_explicit_local_full,
    select_shard_items,
)
from verify_task07_c1_c2_c4 import (
    MODLOAD_LIBS,
    ensure_testmods_built,
    launch_fabric_client,
    launch_fabric_server,
    launch_real_forge_client,
    launch_real_forge_server,
)

ROOT = Path(__file__).resolve().parent.parent
CACHE = ROOT / ".cache"
OUT_ANALYSIS = CACHE / "analysis"
OUT_LOGS = CACHE / "logs" / "task07-c6"
FORGE30_DIR = CACHE / "forge30-mods"
DEFAULT_MANIFEST = CACHE / "forge30_manifest.json"
OUT_JSON = OUT_ANALYSIS / "task07_c6_real_forge30.json"
SHARDS_DEFAULT_DIR = OUT_ANALYSIS / "task07-c6-shards"
WORLD_DRIVER_JAR = MODLOAD_LIBS / "forge-world-enter-driver-0.1.0.jar"

USER_AGENT = "artynis-rotcennoc-tools/0.1 (Task07-C6-D22)"
HOLDOUT_PREFIXES = set("0123")

# Built-in or non-Forge project IDs / slugs to skip when resolving Modrinth dependencies
SKIP_DEP_SLUGS = {"fabric-api", "qsl", "quilted-fabric-api", "forge", "minecraft"}

MIXIN_FAILURE_RE = re.compile(r"MIXIN_FAILURE\s+category=([A-Z_]+)\s+(.*)")
EXCEPTION_LINE_RE = re.compile(
    r"(?:Caused by:\s*)?([a-zA-Z0-9_$.]+(?:Exception|Error|Throwable))(?::\s*(.*))?$"
)


def is_d22_holdout(project_id: str) -> bool:
    digest = hashlib.sha256(project_id.encode("utf-8")).hexdigest()
    return digest[0] in HOLDOUT_PREFIXES


def d22_sha256_prefix(project_id: str) -> str:
    return hashlib.sha256(project_id.encode("utf-8")).hexdigest()[:8]


def fetch_json(url: str, retries: int = 4) -> object:
    req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    for attempt in range(retries):
        try:
            with urllib.request.urlopen(req, timeout=30) as resp:
                return json.loads(resp.read().decode("utf-8"))
        except urllib.error.HTTPError as exc:
            if exc.code == 429 and attempt < retries - 1:
                time.sleep(2.5 * (attempt + 1))
                continue
            if exc.code >= 500 and attempt < retries - 1:
                time.sleep(2.0 * (attempt + 1))
                continue
            raise
        except (urllib.error.URLError, TimeoutError):
            if attempt == retries - 1:
                raise
            time.sleep(2.0 * (attempt + 1))
    raise RuntimeError(f"Failed GET {url}")


def download_jar(url: str, dest: Path, retries: int = 4) -> Path:
    if dest.is_file() and dest.stat().st_size > 0:
        return dest
    dest.parent.mkdir(parents=True, exist_ok=True)
    req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    for attempt in range(retries):
        try:
            with urllib.request.urlopen(req, timeout=90) as resp:
                data = resp.read()
            tmp = dest.with_suffix(dest.suffix + ".part")
            tmp.write_bytes(data)
            tmp.replace(dest)
            return dest
        except (urllib.error.URLError, TimeoutError):
            if attempt == retries - 1:
                raise
            time.sleep(2.0 * (attempt + 1))
    raise RuntimeError(f"Failed download {url}")


def inspect_jar_metadata(jar_path: Path) -> dict:
    has_fabric = False
    has_mods_toml = False
    client_side_only = False
    has_mixin_config = False
    has_at = False
    has_coremods = False
    has_jarjar = False
    mod_ids: list[str] = []

    with zipfile.ZipFile(jar_path, "r") as zf:
        names = set(zf.namelist())
        has_fabric = "fabric.mod.json" in names
        has_mods_toml = "META-INF/mods.toml" in names
        has_at = "META-INF/accesstransformer.cfg" in names
        has_coremods = "META-INF/coremods.json" in names
        has_jarjar = "META-INF/jarjar/metadata.json" in names
        if "META-INF/MANIFEST.MF" in names:
            mf = zf.read("META-INF/MANIFEST.MF").decode("utf-8", errors="replace")
            if "MixinConfigs:" in mf:
                has_mixin_config = True
        if has_mods_toml:
            toml_text = zf.read("META-INF/mods.toml").decode("utf-8", errors="replace")
            if re.search(r"^\s*clientSideOnly\s*=\s*true\b", toml_text, re.MULTILINE):
                client_side_only = True
            for m in re.finditer(r'^\s*modId\s*=\s*"([^"]+)"', toml_text, re.MULTILINE):
                mid = m.group(1).strip()
                if mid not in ("forge", "minecraft") and mid not in mod_ids:
                    mod_ids.append(mid)

    return {
        "has_fabric_mod_json": has_fabric,
        "has_mods_toml": has_mods_toml,
        "client_side_only": client_side_only,
        "has_mixin_config": has_mixin_config,
        "has_at": has_at,
        "has_coremods": has_coremods,
        "has_jarjar": has_jarjar,
        "mod_ids": mod_ids,
    }


def pick_forge_1201_version(project_id: str, version_id: str | None = None) -> dict | None:
    if version_id:
        try:
            ver = fetch_json(f"https://api.modrinth.com/v2/version/{version_id}")
            if isinstance(ver, dict) and "forge" in ver.get("loaders", []) and "1.20.1" in ver.get("game_versions", []):
                return ver
        except Exception:
            pass
    params = urllib.parse.urlencode({
        "loaders": json.dumps(["forge"]),
        "game_versions": json.dumps(["1.20.1"]),
    })
    versions = fetch_json(f"https://api.modrinth.com/v2/project/{project_id}/version?{params}")
    if not isinstance(versions, list) or not versions:
        return None
    for vtype in ("release", "beta", "alpha"):
        for v in versions:
            if v.get("version_type") == vtype:
                return v
    return versions[0]


def pick_primary_jar(version_obj: dict) -> dict | None:
    files = version_obj.get("files", [])
    for f in files:
        if f.get("primary") and str(f.get("filename", "")).endswith(".jar"):
            return f
    for f in files:
        if str(f.get("filename", "")).endswith(".jar"):
            return f
    return None


def resolve_required_deps(
    root_project_id: str,
    root_version: dict,
    project_cache: dict[str, dict],
) -> tuple[list[dict], list[str]]:
    """Recursively resolves required Forge 1.20.1 dependencies from Modrinth metadata.
    Per D22, holdout dependencies are permitted ONLY as runtime dependencies and marked
    with is_holdout_dep=True (we never inspect their contents beyond installing the jar).
    """
    resolved: list[dict] = []
    errors: list[str] = []
    seen: set[str] = {root_project_id}
    queue: list[tuple[str | None, str | None]] = []

    for dep in root_version.get("dependencies", []):
        if dep.get("dependency_type") == "required":
            queue.append((dep.get("project_id"), dep.get("version_id")))

    while queue:
        dep_pid, dep_vid = queue.pop(0)
        if not dep_pid and dep_vid:
            try:
                v_obj = fetch_json(f"https://api.modrinth.com/v2/version/{dep_vid}")
                dep_pid = v_obj.get("project_id")
            except Exception as exc:
                errors.append(f"failed resolving version {dep_vid}: {exc}")
                continue
        if not dep_pid or dep_pid in seen:
            continue
        seen.add(dep_pid)

        proj = project_cache.get(dep_pid)
        if proj is None:
            try:
                proj = fetch_json(f"https://api.modrinth.com/v2/project/{dep_pid}")
                project_cache[dep_pid] = proj
            except Exception as exc:
                errors.append(f"failed fetching dep project {dep_pid}: {exc}")
                continue

        slug = proj.get("slug", dep_pid)
        if slug in SKIP_DEP_SLUGS:
            continue

        ver = pick_forge_1201_version(dep_pid, dep_vid)
        if ver is None:
            errors.append(f"no Forge 1.20.1 version for required dep {slug} ({dep_pid})")
            continue
        jar_file = pick_primary_jar(ver)
        if jar_file is None:
            errors.append(f"no jar file for required dep {slug} ({dep_pid})")
            continue

        is_holdout = is_d22_holdout(dep_pid)
        local_name = f"dep_{dep_pid}_{jar_file['filename']}"
        local_path = download_jar(jar_file["url"], FORGE30_DIR / local_name)
        resolved.append({
            "project_id": dep_pid,
            "slug": slug,
            "version_id": ver["id"],
            "version_number": ver.get("version_number", ""),
            "filename": jar_file["filename"],
            "local_filename": local_name,
            "download_url": jar_file["url"],
            "is_holdout_dep": is_holdout,
            "d22_sha256_prefix": d22_sha256_prefix(dep_pid),
        })
        for sub_dep in ver.get("dependencies", []):
            if sub_dep.get("dependency_type") == "required":
                queue.append((sub_dep.get("project_id"), sub_dep.get("version_id")))

    return resolved, errors


def select_top30_forge_mods(target_count: int = 30, manifest_path: Path = DEFAULT_MANIFEST) -> dict:
    FORGE30_DIR.mkdir(parents=True, exist_ok=True)
    selected: list[dict] = []
    project_cache: dict[str, dict] = {}
    skipped_holdout_count = 0
    skipped_dual_loader: list[dict] = []
    skipped_non_forge_jar: list[dict] = []
    skipped_unresolvable_dep: list[dict] = []
    seen_pids: set[str] = set()

    offset = 0
    page_size = 100
    max_scan = 400

    print(f"[c6] Selecting top {target_count} public-group Forge 1.20.1 mods from Modrinth (strict D22)...", flush=True)
    while len(selected) < target_count and offset < max_scan:
        params = urllib.parse.urlencode({
            "facets": json.dumps([["categories:forge"], ["versions:1.20.1"], ["project_type:mod"]]),
            "index": "downloads",
            "limit": page_size,
            "offset": offset,
        })
        data = fetch_json(f"https://api.modrinth.com/v2/search?{params}")
        hits = data.get("hits", [])
        if not hits:
            break
        offset += len(hits)

        for hit in hits:
            if len(selected) >= target_count:
                break
            pid = hit["project_id"]
            if pid in seen_pids:
                continue
            seen_pids.add(pid)

            # STRICT D22 GATE: skip holdout projects IMMEDIATELY without querying versions or downloading
            if is_d22_holdout(pid):
                skipped_holdout_count += 1
                continue

            slug = hit["slug"]
            ver = pick_forge_1201_version(pid)
            if ver is None:
                skipped_non_forge_jar.append({"project_id": pid, "slug": slug, "reason": "no forge 1.20.1 version"})
                continue
            jar_file = pick_primary_jar(ver)
            if jar_file is None:
                skipped_non_forge_jar.append({"project_id": pid, "slug": slug, "reason": "no primary jar"})
                continue

            local_name = f"mod_{pid}_{jar_file['filename']}"
            local_path = download_jar(jar_file["url"], FORGE30_DIR / local_name)
            meta = inspect_jar_metadata(local_path)

            if meta["has_fabric_mod_json"]:
                skipped_dual_loader.append({"project_id": pid, "slug": slug, "filename": jar_file["filename"]})
                continue
            if not meta["has_mods_toml"]:
                skipped_non_forge_jar.append({"project_id": pid, "slug": slug, "reason": "no META-INF/mods.toml"})
                continue

            deps, dep_errs = resolve_required_deps(pid, ver, project_cache)
            if dep_errs:
                skipped_unresolvable_dep.append({"project_id": pid, "slug": slug, "errors": dep_errs})
                continue

            client_side = hit.get("client_side", "unknown")
            server_side = hit.get("server_side", "unknown")
            is_client_only = meta["client_side_only"] or (server_side == "unsupported")
            test_side = "client" if is_client_only else "server"

            entry = {
                "rank": len(selected) + 1,
                "project_id": pid,
                "slug": slug,
                "title": hit.get("title", slug),
                "downloads": hit.get("downloads", 0),
                "d22_group": "public",
                "d22_sha256_prefix": d22_sha256_prefix(pid),
                "client_side": client_side,
                "server_side": server_side,
                "test_side": test_side,
                "version_id": ver["id"],
                "version_number": ver.get("version_number", ""),
                "filename": jar_file["filename"],
                "local_filename": local_name,
                "download_url": jar_file["url"],
                "jar_meta": meta,
                "dependencies": deps,
            }
            selected.append(entry)
            print(
                f"  #{entry['rank']:2d} {slug:30s} dl={entry['downloads']:9d} side={test_side:6s} "
                f"deps={len(deps)} mixin={meta['has_mixin_config']} at={meta['has_at']} "
                f"cm={meta['has_coremods']} jij={meta['has_jarjar']} (d22={entry['d22_sha256_prefix']})",
                flush=True,
            )

    manifest = {
        "schema_version": 1,
        "d22_rule": "sha256(project_id)[0] in '0123' => holdout (skipped untouched); '4'-'f' => public",
        "selected_count": len(selected),
        "skipped_holdout_count": skipped_holdout_count,
        "skipped_dual_loader_count": len(skipped_dual_loader),
        "skipped_dual_loader": skipped_dual_loader,
        "skipped_non_forge_jar_count": len(skipped_non_forge_jar),
        "skipped_unresolvable_dep_count": len(skipped_unresolvable_dep),
        "skipped_unresolvable_dep": skipped_unresolvable_dep,
        "mods": selected,
    }
    manifest_path.parent.mkdir(parents=True, exist_ok=True)
    manifest_path.write_text(json.dumps(manifest, indent=2, ensure_ascii=False), encoding="utf-8")
    print(
        f"[c6] Selected {len(selected)} public Forge mods "
        f"(D22 holdout skipped={skipped_holdout_count}, dual-loader skipped={len(skipped_dual_loader)}, "
        f"unresolvable-dep skipped={len(skipped_unresolvable_dep)}) -> {manifest_path}",
        flush=True,
    )
    return manifest


def ensure_mod_jars_downloaded(entry: dict) -> list[Path]:
    jars: list[Path] = []
    main_jar = download_jar(entry["download_url"], FORGE30_DIR / entry["local_filename"])
    jars.append(main_jar)
    for dep in entry.get("dependencies", []):
        dep_jar = download_jar(dep["download_url"], FORGE30_DIR / dep["local_filename"])
        jars.append(dep_jar)
    return jars


def classify_failure(lines: list[str], timed_out: bool, driver: dict | None) -> tuple[str, str]:
    text = "\n".join(lines)
    detail = _extract_detail(lines, timed_out, driver)

    # 1. Explicit Mixin failure classification from ArtynisMixinErrorHandler
    m = MIXIN_FAILURE_RE.search(text)
    if m:
        if m.group(1) == "CONFLICT_METHOD":
            return "MIXIN_CONFLICT_METHOD", m.group(0)[:240]
        return "MIXIN_INJECTION_OTHER", m.group(0)[:240]
    if any(k in text for k in ("MixinApplyError", "InvalidInjectionException", "MixinTransformerError", "InvalidMixinException")):
        return "MIXIN_INJECTION_OTHER", detail

    # 2. Missing dependency / incompatible version / FML discovery
    if any(k in text for k in ("Missing or unsupported mandatory dependencies", "Missing mandatory dependencies", "requires ", "EarlyLoadingException")):
        if "Missing" in text or "mandatory dependencies" in text or "requires" in text:
            return "DEPENDENCY_OR_MOD_DISCOVERY", detail

    # 3. Java/ASM/Mixin remapping or bytecode verification failure
    if any(k in text for k in ("VerifyError", "ClassFormatError", "UnsupportedClassVersionError")):
        return "BYTECODE_VERIFY_ERROR", detail

    # 4. Missing class / method / field / access (remapping gap, missing AT, unpatched Forge API/MC hook, or ModLauncher internal API)
    if any(k in text for k in ("cpw.mods.modlauncher", "net.minecraftforge.fml.loading.FMLLoader", "net.minecraftforge.forgespi", "SecureJar", "ModuleLayer", "TransformingClassLoader")):
        if any(e in text for e in ("NoSuchMethodError", "NoSuchFieldError", "ClassNotFoundException", "NoClassDefFoundError", "NullPointerException", "ClassCastException", "IllegalStateException")):
            return "MODLAUNCHER_OR_FML_INTERNAL", detail

    if "NoSuchMethodError" in text or "AbstractMethodError" in text:
        return "MISSING_METHOD_OR_SIGNATURE", detail
    if "NoSuchFieldError" in text:
        return "MISSING_FIELD", detail
    if "IllegalAccessError" in text or "IllegalAccessException" in text:
        return "ACCESS_TRANSFORMER_OR_VISIBILITY", detail
    if "NoClassDefFoundError" in text or "ClassNotFoundException" in text:
        return "MISSING_CLASS_OR_DEP", detail
    if "IncompatibleClassChangeError" in text:
        return "INCOMPATIBLE_CLASS_CHANGE", detail

    # 5. Coremod / Nashorn / ASM transformer failure
    if "CoreMod" in text and ("Exception" in text or "Error" in text):
        return "COREMOD_FAILURE", detail

    # 6. FML mod construction / lifecycle / registry / config / event error
    if any(k in text for k in ("LoadingFailedException", "ModLoadingException", "Failed to create mod instance", "Mod loading error has occurred")):
        if "EventListenerHelper" in text or "EventBus" in text:
            return "EVENTBUS_ERROR", detail
        if "Registry" in text or "GameData" in text or "DeferredRegister" in text:
            return "REGISTRY_OR_LIFECYCLE_ERROR", detail
        return "MOD_INIT_EXCEPTION", detail

    # 7. World creation / datapack / tick crash
    if driver and (driver.get("server_started") or driver.get("client_entered_world")):
        return "WORLD_GEN_OR_TICK_CRASH", detail
    if timed_out:
        return "TIMEOUT", f"timed out (ticks={(driver or {}).get('server_ticks')}, screen={(driver or {}).get('last_screen_class')})"
    return "OTHER_RUNTIME_ERROR", detail


def _extract_detail(lines: list[str], timed_out: bool, driver: dict | None) -> str:
    if driver and driver.get("failure_reason"):
        return str(driver["failure_reason"])[:240]
    for ln in lines:
        if "MIXIN_FAILURE" in ln:
            return ln.strip()[:240]
    # Prefer deepest Caused by
    for ln in reversed(lines):
        s = ln.strip()
        if s.startswith("Caused by:"):
            return s[:240]
    for ln in reversed(lines):
        s = ln.strip()
        if EXCEPTION_LINE_RE.match(s):
            return s[:240]
    for ln in reversed(lines):
        if "/ERROR]:" in ln or "/FATAL]:" in ln:
            return ln.strip()[:240]
    if timed_out:
        return "process timed out"
    return "process exited without world-entry completion"


def run_mod_on_side(
    *,
    entry: dict,
    mod_jars: list[Path],
    platform: str,  # "real_forge" | "fabric_artynis"
    remapped_dir: Path,
    ticks: int,
    max_threads: int,
    timeout_s: int,
) -> dict:
    slug = entry["slug"]
    side = entry["test_side"]
    tag = f"c6_{entry['rank']:02d}_{slug}_{platform}_{side}"
    run_dir = CACHE / "task07-c6-runs" / tag
    out_json = OUT_ANALYSIS / "task07-c6-drivers" / f"{tag}.json"
    out_json.parent.mkdir(parents=True, exist_ok=True)
    if out_json.exists():
        out_json.unlink()

    all_forge_jars = [WORLD_DRIVER_JAR, *mod_jars]
    jvm_args = [
        f"-Dartynis.forgeworld.out={out_json}",
        f"-Dartynis.forgeworld.ticks={ticks}",
        f"-Dartynis.forgeworld.worldName=c6_{entry['rank']:02d}_world",
    ]

    if platform == "real_forge":
        if side == "server":
            rc, to, ms, lines, log_file = launch_real_forge_server(
                tag, run_dir, all_forge_jars, jvm_args, max_threads=max_threads, timeout_s=timeout_s,
            )
        else:
            rc, to, ms, lines, log_file = launch_real_forge_client(
                tag, run_dir, all_forge_jars, jvm_args, max_threads=max_threads, timeout_s=timeout_s,
            )
    else:
        if side == "server":
            rc, to, ms, lines, log_file = launch_fabric_server(
                tag, run_dir, all_forge_jars, jvm_args, remapped_dir=remapped_dir,
                max_threads=max_threads, timeout_s=timeout_s,
            )
        else:
            rc, to, ms, lines, log_file = launch_fabric_client(
                tag, run_dir, all_forge_jars, jvm_args, remapped_dir=remapped_dir,
                max_threads=max_threads, timeout_s=timeout_s,
            )

    # Clean up bulky run directory immediately after capturing logs to keep CI disk usage low
    if run_dir.exists():
        import shutil
        shutil.rmtree(run_dir, ignore_errors=True)

    driver = json.loads(out_json.read_text(encoding="utf-8")) if out_json.exists() else None
    loaded_ids = set((driver or {}).get("loaded_mod_ids", []))
    expected_ids = set(entry.get("jar_meta", {}).get("mod_ids", []))
    mod_present = (not expected_ids) or bool(expected_ids & loaded_ids)

    passed = (
        not to
        and rc == 0
        and driver is not None
        and bool(driver.get("passed"))
        and mod_present
    )

    fail_cat = ""
    fail_detail = ""
    if not passed:
        if driver and driver.get("passed") and not mod_present:
            fail_cat = "MOD_NOT_LOADED_IN_MODLIST"
            fail_detail = f"expected modId in {sorted(expected_ids)}, loaded={sorted(loaded_ids)}"
        else:
            fail_cat, fail_detail = classify_failure(lines, to, driver)

    print(
        f"[c6] #{entry['rank']:02d} {slug:26s} {platform:14s} {side:6s} "
        f"passed={str(passed):5s} exit={rc:3d} to={str(to):5s} {ms:6d}ms cat={fail_cat or '-'}",
        flush=True,
    )
    if not passed:
        print(f"     detail: {fail_detail}", flush=True)

    return {
        "platform": platform,
        "side": side,
        "passed": passed,
        "exit_code": rc,
        "timed_out": to,
        "elapsed_ms": ms,
        "mod_present_in_modlist": mod_present,
        "driver": driver,
        "failure_category": fail_cat,
        "failure_detail": fail_detail,
        "log_file": str(log_file),
    }


def evaluate_mod(entry: dict, remapped_dir: Path, ticks: int, max_threads: int, timeout_s: int) -> dict:
    jars = ensure_mod_jars_downloaded(entry)
    has_holdout_dep = any(d.get("is_holdout_dep") for d in entry.get("dependencies", []))

    rf = run_mod_on_side(
        entry=entry, mod_jars=jars, platform="real_forge",
        remapped_dir=remapped_dir, ticks=ticks, max_threads=max_threads, timeout_s=timeout_s,
    )
    fa = run_mod_on_side(
        entry=entry, mod_jars=jars, platform="fabric_artynis",
        remapped_dir=remapped_dir, ticks=ticks, max_threads=max_threads, timeout_s=timeout_s,
    )

    if rf["passed"] and fa["passed"]:
        outcome = "BOTH_PASSED"
    elif rf["passed"] and not fa["passed"]:
        outcome = "ARTYNIS_FAILED"
    elif not rf["passed"] and not fa["passed"]:
        outcome = "BOTH_FAILED"
    else:
        outcome = "REAL_FORGE_FAILED_ARTYNIS_PASSED"

    return {
        "rank": entry["rank"],
        "project_id": entry["project_id"],
        "slug": entry["slug"],
        "title": entry["title"],
        "downloads": entry["downloads"],
        "d22_group": entry["d22_group"],
        "d22_sha256_prefix": entry["d22_sha256_prefix"],
        "test_side": entry["test_side"],
        "dependency_slugs": [d["slug"] for d in entry.get("dependencies", [])],
        "has_holdout_dep": has_holdout_dep,
        "jar_meta": entry["jar_meta"],
        "outcome": outcome,
        "artynis_failure_category": fa["failure_category"] if not fa["passed"] else "",
        "artynis_failure_detail": fa["failure_detail"] if not fa["passed"] else "",
        "real_forge": rf,
        "fabric_artynis": fa,
    }


def summarize_mod_results(mod_results: list[dict], manifest_meta: dict) -> dict:
    outcome_counts = Counter(r["outcome"] for r in mod_results)
    artynis_only_cats = Counter(
        r["artynis_failure_category"] or "OTHER"
        for r in mod_results
        if r["outcome"] == "ARTYNIS_FAILED"
    )
    all_artynis_fail_cats = Counter(
        r["artynis_failure_category"] or "OTHER"
        for r in mod_results
        if not r["fabric_artynis"]["passed"]
    )
    rf_fail_cats = Counter(
        r["real_forge"]["failure_category"] or "OTHER"
        for r in mod_results
        if not r["real_forge"]["passed"]
    )

    return {
        "schema_version": 1,
        "d22_summary": {
            "selected_count": manifest_meta.get("selected_count", len(mod_results)),
            "skipped_holdout_count": manifest_meta.get("skipped_holdout_count"),
            "skipped_dual_loader_count": manifest_meta.get("skipped_dual_loader_count"),
            "skipped_unresolvable_dep_count": manifest_meta.get("skipped_unresolvable_dep_count"),
        },
        "summary": {
            "total_evaluated": len(mod_results),
            "both_passed": outcome_counts.get("BOTH_PASSED", 0),
            "artynis_failed_where_forge_passed": outcome_counts.get("ARTYNIS_FAILED", 0),
            "both_failed": outcome_counts.get("BOTH_FAILED", 0),
            "real_forge_failed_artynis_passed": outcome_counts.get("REAL_FORGE_FAILED_ARTYNIS_PASSED", 0),
            "artynis_failure_categories_where_forge_passed": dict(artynis_only_cats.most_common()),
            "all_artynis_failure_categories": dict(all_artynis_fail_cats.most_common()),
            "real_forge_failure_categories": dict(rf_fail_cats.most_common()),
        },
        "mods": mod_results,
    }


def merge_shards(merge_dir: Path, expected_shards: int, out_path: Path) -> dict:
    errors: list[str] = []
    merged: list[dict] = []
    seen_ranks: set[int] = set()
    manifest_meta: dict = {}
    found = 0

    for idx in range(1, expected_shards + 1):
        sf = merge_dir / f"shard-{idx}-of-{expected_shards}.json"
        if not sf.exists():
            errors.append(f"Missing shard file: {sf.name}")
            continue
        payload = json.loads(sf.read_text(encoding="utf-8"))
        if payload.get("shard_index") != idx or payload.get("shard_total") != expected_shards:
            errors.append(f"Shard metadata mismatch in {sf.name}")
            continue
        found += 1
        if not manifest_meta and isinstance(payload.get("d22_summary"), dict):
            manifest_meta = payload["d22_summary"]
        for m in payload.get("mods", []):
            r = int(m["rank"])
            if r in seen_ranks:
                errors.append(f"Duplicate mod rank {r}")
                continue
            seen_ranks.add(r)
            merged.append(m)

    merged.sort(key=lambda x: x["rank"])
    out = summarize_mod_results(merged, manifest_meta)
    if found != expected_shards:
        errors.append(f"Only found {found}/{expected_shards} shards")
    if len(merged) < 30:
        errors.append(f"Expected 30 evaluated mods, got {len(merged)}")
    out["merge"] = {
        "expected_shards": expected_shards,
        "found_shards": found,
        "passed": len(errors) == 0,
        "errors": errors,
    }
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(json.dumps(out, indent=2, ensure_ascii=False), encoding="utf-8")

    s = out["summary"]
    print("\n================ TASK 07 C6 REAL FORGE 30-MOD SUMMARY ================")
    print(f"  Evaluated: {s['total_evaluated']} (D22 holdout skipped: {out['d22_summary'].get('skipped_holdout_count')})")
    print(f"  BOTH_PASSED:                       {s['both_passed']}")
    print(f"  ARTYNIS_FAILED (Forge passed):     {s['artynis_failed_where_forge_passed']}")
    print(f"  BOTH_FAILED:                       {s['both_failed']}")
    print(f"  REAL_FORGE_FAILED_ARTYNIS_PASSED:  {s['real_forge_failed_artynis_passed']}")
    print(f"  Artynis failure categories (Forge passed): {s['artynis_failure_categories_where_forge_passed']}")
    print(f"  All Artynis failure categories:            {s['all_artynis_failure_categories']}")
    print(f"  Report written -> {out_path}")
    return out


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--select-only", action="store_true", help="Only query Modrinth (strict D22) and write manifest JSON")
    parser.add_argument("--count", type=int, default=30)
    parser.add_argument("--manifest", default=str(DEFAULT_MANIFEST))
    parser.add_argument("--shard", default="", help="1-based shard, e.g. 1/6")
    parser.add_argument("--merge-dir", default="")
    parser.add_argument("--expected-shards", type=int, default=0)
    parser.add_argument("--ticks", type=int, default=40)
    parser.add_argument("--timeout", type=int, default=240)
    parser.add_argument("--skip-build", action="store_true")
    parser.add_argument("--out", default="")
    parser.add_argument("--max-threads", type=int, default=default_max_threads())
    parser.add_argument("--low-priority", action=argparse.BooleanOptionalAction, default=default_low_priority())
    parser.add_argument("--allow-local-full", action="store_true")
    args = parser.parse_args()

    if args.merge_dir:
        if args.expected_shards < 1:
            raise SystemExit("--merge-dir requires --expected-shards >= 1")
        out_path = Path(args.out) if args.out else OUT_JSON
        merged = merge_shards(Path(args.merge_dir), args.expected_shards, out_path)
        sys.exit(0 if merged["merge"]["passed"] else 1)

    manifest_path = Path(args.manifest)
    if args.select_only:
        select_top30_forge_mods(args.count, manifest_path)
        return

    shard = parse_shard(args.shard)
    if shard is None:
        require_explicit_local_full(
            args.allow_local_full,
            "tools/verify_task07_c6_real_forge30.py (30 real Forge mods x 2 platforms)",
            hint="Use --shard 1/6 or run via GitHub Actions.",
        )

    if not args.skip_build:
        ensure_testmods_built(args.low_priority)
    if not WORLD_DRIVER_JAR.is_file():
        raise FileNotFoundError(f"Missing ForgeWorldEnterDriver jar: {WORLD_DRIVER_JAR}")

    if manifest_path.is_file():
        manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    else:
        manifest = select_top30_forge_mods(args.count, manifest_path)

    all_mods = manifest["mods"]
    selected = select_shard_items(all_mods, shard[0], shard[1]) if shard is not None else all_mods
    remapped_dir = CACHE / "task07-c6-remapped"

    print(
        f"=== TASK 07 CRITERION 6: Real Forge 30-Mod Survey "
        f"({len(selected)}/{len(all_mods)} mods, ticks={args.ticks}) ===",
        flush=True,
    )
    results = [
        evaluate_mod(entry, remapped_dir, args.ticks, args.max_threads, args.timeout)
        for entry in selected
    ]
    out = summarize_mod_results(results, manifest)

    if shard is not None:
        payload = {
            "schema_version": 1,
            "shard_index": shard[0],
            "shard_total": shard[1],
            **out,
        }
        out_path = Path(args.out) if args.out else (SHARDS_DEFAULT_DIR / f"shard-{shard[0]}-of-{shard[1]}.json")
        out_path.parent.mkdir(parents=True, exist_ok=True)
        out_path.write_text(json.dumps(payload, indent=2, ensure_ascii=False), encoding="utf-8")
        print(f"[c6] Shard {shard[0]}/{shard[1]} written -> {out_path}", flush=True)
        return

    out_path = Path(args.out) if args.out else OUT_JSON
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(json.dumps(out, indent=2, ensure_ascii=False), encoding="utf-8")
    print(f"[c6] Report written -> {out_path}", flush=True)


if __name__ == "__main__":
    main()
