"""Task 15 Item 4 / Criterion 3 experimental audit and runtime execution verifier
for the 77 non-Fabric-API active conflict methods in patches/conflicts.json.

Without permanently modifying patches/conflicts.json or patches/manifest.json in git:
  1. Phase A (Shard 1): Individually probes the 9 structural boot / Fabric-API-coupled
     methods (8 clusters) with temporary manifest/conflicts overrides via Task10AuditLauncher
     to capture live empirical failure/coupling evidence.
  2. Phase B (Shards 1..4): Removes all remaining 68 non-Fabric-API conflict methods
     simultaneously in temporary (manifest_exp68.json, conflicts_exp68.json), flipping
     coupled changed_fields on RangedBowAttackGoal and PotionBrewing$Mix to 'replace':
       - Runs Task10StaticClassifier across all 26 conflicting Top-100 Fabric mods.
       - Runs symmetric per-mod Task 10 runtime Mixin audits (pure-Fabric baseline vs
         Fabric + Artynis with adapt=true, fallback=true).
       - Boots the 26 mods into 200-tick worlds (Xvfb+Mesa singleplayer client + dedicated
         server, with automatic solo fallback if a multi-mod batch crashes) instrumented
         with BOTH ArtynisAdaptRuntime (-Dartynis.adapt.traceOut) and Task15MethodExecAgent
         (-javaagent) to record exact runtime execution counts of every target method and
         every @MixinMerged handler wired into those target methods.
  3. Merge (--merge-dir): Aggregates all 4 shards and classifies every single one of the
     77 methods into '可以移出名单' (requires runtime execution evidence > 0), '需要手写',
     or '还看不出来'.
"""

from __future__ import annotations

import argparse
import copy
import json
import os
import shutil
import subprocess
import sys
import threading
import time
import zipfile
from collections import Counter, defaultdict
from pathlib import Path

from env_utils import (
    default_low_priority,
    default_max_threads,
    java17_exe,
    javac17_exe,
    jvm_thread_limit_args,
    parse_shard,
    select_shard_items,
)
from run_task10_audit import (
    BUILD_AGENT,
    BUILD_LAUNCHER,
    BUILD_STATIC,
    JAVA_DIR,
    collect_fabric_api_ids,
    compile_task10_audit_harness,
    extract_mod_outcomes_from_pair,
    get_static_classifier_classpath,
    is_baseline_unhealthy,
    jar_has_server_only_mixins,
)
from run_top100_audit import (
    FORCED_SEPARATIONS,
    TOP100_LOCK,
    collect_mod_ids_from_jar,
    download_file,
    ensure_external_deps,
)
from verify_bytecode import build_fabric_client_classpath
from verify_fabric_api import (
    CACHE,
    FABRIC_API_JAR,
    KERNEL_JAR,
    PATCHES_JAR,
    ROOT,
    get_fabric_classpath,
)
from verify_world_run import build_driver_jar

CONFLICTS_SRC = ROOT / "patches" / "conflicts.json"
MANIFEST_SRC = ROOT / "patches" / "manifest.json"

OUT_BASE = CACHE / "analysis" / "task15" / "conflicts77"
LOGS_BASE = CACHE / "logs" / "task15-conflicts77"
BUILD_T15_BOOT = CACHE / "tools-build" / "task15-exec-boot"
BUILD_T15_AGENT = CACHE / "tools-build" / "task15-exec-agent"

# Task 13's 7 reach-distance methods (must not overlap with our 77 methods)
TASK13_REACH_METHODS: set[str] = {
    "net/minecraft/class_757#method_3190(F)V",
    "net/minecraft/class_3244#method_12046(Lnet/minecraft/class_2885;)V",
    "net/minecraft/class_3244#method_12062(Lnet/minecraft/class_2824;)V",
    "net/minecraft/class_3225#method_14263(Lnet/minecraft/class_2338;Lnet/minecraft/class_2846$class_2847;Lnet/minecraft/class_2350;II)V",
    "net/minecraft/class_636#method_2904()F",
    "net/minecraft/class_1263#method_43366(Lnet/minecraft/class_2586;Lnet/minecraft/class_1657;I)Z",
    "net/minecraft/class_1792#method_7872(Lnet/minecraft/class_1937;Lnet/minecraft/class_1657;Lnet/minecraft/class_3959$class_242;)Lnet/minecraft/class_3965;",
}

# 9 structural boot / Fabric-API-coupled methods probed individually in Phase A
PHASE_A_CLUSTERS: list[dict] = [
    {
        "cluster_id": "window_init",
        "methods": [
            "net/minecraft/class_1041#<init>(Lnet/minecraft/class_3678;Lnet/minecraft/class_323;Lnet/minecraft/class_543;Ljava/lang/String;Ljava/lang/String;)V",
        ],
        "side": "client",
        "slugs": ["sodium", "iris"],
        "structural_role": "D8 Window.<init> hand-written WindowMixin + GLFW.glfwCreateWindow target required by Sodium/Iris",
    },
    {
        "cluster_id": "client_brand",
        "methods": [
            "net/minecraft/client/ClientBrandRetriever#getClientModName()Ljava/lang/String;",
        ],
        "side": "client",
        "slugs": [],
        "structural_role": "Fabric Loader BrandingPatch hook; Forge @DontObfuscate replacement overwrites client brand 'fabric' with 'forge'",
    },
    {
        "cluster_id": "minecraft_init",
        "methods": [
            "net/minecraft/class_310#<init>(Lnet/minecraft/class_542;)V",
        ],
        "side": "client",
        "slugs": ["owo-lib"],
        "structural_role": "D16 entrypoint patched by Fabric Loader EntrypointPatch (Hooks.startClient) and hand-written MinecraftMixin",
    },
    {
        "cluster_id": "server_main",
        "methods": [
            "net/minecraft/server/Main#main([Ljava/lang/String;)V",
        ],
        "side": "server",
        "slugs": ["owo-lib"],
        "structural_role": "D16 entrypoint patched by Fabric Loader EntrypointPatch (Hooks.startServer) and hand-written MainMixin",
    },
    {
        "cluster_id": "server_brand",
        "methods": [
            "net/minecraft/server/MinecraftServer#getServerModName()Ljava/lang/String;",
        ],
        "side": "server",
        "slugs": [],
        "structural_role": "Fabric Loader BrandingPatch hook; Forge @DontObfuscate replacement overwrites server brand 'fabric' with 'forge'",
    },
    {
        "cluster_id": "shader_anon_val",
        "methods": [
            "net/minecraft/class_5944$1#<init>(Ljava/lang/String;Lnet/minecraft/class_5912;)V",
        ],
        "side": "client",
        "slugs": [],
        "structural_role": "Anonymous inner constructor coupled to Fabric-API-conflicting ShaderInstance#<init> synthetic val$ capture signature",
    },
    {
        "cluster_id": "tagfile_codec_lambda",
        "methods": [
            "net/minecraft/class_7475#method_43950(Lcom/mojang/serialization/codecs/RecordCodecBuilder$Instance;)Lcom/mojang/datafixers/kinds/App;",
        ],
        "side": "client",
        "slugs": [],
        "structural_role": "Synthetic CODEC lambda coupled to Fabric-API-conflicting TagFile#<init> and hand-written TagFileConflictMixin",
    },
    {
        "cluster_id": "furnace_canburn_burn",
        "methods": [
            "net/minecraft/class_2609#method_11192(Lnet/minecraft/class_5455;Lnet/minecraft/class_1860;Lnet/minecraft/class_2371;I)Z",
            "net/minecraft/class_2609#method_11203(Lnet/minecraft/class_5455;Lnet/minecraft/class_1860;Lnet/minecraft/class_2371;I)Z",
        ],
        "side": "client",
        "slugs": [],
        "structural_role": "Static->instance modifier coupling against Fabric-API-conflicting AbstractFurnaceBlockEntity#serverTick and AbstractFurnaceConflictMixin",
    },
    {
        "cluster_id": "blocks_clinit",
        "methods": [
            "net/minecraft/class_2246#<clinit>()V",
        ],
        "side": "client",
        "slugs": ["modernfix"],
        "reason_prefix": "单独探测确认启动或运行时崩溃",
        "structural_role": "Replacing Blocks.<clinit> crashes Bootstrap (SeaPickleBlock pickles property on Block{minecraft:air}) when un-reverted, and triggers PRE_MIXIN fallback under modernfix",
    },
    {
        "cluster_id": "entity_fluid_pushing",
        "methods": [
            "net/minecraft/class_1297#method_5692(Lnet/minecraft/class_6862;D)Z",
        ],
        "side": "client",
        "slugs": ["lithium"],
        "reason_prefix": "单独探测确认启动或运行时崩溃",
        "structural_role": "Replacing Entity#updateFluidHeightAndDoFluidPushing throws IllegalAccessError on private Entity$FluidCalcs.<init> (missing NestMembers on Entity) in world ticks, and triggers PRE_MIXIN fallback under lithium",
    },
    {
        "cluster_id": "basespawner_server_tick",
        "methods": [
            "net/minecraft/class_1917#method_31588(Lnet/minecraft/class_3218;Lnet/minecraft/class_2338;)V",
        ],
        "side": "client",
        "slugs": ["architectury-api", "collective"],
        "reason_prefix": "单独探测确认启动或运行时崩溃",
        "structural_role": "Replacing BaseSpawner#serverTick breaks architectury-api MixinBaseSpawner#checkSpawnerSpawn @Redirect (0/1 targets), triggering REACTIVE fallback solo and InjectionError crash when co-loaded with collective",
    },
]

PHASE_A_METHOD_TO_CLUSTER: dict[str, dict] = {
    m: cl for cl in PHASE_A_CLUSTERS for m in cl["methods"]
}


def load_non_fapi_77() -> tuple[list[dict], dict, dict]:
    c_root = json.loads(CONFLICTS_SRC.read_text(encoding="utf-8"))
    m_root = json.loads(MANIFEST_SRC.read_text(encoding="utf-8"))
    non_fapi = [
        c for c in c_root.get("conflicts", [])
        if c.get("active") and "fabric-api" not in (c.get("mods") or [])
    ]
    if len(non_fapi) != 77:
        raise RuntimeError(f"Expected 77 non-Fabric-API active conflict methods, found {len(non_fapi)}")
    overlap_t13 = {c["method_inter"] for c in non_fapi} & TASK13_REACH_METHODS
    if overlap_t13:
        raise RuntimeError(f"Unexpected overlap with Task 13 reach methods: {sorted(overlap_t13)}")
    return non_fapi, c_root, m_root


def build_experimental_manifest_and_conflicts(
    c_root: dict,
    m_root: dict,
    removed_methods: set[str],
    out_dir: Path,
    tag: str,
) -> tuple[Path, Path]:
    out_dir.mkdir(parents=True, exist_ok=True)
    c_exp = copy.deepcopy(c_root)
    m_exp = copy.deepcopy(m_root)

    remaining_active: set[str] = set()
    for entry in c_exp.get("conflicts", []):
        mk = entry["method_inter"]
        if mk in removed_methods:
            entry["active"] = False
        elif entry.get("active"):
            remaining_active.add(mk)

    remaining_active_classes = {mk.split("#", 1)[0] for mk in remaining_active}

    for cp in m_exp.get("classes", []):
        cls_inter = cp["inter"]
        touched_class = False
        superseded = set(cp.get("superseded_vanilla_methods") or [])
        for me in cp.get("methods", []):
            sig = me["inter"] + me["desc_inter"]
            mk = f"{cls_inter}#{sig}"
            if mk in removed_methods:
                touched_class = True
                # PotionBrewing$Mix 4-arg <init> is added by Forge to supersede vanilla 3-arg <init>
                if me.get("kind") == "added" or (
                    cls_inter == "net/minecraft/class_1845$class_1846" and me["inter"] == "<init>"
                ) or (me["inter"] == "<init>" and bool(superseded)):
                    me["action"] = "add"
                else:
                    me["action"] = "replace"
        if touched_class and cls_inter not in remaining_active_classes:
            for fe in cp.get("changed_fields", []):
                if fe.get("action") == "conflict":
                    fe["action"] = "replace"

    m_path = out_dir / f"manifest_{tag}.json"
    c_path = out_dir / f"conflicts_{tag}.json"
    m_path.write_text(json.dumps(m_exp, indent=2), encoding="utf-8")
    c_path.write_text(json.dumps(c_exp, indent=2), encoding="utf-8")
    return m_path, c_path


def prepare_top100_catalog() -> tuple[dict[str, dict], dict[str, Path], dict[str, str]]:
    """Loads all 100 top100_lock.json mods so transitive dependencies of the 26 mods resolve."""
    lock = json.loads(TOP100_LOCK.read_text(encoding="utf-8"))
    ext_deps = ensure_external_deps()
    _, fapi_ids = collect_mod_ids_from_jar(FABRIC_API_JAR)
    builtin_ids = {"fabricloader", "fabric-loader", "minecraft", "java", "fabric", "fabric-api"} | fapi_ids

    mods_dir = CACHE / "mods"
    mods_dir.mkdir(parents=True, exist_ok=True)

    by_slug: dict[str, dict] = {}
    id_to_provider_slug: dict[str, str] = {}

    for m in lock["top_mods"]:
        jar_path = mods_dir / m["local_filename"]
        if not jar_path.is_file() or jar_path.stat().st_size == 0:
            download_file(m["download_url"], jar_path)
        fmj, all_ids = collect_mod_ids_from_jar(jar_path)
        if fmj is None:
            continue
        slug = m["slug"]
        non_fapi_ids = sorted(x for x in all_ids if x not in fapi_ids)
        entry = {
            **m,
            "split": "top100",
            "path": jar_path,
            "fmj": fmj,
            "fmj_mod_id": fmj["id"],
            "fmj_all_ids": non_fapi_ids,
        }
        by_slug[slug] = entry
        id_to_provider_slug[fmj["id"]] = slug
        for prov in fmj.get("provides", []) or []:
            if isinstance(prov, str):
                id_to_provider_slug.setdefault(prov, slug)
        for nid in non_fapi_ids:
            id_to_provider_slug.setdefault(nid, slug)

    for alias_id, target_slug in (
        ("sodium", "sodium"),
        ("indium", "indium"),
        ("cloth-config", "cloth-config"),
        ("forgeconfigapiport", "forge-config-api-port"),
        ("mixinextras", "yacl"),
    ):
        if target_slug in by_slug:
            id_to_provider_slug[alias_id] = target_slug

    for slug, info in by_slug.items():
        deps: set[str] = set()
        for dep_id in (info["fmj"].get("depends") or {}).keys():
            if dep_id in builtin_ids or dep_id in set(info["fmj_all_ids"]):
                continue
            deps.add(dep_id)
        info["depends_ids"] = sorted(deps)

    return by_slug, ext_deps, id_to_provider_slug


def collect_jars_for_top100_slugs(
    slugs: list[str],
    by_slug: dict[str, dict],
    ext_deps: dict[str, Path],
    id_to_provider_slug: dict[str, str],
    include_indium_for_sodium: bool = True,
) -> tuple[list[Path], list[str], list[str]]:
    jar_map: dict[str, Path] = {"fabric-api": FABRIC_API_JAR}
    added_dep_slugs: list[str] = []
    used_ext_deps: list[str] = []

    seed_slugs = list(slugs)
    if include_indium_for_sodium and ("sodium" in seed_slugs or "iris" in seed_slugs) and "indium" in by_slug:
        if "indium" not in seed_slugs:
            seed_slugs.append("indium")
            added_dep_slugs.append("indium")

    queue = list(seed_slugs)
    seen = set(seed_slugs)
    for s in seed_slugs:
        jar_map[s] = by_slug[s]["path"]

    while queue:
        cur = queue.pop(0)
        for dep_id in by_slug[cur].get("depends_ids", []):
            if dep_id in ext_deps:
                jar_map[f"ext:{dep_id}"] = ext_deps[dep_id]
                if dep_id not in used_ext_deps:
                    used_ext_deps.append(dep_id)
            elif dep_id in id_to_provider_slug:
                ps = id_to_provider_slug[dep_id]
                if ps not in seen:
                    seen.add(ps)
                    queue.append(ps)
                    jar_map[ps] = by_slug[ps]["path"]
                    added_dep_slugs.append(ps)

    return list(jar_map.values()), sorted(set(added_dep_slugs)), sorted(set(used_ext_deps))


def compile_task15_exec_agent() -> tuple[Path, Path]:
    javac = javac17_exe()
    if BUILD_T15_BOOT.exists():
        shutil.rmtree(BUILD_T15_BOOT)
    if BUILD_T15_AGENT.exists():
        shutil.rmtree(BUILD_T15_AGENT)
    BUILD_T15_BOOT.mkdir(parents=True, exist_ok=True)
    BUILD_T15_AGENT.mkdir(parents=True, exist_ok=True)

    subprocess.run(
        [
            javac,
            "--release", "17",
            "-encoding", "UTF-8",
            "-d", str(BUILD_T15_BOOT),
            str(JAVA_DIR / "Task15ExecCounter.java"),
        ],
        check=True,
    )
    boot_jar = BUILD_T15_BOOT / "task15-exec-boot.jar"
    with zipfile.ZipFile(boot_jar, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        for cls_file in sorted(BUILD_T15_BOOT.rglob("*.class")):
            zf.write(cls_file, cls_file.relative_to(BUILD_T15_BOOT).as_posix())

    cp_entries, _ = get_fabric_classpath("client")
    agent_cp = os.pathsep.join([str(boot_jar), *cp_entries])
    subprocess.run(
        [
            javac,
            "--release", "17",
            "-encoding", "UTF-8",
            "-cp", agent_cp,
            "-d", str(BUILD_T15_AGENT),
            str(JAVA_DIR / "Task15MethodExecAgent.java"),
        ],
        check=True,
    )
    agent_jar = BUILD_T15_AGENT / "task15-exec-agent.jar"
    manifest_txt = (
        "Manifest-Version: 1.0\n"
        "Premain-Class: artynis.exec.Task15MethodExecAgent\n"
        "Can-Redefine-Classes: false\n"
        "Can-Retransform-Classes: false\n\n"
    )
    with zipfile.ZipFile(agent_jar, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        zf.writestr("META-INF/MANIFEST.MF", manifest_txt)
        for cls_file in sorted(BUILD_T15_AGENT.rglob("*.class")):
            zf.write(cls_file, cls_file.relative_to(BUILD_T15_AGENT).as_posix())

    return boot_jar, agent_jar


def run_static_classifier_custom(
    mods: list[dict],
    manifest_path: Path,
    conflicts_path: Path,
    out_path: Path,
) -> dict:
    javac = javac17_exe()
    cp_list = get_static_classifier_classpath()
    cp = os.pathsep.join(cp_list)

    BUILD_STATIC.mkdir(parents=True, exist_ok=True)
    subprocess.run(
        [
            javac, "-encoding", "UTF-8", "-cp", cp, "-d", str(BUILD_STATIC),
            str(JAVA_DIR / "Task10StaticClassifier.java"),
        ],
        check=True,
    )

    req_file = out_path.with_suffix(".input.json")
    req_file.parent.mkdir(parents=True, exist_ok=True)
    req_payload = {
        "fabric_api_jar": str(FABRIC_API_JAR),
        "mods": [
            {
                "slug": m["slug"],
                "is_render_mod": bool(m["is_render_mod"]),
                "jar_path": str(m["path"]),
            }
            for m in mods
        ],
    }
    req_file.write_text(json.dumps(req_payload, indent=2), encoding="utf-8")

    cmd = [
        java17_exe(),
        "-Xmx3G",
        f"-Dartynis.cache.dir={CACHE}",
        "-cp", os.pathsep.join([str(BUILD_STATIC), *cp_list]),
        "Task10StaticClassifier",
        str(manifest_path),
        str(conflicts_path),
        str(req_file),
        str(out_path),
    ]
    subprocess.run(cmd, cwd=ROOT, check=True)
    return json.loads(out_path.read_text(encoding="utf-8"))


def _extract_log_tail(log_file: Path, limit: int = 25) -> list[str]:
    if not log_file.is_file():
        return []
    lines = log_file.read_text(encoding="utf-8", errors="replace").splitlines()
    picked = [
        ln.strip()
        for ln in lines
        if any(tok in ln for tok in (
            "MIXIN_FAILURE", "Incompatible mods found", "Mod resolution failed",
            "Exception", "Error", "FATAL", "ArtynisAdapt", "FALLBACK",
        ))
    ]
    if picked:
        return picked[-limit:]
    return [ln.strip() for ln in lines[-15:]]


def run_audit_jvm_custom(
    *,
    tag: str,
    side: str,
    mod_jars: list[Path],
    with_engine: bool,
    manifest_path: Path,
    conflicts_path: Path,
    adapt_on: bool,
    fallback_on: bool,
    timeout_s: int,
    max_threads: int,
) -> dict:
    variant = "engine" if with_engine else "baseline"
    run_dir = CACHE / "task15-runs" / f"{tag}_{side}_{variant}"
    if run_dir.exists():
        shutil.rmtree(run_dir)
    mods_dir = run_dir / "mods"
    mods_dir.mkdir(parents=True, exist_ok=True)

    for jar in mod_jars:
        shutil.copy2(jar, mods_dir / jar.name)
    if with_engine:
        shutil.copy2(KERNEL_JAR, mods_dir / KERNEL_JAR.name)
        shutil.copy2(PATCHES_JAR, mods_dir / PATCHES_JAR.name)

    out_json = OUT_BASE / "raw" / f"{tag}_{side}_{variant}.json"
    adapt_json = OUT_BASE / "raw" / f"{tag}_{side}_{variant}_adapt.json"
    log_file = LOGS_BASE / f"{tag}_{side}_{variant}.log"
    out_json.parent.mkdir(parents=True, exist_ok=True)
    log_file.parent.mkdir(parents=True, exist_ok=True)
    for p in (out_json, adapt_json):
        if p.exists():
            p.unlink()

    cp_entries, meta = get_fabric_classpath(side)
    full_cp = [str(BUILD_LAUNCHER)] + cp_entries

    cmd = [
        java17_exe(),
        "-Xmx3G",
        *jvm_thread_limit_args(max_threads),
        "-Djava.awt.headless=true",
        f"-Djava.library.path={meta['natives_dir']}",
        f"-Dartynis.audit.side={side}",
        f"-Dartynis.audit.out={out_json}",
        f"-Dartynis.audit.agentDir={BUILD_AGENT}",
        "-Dartynis.audit.strictErrors=false",
    ]
    if side == "client":
        cmd.append("-DFabricMcEmu= net.minecraft.client.main.Main ")
    if with_engine:
        cmd.extend([
            f"-Dartynis.cache.dir={CACHE}",
            f"-Dartynis.remapped.dir={run_dir / 'remapped'}",
            f"-Dartynis.manifest.path={manifest_path}",
            f"-Dartynis.conflicts.path={conflicts_path}",
            "-Dartynis.audit.collectAll=true",
            f"-Dartynis.adapt.enabled={'true' if adapt_on else 'false'}",
            f"-Dartynis.adapt.fallback.enabled={'true' if fallback_on else 'false'}",
            f"-Dartynis.adapt.reportOut={adapt_json}",
        ])

    cmd.extend(["-cp", os.pathsep.join(full_cp), "Task10AuditLauncher"])
    if side == "client":
        cmd.extend([
            "--username", "ArtynisT15",
            "--version", "fabric-loader-0.20.1-1.20.1",
            "--gameDir", str(run_dir),
            "--assetsDir", meta["assets_dir"],
            "--assetIndex", meta["asset_index"],
            "--uuid", "00000000000030009000000000000015",
            "--accessToken", "0",
            "--userType", "legacy",
            "--versionType", "release",
        ])
    else:
        cmd.append("--nogui")

    timed_out = False
    t0 = time.monotonic()
    with log_file.open("w", encoding="utf-8", errors="replace") as lf:
        try:
            proc = subprocess.run(
                cmd,
                cwd=run_dir,
                stdout=lf,
                stderr=subprocess.STDOUT,
                timeout=timeout_s,
            )
            exit_code = proc.returncode
        except subprocess.TimeoutExpired:
            timed_out = True
            exit_code = -9
    elapsed_ms = int((time.monotonic() - t0) * 1000)
    shutil.rmtree(run_dir, ignore_errors=True)

    result = json.loads(out_json.read_text(encoding="utf-8")) if out_json.is_file() else None
    adapt_report = json.loads(adapt_json.read_text(encoding="utf-8")) if adapt_json.is_file() else None
    return {
        "tag": tag,
        "side": side,
        "variant": variant,
        "exit_code": exit_code,
        "timed_out": timed_out,
        "elapsed_ms": elapsed_ms,
        "result": result,
        "adapt_report": adapt_report,
        "log_tail": _extract_log_tail(log_file),
        "log_file": str(log_file),
    }


def run_phase_a_probes(
    c_root: dict,
    m_root: dict,
    by_slug: dict[str, dict],
    ext_deps: dict[str, Path],
    id_to_provider_slug: dict[str, str],
    max_threads: int,
) -> dict[str, dict]:
    probes: dict[str, dict] = {}
    exp_dir = OUT_BASE / "phase_a_manifests"
    for cl in PHASE_A_CLUSTERS:
        cid = cl["cluster_id"]
        removed = set(cl["methods"])
        m_path, c_path = build_experimental_manifest_and_conflicts(
            c_root, m_root, removed, exp_dir, f"phaseA_{cid}"
        )
        slugs = [s for s in cl["slugs"] if s in by_slug]
        jars, dep_slugs, _ = collect_jars_for_top100_slugs(
            slugs, by_slug, ext_deps, id_to_provider_slug, include_indium_for_sodium=False
        )
        print(f"[t15-phaseA] Probing cluster {cid} ({cl['side']}, slugs={slugs})...", flush=True)
        eng = run_audit_jvm_custom(
            tag=f"phaseA_{cid}",
            side=cl["side"],
            mod_jars=jars,
            with_engine=True,
            manifest_path=m_path,
            conflicts_path=c_path,
            adapt_on=True,
            fallback_on=True,
            timeout_s=150,
            max_threads=max_threads,
        )
        er = eng.get("result") or {}
        ar = eng.get("adapt_report") or {}
        probes[cid] = {
            "cluster_id": cid,
            "methods": cl["methods"],
            "side": cl["side"],
            "slugs": slugs,
            "added_dep_slugs": dep_slugs,
            "structural_role": cl["structural_role"],
            "exit_code": eng["exit_code"],
            "timed_out": eng["timed_out"],
            "mixin_failures": er.get("mixin_failures", []),
            "load_errors": er.get("load_errors", []),
            "fallbacks": ar.get("fallbacks", []),
            "adapted": ar.get("adapted", []),
            "log_tail": eng["log_tail"],
        }
    return probes


def audit_single_mod_exp68(
    mod: dict,
    side: str,
    by_slug: dict[str, dict],
    ext_deps: dict[str, Path],
    id_to_provider_slug: dict[str, str],
    manifest_exp68: Path,
    conflicts_exp68: Path,
    max_threads: int,
) -> dict:
    slug = mod["slug"]
    jars, dep_slugs, used_ext = collect_jars_for_top100_slugs(
        [slug], by_slug, ext_deps, id_to_provider_slug, include_indium_for_sodium=False
    )
    tag = f"exp68_{slug}"
    print(f"[t15-audit] {tag} ({side}) -> baseline & engine...", flush=True)
    base = run_audit_jvm_custom(
        tag=tag,
        side=side,
        mod_jars=jars,
        with_engine=False,
        manifest_path=manifest_exp68,
        conflicts_path=conflicts_exp68,
        adapt_on=False,
        fallback_on=False,
        timeout_s=180,
        max_threads=max_threads,
    )
    bad_base, base_reason = is_baseline_unhealthy(base)
    eng = run_audit_jvm_custom(
        tag=tag,
        side=side,
        mod_jars=jars,
        with_engine=True,
        manifest_path=manifest_exp68,
        conflicts_path=conflicts_exp68,
        adapt_on=True,
        fallback_on=True,
        timeout_s=180,
        max_threads=max_threads,
    )

    outcome_list = []
    if not bad_base and base.get("result") is not None:
        outcome_list = extract_mod_outcomes_from_pair([mod], side, tag, base, eng, adapt_on=True)

    fapi_ids = collect_fabric_api_ids()
    m_ids = {mid for mid in mod.get("fmj_all_ids", []) if mid not in fapi_ids}
    if mod.get("fmj_mod_id") and mod["fmj_mod_id"] not in fapi_ids:
        m_ids.add(mod["fmj_mod_id"])

    br = base.get("result") or {}
    er = eng.get("result") or {}
    ar = eng.get("adapt_report") or {}

    base_injs = [
        x for x in br.get("injections", [])
        if x.get("mod_id") in m_ids and not x.get("mixin_class", "").startswith("net.fabricmc.fabric.mixin.")
    ]
    eng_injs = [
        x for x in er.get("injections", [])
        if x.get("mod_id") in m_ids and not x.get("mixin_class", "").startswith("net.fabricmc.fabric.mixin.")
    ]

    return {
        "slug": slug,
        "side": side,
        "is_render_mod": bool(mod["is_render_mod"]),
        "mod_ids": sorted(m_ids),
        "added_dep_slugs": dep_slugs,
        "external_deps": used_ext,
        "baseline_unhealthy": bad_base,
        "baseline_unhealthy_reason": base_reason,
        "baseline_exit_code": base["exit_code"],
        "engine_exit_code": eng["exit_code"],
        "engine_timed_out": eng["timed_out"],
        "outcome": outcome_list[0] if outcome_list else None,
        "baseline_injections": base_injs,
        "engine_injections": eng_injs,
        "adapt_report": ar,
        "engine_log_tail": eng["log_tail"],
    }


def run_world_trace_batch(
    *,
    tag: str,
    side: str,
    slugs: list[str],
    by_slug: dict[str, dict],
    ext_deps: dict[str, Path],
    id_to_provider_slug: dict[str, str],
    manifest_exp68: Path,
    conflicts_exp68: Path,
    driver_jar: Path,
    boot_jar: Path,
    agent_jar: Path,
    watched_77_methods: list[str],
    ticks: int,
    timeout_s: int,
    max_threads: int,
) -> dict:
    jars, dep_slugs, used_ext = collect_jars_for_top100_slugs(
        slugs, by_slug, ext_deps, id_to_provider_slug, include_indium_for_sodium=True
    )
    run_dir = CACHE / "task15-world-runs" / f"{tag}_{side}"
    if run_dir.exists():
        shutil.rmtree(run_dir)
    mods_dir = run_dir / "mods"
    mods_dir.mkdir(parents=True, exist_ok=True)

    for j in jars:
        shutil.copy2(j, mods_dir / j.name)
    shutil.copy2(driver_jar, mods_dir / driver_jar.name)
    shutil.copy2(KERNEL_JAR, mods_dir / KERNEL_JAR.name)
    shutil.copy2(PATCHES_JAR, mods_dir / PATCHES_JAR.name)

    raw_dir = OUT_BASE / "world_raw"
    raw_dir.mkdir(parents=True, exist_ok=True)
    driver_out = raw_dir / f"{tag}_{side}_driver.json"
    trace_out = raw_dir / f"{tag}_{side}_adapt_trace.json"
    adapt_out = raw_dir / f"{tag}_{side}_adapt_report.json"
    exec_out = raw_dir / f"{tag}_{side}_method_exec.json"
    agent_cfg = raw_dir / f"{tag}_{side}_agent_cfg.json"
    for p in (driver_out, trace_out, adapt_out, exec_out):
        if p.exists():
            p.unlink()

    agent_cfg.write_text(
        json.dumps(
            {
                "boot_jar": str(boot_jar.resolve()),
                "out_json": str(exec_out.resolve()),
                "target_methods": watched_77_methods,
            },
            indent=2,
        ),
        encoding="utf-8",
    )

    world_name = f"t15_w_{tag}"
    common_engine_args = [
        f"-javaagent:{agent_jar.resolve()}={agent_cfg.resolve()}",
        f"-Dartynis.cache.dir={CACHE}",
        f"-Dartynis.manifest.path={manifest_exp68}",
        f"-Dartynis.conflicts.path={conflicts_exp68}",
        f"-Dartynis.remapped.dir={run_dir / 'remapped'}",
        "-Dartynis.adapt.enabled=true",
        "-Dartynis.adapt.fallback.enabled=true",
        f"-Dartynis.adapt.reportOut={adapt_out}",
        f"-Dartynis.adapt.traceOut={trace_out}",
    ]

    if side == "server":
        (run_dir / "eula.txt").write_text("eula=true\n", encoding="utf-8")
        (run_dir / "server.properties").write_text(
            "\n".join([
                "online-mode=false",
                "server-port=0",
                f"level-name={world_name}",
                "level-seed=20261229",
                "difficulty=normal",
                "gamemode=survival",
                "spawn-protection=0",
                "max-tick-time=120000",
                "enable-status=false",
                "view-distance=4",
                "simulation-distance=4",
            ]) + "\n",
            encoding="utf-8",
        )
        cp_entries, _ = get_fabric_classpath("server")
        cmd = [
            java17_exe(),
            "-Xmx3G",
            *jvm_thread_limit_args(max_threads),
            "-Dartynis.worldrun.mode=create",
            f"-Dartynis.worldrun.ticks={ticks}",
            f"-Dartynis.worldrun.worldName={world_name}",
            "-Dartynis.worldrun.minInitialGameTime=0",
            f"-Dartynis.worldrun.out={driver_out}",
            *common_engine_args,
            "-cp", os.pathsep.join(cp_entries),
            "net.fabricmc.loader.impl.launch.knot.KnotServer",
            "nogui",
        ]
    else:
        (run_dir / "options.txt").write_text(
            "\n".join([
                "narrator:0",
                "tutorialStep:none",
                "soundCategory_master:0.0",
                "renderDistance:2",
                "simulationDistance:4",
                "maxFps:15",
                "graphicsMode:0",
                "particles:2",
                "renderClouds:\"false\"",
                "pauseOnLostFocus:false",
                "onboardAccessibility:false",
                "skipMultiplayerWarning:true",
            ]) + "\n",
            encoding="utf-8",
        )
        display = os.environ.get("DISPLAY", "")
        use_headless = not bool(display)
        cp_entries, main_class, meta = build_fabric_client_classpath()
        cmd = [
            java17_exe(),
            "-Xmx3G",
            *jvm_thread_limit_args(max_threads),
            f"-Djava.awt.headless={'true' if use_headless else 'false'}",
            f"-Djava.library.path={meta['natives_dir']}",
            "-DFabricMcEmu= net.minecraft.client.main.Main ",
            "-Dartynis.worldrun.mode=create",
            f"-Dartynis.worldrun.ticks={ticks}",
            f"-Dartynis.worldrun.worldName={world_name}",
            "-Dartynis.worldrun.minInitialGameTime=0",
            "-Dartynis.worldrun.dismissNonTitleAfterTicks=120",
            f"-Dartynis.worldrun.out={driver_out}",
            *common_engine_args,
            "-cp", os.pathsep.join(cp_entries),
            main_class,
            "--username", "ArtynisT15Exec",
            "--version", "fabric-loader-0.20.1-1.20.1",
            "--gameDir", str(run_dir),
            "--assetsDir", meta["assets_dir"],
            "--assetIndex", meta["asset_index"],
            "--uuid", "00000000000030009000000000000016",
            "--accessToken", "0",
            "--userType", "legacy",
            "--versionType", "release",
            "--width", "640",
            "--height", "360",
        ]

    LOGS_BASE.mkdir(parents=True, exist_ok=True)
    log_file = LOGS_BASE / f"world_{tag}_{side}.log"
    print(f"[t15-world] {tag} ({side}, slugs={slugs}) -> {ticks} ticks...", flush=True)
    t0 = time.monotonic()
    proc = subprocess.Popen(
        cmd,
        cwd=run_dir,
        stdin=subprocess.DEVNULL,
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
        text=True,
        encoding="utf-8",
        errors="replace",
        bufsize=1,
    )

    def _reader() -> None:
        assert proc.stdout is not None
        with log_file.open("w", encoding="utf-8", errors="replace") as lf:
            for raw in proc.stdout:
                lf.write(raw)
                lf.flush()

    th = threading.Thread(target=_reader, daemon=True)
    th.start()
    timed_out = False
    try:
        exit_code = proc.wait(timeout=timeout_s)
    except subprocess.TimeoutExpired:
        timed_out = True
        proc.kill()
        exit_code = -9
    th.join(timeout=5.0)
    elapsed_ms = int((time.monotonic() - t0) * 1000)
    shutil.rmtree(run_dir, ignore_errors=True)

    driver = json.loads(driver_out.read_text(encoding="utf-8")) if driver_out.is_file() else None
    adapt_trace = json.loads(trace_out.read_text(encoding="utf-8")) if trace_out.is_file() else None
    adapt_rep = json.loads(adapt_out.read_text(encoding="utf-8")) if adapt_out.is_file() else None
    method_exec = json.loads(exec_out.read_text(encoding="utf-8")) if exec_out.is_file() else None

    world_entered = bool(
        driver
        and driver.get("passed")
        and (driver.get("client_entered_world") or driver.get("server_target_reached"))
    )
    print(
        f"[t15-world] {tag} ({side}) done: exit={exit_code} entered={world_entered} "
        f"elapsed={elapsed_ms}ms",
        flush=True,
    )
    return {
        "tag": tag,
        "side": side,
        "primary_slugs": slugs,
        "added_dep_slugs": dep_slugs,
        "external_deps": used_ext,
        "exit_code": exit_code,
        "timed_out": timed_out,
        "elapsed_ms": elapsed_ms,
        "world_entered": world_entered,
        "driver": driver,
        "adapt_trace": adapt_trace,
        "adapt_report": adapt_rep,
        "method_exec": method_exec,
        "log_tail": _extract_log_tail(log_file),
        "log_file": str(log_file),
    }


def run_shard(shard_str: str, out_path: Path, ticks: int, timeout_s: int) -> None:
    shard_idx, shard_total = parse_shard(shard_str)
    low_prio = default_low_priority()
    max_threads = default_max_threads()

    non_fapi, c_root, m_root = load_non_fapi_77()
    watched_77 = [c["method_inter"] for c in non_fapi]
    group_b_methods = {
        c["method_inter"] for c in non_fapi
        if c["method_inter"] not in PHASE_A_METHOD_TO_CLUSTER
    }
    assert len(group_b_methods) == 65, f"Expected 65 Group B methods, got {len(group_b_methods)}"

    real_slugs = sorted({
        ms for c in non_fapi for ms in (c.get("mods") or [])
        if not ms.startswith("artynis:") and not ms.startswith("fabric-loader:")
    })
    assert len(real_slugs) == 26, f"Expected 26 real conflicting Top-100 mods, got {len(real_slugs)}"

    by_slug, ext_deps, id_to_provider_slug = prepare_top100_catalog()
    for s in real_slugs:
        if s not in by_slug:
            raise RuntimeError(f"Conflicting mod '{s}' missing from top100_lock.json catalog")

    compile_task10_audit_harness(low_prio)
    boot_jar, agent_jar = compile_task15_exec_agent()
    driver_jar = build_driver_jar()

    exp_dir = OUT_BASE / f"exp_s{shard_idx}"
    manifest_exp68, conflicts_exp68 = build_experimental_manifest_and_conflicts(
        c_root, m_root, group_b_methods, exp_dir, "exp68"
    )

    static_exp68 = None
    phase_a_probes = None
    if shard_idx == 1:
        all_26_mods = [by_slug[s] for s in real_slugs]
        static_exp68 = run_static_classifier_custom(
            all_26_mods,
            manifest_exp68,
            conflicts_exp68,
            OUT_BASE / "static_exp68.json",
        )
        phase_a_probes = run_phase_a_probes(
            c_root, m_root, by_slug, ext_deps, id_to_provider_slug, max_threads
        )

    shard_slugs = select_shard_items(real_slugs, shard_idx, shard_total)
    print(f"[t15-shard {shard_idx}/{shard_total}] Assigned {len(shard_slugs)} mods: {shard_slugs}", flush=True)

    mod_audits: list[dict] = []
    for slug in shard_slugs:
        mod = by_slug[slug]
        mod_audits.append(
            audit_single_mod_exp68(
                mod, "client", by_slug, ext_deps, id_to_provider_slug,
                manifest_exp68, conflicts_exp68, max_threads,
            )
        )
        if mod.get("server_side") != "unsupported" and jar_has_server_only_mixins(mod["path"]):
            mod_audits.append(
                audit_single_mod_exp68(
                    mod, "server", by_slug, ext_deps, id_to_provider_slug,
                    manifest_exp68, conflicts_exp68, max_threads,
                )
            )

    # Build safe client world-run batches for this shard
    non_render_shard = [s for s in shard_slugs if not by_slug[s]["is_render_mod"]]
    render_shard = [s for s in shard_slugs if by_slug[s]["is_render_mod"]]

    breaks_set: set[tuple[str, str]] = set()
    for a, b in [*FORCED_SEPARATIONS, ("jei", "emi")]:
        breaks_set.add((a, b))
        breaks_set.add((b, a))

    nr_batches: list[list[str]] = []
    for s in non_render_shard:
        placed = False
        for b in nr_batches:
            if not any((s, other) in breaks_set for other in b):
                b.append(s)
                placed = True
                break
        if not placed:
            nr_batches.append([s])

    world_runs: list[dict] = []
    for b_i, batch_slugs in enumerate(nr_batches, start=1):
        w_res = run_world_trace_batch(
            tag=f"s{shard_idx}_nr{b_i}",
            side="client",
            slugs=batch_slugs,
            by_slug=by_slug,
            ext_deps=ext_deps,
            id_to_provider_slug=id_to_provider_slug,
            manifest_exp68=manifest_exp68,
            conflicts_exp68=conflicts_exp68,
            driver_jar=driver_jar,
            boot_jar=boot_jar,
            agent_jar=agent_jar,
            watched_77_methods=watched_77,
            ticks=ticks,
            timeout_s=timeout_s,
            max_threads=max_threads,
        )
        world_runs.append(w_res)
        # If a multi-mod batch failed to enter the world, run each mod solo so healthy mods get full runtime traces
        if not w_res["world_entered"] and len(batch_slugs) > 1:
            print(f"[t15-world] Batch s{shard_idx}_nr{b_i} did not enter world; running solo fallback...", flush=True)
            for s in batch_slugs:
                solo_res = run_world_trace_batch(
                    tag=f"s{shard_idx}_solo_{s}",
                    side="client",
                    slugs=[s],
                    by_slug=by_slug,
                    ext_deps=ext_deps,
                    id_to_provider_slug=id_to_provider_slug,
                    manifest_exp68=manifest_exp68,
                    conflicts_exp68=conflicts_exp68,
                    driver_jar=driver_jar,
                    boot_jar=boot_jar,
                    agent_jar=agent_jar,
                    watched_77_methods=watched_77,
                    ticks=ticks,
                    timeout_s=timeout_s,
                    max_threads=max_threads,
                )
                world_runs.append(solo_res)

    # Run render mods individually so e.g. moreculling is never blocked by sodium/iris
    for s in render_shard:
        world_runs.append(
            run_world_trace_batch(
                tag=f"s{shard_idx}_render_{s}",
                side="client",
                slugs=[s],
                by_slug=by_slug,
                ext_deps=ext_deps,
                id_to_provider_slug=id_to_provider_slug,
                manifest_exp68=manifest_exp68,
                conflicts_exp68=conflicts_exp68,
                driver_jar=driver_jar,
                boot_jar=boot_jar,
                agent_jar=agent_jar,
                watched_77_methods=watched_77,
                ticks=ticks,
                timeout_s=timeout_s,
                max_threads=max_threads,
            )
        )

    # Dedicated server world run on the last shard for server-capable non-render mods
    if shard_idx == shard_total:
        srv_slugs = [
            s for s in real_slugs
            if not by_slug[s]["is_render_mod"]
            and by_slug[s].get("server_side") != "unsupported"
            and by_slug[s].get("client_side") != "required"
        ]
        if srv_slugs:
            srv_res = run_world_trace_batch(
                tag=f"s{shard_idx}_dedicated_srv",
                side="server",
                slugs=srv_slugs,
                by_slug=by_slug,
                ext_deps=ext_deps,
                id_to_provider_slug=id_to_provider_slug,
                manifest_exp68=manifest_exp68,
                conflicts_exp68=conflicts_exp68,
                driver_jar=driver_jar,
                boot_jar=boot_jar,
                agent_jar=agent_jar,
                watched_77_methods=watched_77,
                ticks=ticks,
                timeout_s=timeout_s,
                max_threads=max_threads,
            )
            world_runs.append(srv_res)

    shard_payload = {
        "schema_version": 1,
        "shard_index": shard_idx,
        "shard_total": shard_total,
        "ticks": ticks,
        "assigned_slugs": shard_slugs,
        "static_exp68": static_exp68,
        "phase_a_probes": phase_a_probes,
        "mod_audits": mod_audits,
        "world_runs": world_runs,
    }
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(json.dumps(shard_payload, indent=2, ensure_ascii=False), encoding="utf-8")
    print(f"[t15-shard {shard_idx}/{shard_total}] Wrote {out_path}", flush=True)


def _is_benign_return_merge(finding: dict, eng_sites_on_method: int) -> bool:
    if eng_sites_on_method <= 0:
        return False
    ann = finding.get("annotation", "")
    ip = finding.get("injection_point", "")
    detail = finding.get("detail", "")
    if ann not in ("@Inject", "@ModifyReturnValue"):
        return False
    if not ip.startswith("RETURN") or "ordinal=" in ip:
        return False
    return "RETURN count changed" in detail


def merge_shards(merge_dir: Path, expected_shards: int, out_path: Path) -> None:
    non_fapi, _, _ = load_non_fapi_77()

    shard_objs: dict[int, dict] = {}
    for p in sorted(merge_dir.rglob("shard-*.json")):
        try:
            obj = json.loads(p.read_text(encoding="utf-8"))
        except Exception:
            continue
        if isinstance(obj, dict) and obj.get("shard_total") == expected_shards and "shard_index" in obj:
            shard_objs[int(obj["shard_index"])] = obj

    missing = [i for i in range(1, expected_shards + 1) if i not in shard_objs]
    if missing:
        raise RuntimeError(f"Missing shard JSON(s) in {merge_dir}: {missing}")

    static_exp68 = None
    phase_a_probes = None
    all_mod_audits: list[dict] = []
    all_world_runs: list[dict] = []
    covered_slugs: set[str] = set()

    for idx in range(1, expected_shards + 1):
        so = shard_objs[idx]
        covered_slugs.update(so.get("assigned_slugs", []))
        if so.get("static_exp68") is not None:
            static_exp68 = so["static_exp68"]
        if so.get("phase_a_probes") is not None:
            phase_a_probes = so["phase_a_probes"]
        all_mod_audits.extend(so.get("mod_audits", []))
        all_world_runs.extend(so.get("world_runs", []))

    expected_real_slugs = {
        ms for c in non_fapi for ms in (c.get("mods") or [])
        if not ms.startswith("artynis:") and not ms.startswith("fabric-loader:")
    }
    if covered_slugs != expected_real_slugs:
        raise RuntimeError(
            f"Shard slug coverage mismatch: missing={sorted(expected_real_slugs - covered_slugs)}, "
            f"extra={sorted(covered_slugs - expected_real_slugs)}"
        )
    if static_exp68 is None or phase_a_probes is None:
        raise RuntimeError("Missing static_exp68 or phase_a_probes from Shard 1")

    # Build mod_id -> slug lookup and mixin_class -> slug lookup from audits
    modid_to_slug: dict[str, str] = {}
    mixin_to_slug: dict[str, str] = {}
    for ma in all_mod_audits:
        slug = ma["slug"]
        for mid in ma.get("mod_ids", []):
            modid_to_slug.setdefault(mid, slug)
        for inj in ma.get("baseline_injections", []) + ma.get("engine_injections", []):
            if inj.get("mixin_class"):
                mixin_to_slug.setdefault(inj["mixin_class"], slug)
    for sf in static_exp68.get("findings", []):
        if sf.get("mixin_class") and sf.get("mod_slug"):
            mixin_to_slug.setdefault(sf["mixin_class"], sf["mod_slug"])

    # Aggregate runtime execution counts across all world runs that entered the world
    total_method_exec: Counter[str] = Counter()
    total_handler_exec: Counter[str] = Counter()
    total_adapt_trace: Counter[str] = Counter()
    target_to_handlers: dict[str, set[str]] = defaultdict(set)
    mod_world_entered: dict[str, bool] = {s: False for s in expected_real_slugs}
    agent_transform_errors: list[str] = []

    for wr in all_world_runs:
        me = wr.get("method_exec") or {}
        agent_transform_errors.extend(me.get("transform_errors", []) or [])
        if not wr.get("world_entered"):
            continue
        for s in wr.get("primary_slugs", []):
            if s in mod_world_entered:
                mod_world_entered[s] = True
        for mk, cnt in (me.get("method_counts") or {}).items():
            total_method_exec[mk] += int(cnt)
        for hk, cnt in (me.get("handler_counts") or {}).items():
            total_handler_exec[hk] += int(cnt)
        for tk, hlist in (me.get("target_to_handlers") or {}).items():
            for hk in hlist:
                target_to_handlers[tk].add(hk)
        at = wr.get("adapt_trace") or {}
        for tid, cnt in (at.get("counts") or {}).items():
            total_adapt_trace[tid] += int(cnt)

    if agent_transform_errors:
        raise RuntimeError(f"Task15MethodExecAgent reported transform errors: {agent_transform_errors}")

    # Index static findings, fallbacks, adaptations, and runtime audit observations by method_inter
    static_by_mk: dict[str, list[dict]] = defaultdict(list)
    for sf in static_exp68.get("findings", []):
        static_by_mk[sf["method_key"]].append(sf)

    fallbacks_by_mk: dict[str, list[dict]] = defaultdict(list)
    seen_fb_sigs: set[tuple[str, str, str, str]] = set()

    watched_by_cls: dict[str, list[str]] = defaultdict(list)
    for c_entry in non_fapi:
        watched_by_cls[c_entry["inter_class"]].append(c_entry["method_inter"])

    def _record_fb(fb: dict, source_slug: str) -> None:
        m_slug = modid_to_slug.get(fb.get("mod_id", ""), source_slug)
        raw_reverted = set(fb.get("reverted_methods") or [])
        if fb.get("method_key"):
            raw_reverted.add(fb["method_key"])
        reverted: set[str] = set(raw_reverted)
        for rmk in raw_reverted:
            if rmk.endswith("#<class>") or ":" in rmk:
                cls_only = rmk.split("#", 1)[0]
                for wmk in watched_by_cls.get(cls_only, []):
                    reverted.add(wmk)
        for rmk in reverted:
            sig = (rmk, m_slug, fb.get("layer", ""), fb.get("mixin_class", ""))
            if sig not in seen_fb_sigs:
                seen_fb_sigs.add(sig)
                fallbacks_by_mk[rmk].append({
                    "mod_slug": m_slug,
                    "mod_id": fb.get("mod_id", ""),
                    "layer": fb.get("layer", ""),
                    "mixin_class": fb.get("mixin_class", ""),
                    "primary_method_key": fb.get("method_key", ""),
                    "reason": fb.get("reason", ""),
                })

    adapted_by_mk: dict[str, list[dict]] = defaultdict(list)
    seen_adapt_sigs: set[tuple[str, str, str, str]] = set()

    base_injs_by_mk: dict[str, dict[tuple[str, str, str], dict]] = defaultdict(dict)
    eng_injs_by_mk: dict[str, dict[tuple[str, str, str], dict]] = defaultdict(dict)
    class_errors_by_inter: dict[str, list[str]] = defaultdict(list)

    for ma in all_mod_audits:
        slug = ma["slug"]
        ar = ma.get("adapt_report") or {}
        for fb in ar.get("fallbacks", []):
            # Attribute fallback only when caused by this mod (not an unrelated transitive dep unless it's in our 26)
            fb_slug = modid_to_slug.get(fb.get("mod_id", ""), "")
            if fb_slug == slug or fb.get("mod_id") in set(ma.get("mod_ids", [])):
                _record_fb(fb, slug)
        for a in ar.get("adapted", []):
            if a.get("mod_id") not in set(ma.get("mod_ids", [])):
                continue
            cls_inter = a.get("target_class", "").replace(".", "/")
            mk = f"{cls_inter}#{a.get('target_method', '')}"
            asig = (mk, slug, a.get("mixin_class", ""), a.get("handler_name", ""))
            if asig not in seen_adapt_sigs:
                seen_adapt_sigs.add(asig)
                tid = a.get("trace_id", "")
                adapted_by_mk[mk].append({
                    "mod_slug": slug,
                    "mod_id": a.get("mod_id", ""),
                    "mixin_class": a.get("mixin_class", ""),
                    "handler_name": a.get("handler_name", ""),
                    "effective_handler_name": a.get("effective_handler_name", ""),
                    "rule_id": a.get("rule_id", ""),
                    "detail": a.get("detail", ""),
                    "trace_id": tid,
                    "trace_exec_count": int(total_adapt_trace.get(tid, 0)) if tid else 0,
                })

        for bi in ma.get("baseline_injections", []):
            cls_inter = bi.get("target_class", "").replace(".", "/")
            for t_sig, cnt in (bi.get("applied_target_methods") or {}).items():
                if int(cnt) > 0:
                    mk = f"{cls_inter}#{t_sig}"
                    ik = (slug, bi.get("mixin_class", ""), bi.get("handler_name", ""))
                    base_injs_by_mk[mk][ik] = {
                        "mod_slug": slug,
                        "mixin_class": bi.get("mixin_class", ""),
                        "handler_name": bi.get("handler_name", ""),
                        "annotation": bi.get("annotation", ""),
                        "sites_on_method": int(cnt),
                    }

        for ei in ma.get("engine_injections", []):
            cls_inter = ei.get("target_class", "").replace(".", "/")
            for t_sig, cnt in (ei.get("applied_target_methods") or {}).items():
                if int(cnt) > 0:
                    mk = f"{cls_inter}#{t_sig}"
                    ik = (slug, ei.get("mixin_class", ""), ei.get("handler_name", ""))
                    eng_injs_by_mk[mk][ik] = {
                        "mod_slug": slug,
                        "mixin_class": ei.get("mixin_class", ""),
                        "handler_name": ei.get("handler_name", ""),
                        "annotation": ei.get("annotation", ""),
                        "sites_on_method": int(cnt),
                    }

        outc = ma.get("outcome") or {}
        if outc.get("engine_crashed") and not ma.get("is_render_mod"):
            # Attribute solo crash if not baseline-unhealthy
            for f in outc.get("new_mixin_failures", []):
                t_inter = f.get("target_class", "").replace(".", "/")
                class_errors_by_inter[t_inter].append(
                    f"{slug}: MixinFailure {f.get('mixin_class')}: {f.get('exception')}: {str(f.get('message', ''))[:160]}"
                )
            for le in outc.get("new_load_errors", []):
                t_inter = le.get("target_class", "").replace(".", "/")
                class_errors_by_inter[t_inter].append(
                    f"{slug}: LoadError {le.get('root_kind', le.get('kind'))}: {str(le.get('root_message') or le.get('message', ''))[:160]}"
                )

    for wr in all_world_runs:
        ar = wr.get("adapt_report") or {}
        for fb in ar.get("fallbacks", []):
            fb_slug = modid_to_slug.get(fb.get("mod_id", ""), ",".join(wr.get("primary_slugs", [])))
            _record_fb(fb, fb_slug)

    # First pass: evaluate raw technical health of each of the 77 methods
    coupled_group_by_mk: dict[str, str] = {}
    for c in non_fapi:
        mk = c["method_inter"]
        cls_inter = c["inter_class"]
        if cls_inter == "net/minecraft/class_1380":
            coupled_group_by_mk[mk] = "RangedBowAttackGoal"
        elif cls_inter in ("net/minecraft/class_1845", "net/minecraft/class_1845$class_1846"):
            coupled_group_by_mk[mk] = "PotionBrewing"

    prelim_records: list[dict] = []
    coupled_group_failures: dict[str, list[str]] = defaultdict(list)

    for idx, c in enumerate(non_fapi, start=1):
        mk = c["method_inter"]
        cls_inter = c["inter_class"]
        declared_mods = list(c.get("mods") or [])
        real_mods = [
            m for m in declared_mods
            if not m.startswith("artynis:") and not m.startswith("fabric-loader:")
        ]
        cgroup = coupled_group_by_mk.get(mk, "")

        if mk in PHASE_A_METHOD_TO_CLUSTER:
            cl = PHASE_A_METHOD_TO_CLUSTER[mk]
            probe = phase_a_probes.get(cl["cluster_id"], {})
            prelim_records.append({
                "index": idx,
                "method_inter": mk,
                "moj_class": c["moj_class"],
                "srg_method": c["srg_method"],
                "inter_method": c["inter_method"],
                "desc_inter": c["desc_inter"],
                "declared_mods": declared_mods,
                "real_mods": real_mods,
                "phase": "A_BOOT_OR_FAPI_COUPLED",
                "coupled_group": cgroup,
                "phase_a_probe": probe,
                "needs_handwritten_direct": True,
                "direct_handwritten_reason": cl["structural_role"],
            })
            continue

        fbs = fallbacks_by_mk.get(mk, [])
        adapted_list = adapted_by_mk.get(mk, [])
        adapted_by_orig_handler = {
            (a["mod_slug"], a["mixin_class"], a["handler_name"]): a
            for a in adapted_list
        }

        b_map = base_injs_by_mk.get(mk, {})
        e_map = eng_injs_by_mk.get(mk, {})

        silent_misses: list[dict] = []
        matched_injections: list[dict] = []
        for ik, bi in b_map.items():
            slug, mcls, hname = ik
            ei = e_map.get(ik)
            a_rec = adapted_by_orig_handler.get(ik)
            if ei is None and a_rec and a_rec.get("effective_handler_name"):
                ei = e_map.get((slug, mcls, a_rec["effective_handler_name"]))
            if ei is None:
                silent_misses.append(bi)
            else:
                matched_injections.append({
                    **bi,
                    "engine_sites_on_method": ei["sites_on_method"],
                    "adapted_rule": a_rec["rule_id"] if a_rec else "",
                    "trace_id": a_rec["trace_id"] if a_rec else "",
                    "trace_exec_count": a_rec["trace_exec_count"] if a_rec else 0,
                })

        unresolved_static: list[dict] = []
        for sf in static_by_mk.get(mk, []):
            if sf.get("verdict") == "UNAFFECTED":
                continue
            ik = (sf.get("mod_slug", ""), sf.get("mixin_class", ""), sf.get("handler_name", ""))
            if ik in adapted_by_orig_handler:
                continue
            ei = e_map.get(ik)
            e_sites = ei["sites_on_method"] if ei else 0
            if _is_benign_return_merge(sf, e_sites):
                continue
            unresolved_static.append(sf)

        cls_errs = class_errors_by_inter.get(cls_inter, [])

        # Third-party @MixinMerged handlers wired into this exact target method in world runs
        raw_wired = sorted(target_to_handlers.get(mk, set()))
        third_party_wired: list[dict] = []
        for hk in raw_wired:
            mixin_owner = hk.split("|mixin=", 1)[1] if "|mixin=" in hk else ""
            if mixin_owner.startswith("io.github.lijiahua1024.rotcennoc.") or mixin_owner.startswith("net.fabricmc.fabric.mixin."):
                continue
            owner_slug = mixin_to_slug.get(mixin_owner, "")
            third_party_wired.append({
                "handler_key": hk,
                "mixin_class": mixin_owner,
                "mod_slug": owner_slug,
                "exec_count": int(total_handler_exec.get(hk, 0)),
            })

        method_exec_cnt = int(total_method_exec.get(mk, 0))

        direct_fail_reasons: list[str] = []
        if fbs:
            fb0 = fbs[0]
            direct_fail_reasons.append(
                f"触发 VanillaFallbackManager 回退 ({fb0['mod_slug']} {fb0['layer']}: {fb0['reason']})"
            )
        if cls_errs:
            direct_fail_reasons.append(f"运行时类加载/Mixin 错误: {cls_errs[0]}")
        if silent_misses:
            sm0 = silent_misses[0]
            direct_fail_reasons.append(
                f"注入静默丢失 ({sm0['mod_slug']} {sm0['mixin_class']}#{sm0['handler_name']} {sm0['sites_on_method']}->0)"
            )
        if unresolved_static:
            us0 = unresolved_static[0]
            direct_fail_reasons.append(
                f"静态冲突未由规则消解 ({us0['mod_slug']} {us0['verdict']}: {us0['detail']})"
            )

        if cgroup and direct_fail_reasons:
            coupled_group_failures[cgroup].append(f"{c['moj_class'].rsplit('/', 1)[-1]}#{c['srg_method']}: {direct_fail_reasons[0]}")

        prelim_records.append({
            "index": idx,
            "method_inter": mk,
            "moj_class": c["moj_class"],
            "srg_method": c["srg_method"],
            "inter_method": c["inter_method"],
            "desc_inter": c["desc_inter"],
            "declared_mods": declared_mods,
            "real_mods": real_mods,
            "phase": "B_EXPERIMENTAL_REMOVED",
            "coupled_group": cgroup,
            "fallbacks": fbs,
            "adapted": adapted_list,
            "baseline_injections_count": len(b_map),
            "matched_injections": matched_injections,
            "silent_misses": silent_misses,
            "unresolved_static": unresolved_static,
            "class_errors": cls_errs,
            "target_method_exec_count": method_exec_cnt,
            "wired_third_party_handlers": third_party_wired,
            "needs_handwritten_direct": bool(direct_fail_reasons),
            "direct_handwritten_reason": "; ".join(direct_fail_reasons),
        })

    # Track whether coupled groups had at least one conflicting-mod handler execute at runtime
    coupled_group_handler_exec: dict[str, int] = Counter()
    for rec in prelim_records:
        cg = rec.get("coupled_group", "")
        if not cg or rec["phase"] != "B_EXPERIMENTAL_REMOVED":
            continue
        for a in rec.get("adapted", []):
            coupled_group_handler_exec[cg] += int(a.get("trace_exec_count", 0))
        for wh in rec.get("wired_third_party_handlers", []):
            coupled_group_handler_exec[cg] += int(wh.get("exec_count", 0))

    # Second pass: finalize the 3-way classification for all 77 methods
    final_methods: list[dict] = []
    counts_by_cat: Counter[str] = Counter()

    for rec in prelim_records:
        if rec["phase"] == "A_BOOT_OR_FAPI_COUPLED":
            cat = "需要手写"
            all_adapted_ok = False
            exec_ok = False
            behav = "没测"
            cl_meta = PHASE_A_METHOD_TO_CLUSTER.get(rec["method_inter"], {})
            r_prefix = cl_meta.get("reason_prefix", "入口或与 Fabric API 强耦合")
            reason = f"{r_prefix}：{rec['direct_handwritten_reason']}"
            counts_by_cat[cat] += 1
            final_methods.append({
                **rec,
                "all_injections_adapted": all_adapted_ok,
                "executed_at_runtime": exec_ok,
                "behavior_verified": behav,
                "classification": cat,
                "classification_reason": reason,
            })
            continue

        cg = rec["coupled_group"]
        if rec["needs_handwritten_direct"]:
            cat = "需要手写"
            all_adapted_ok = False
            exec_ok = False
            behav = "没测"
            reason = rec["direct_handwritten_reason"]
        elif cg and coupled_group_failures.get(cg):
            cat = "需要手写"
            all_adapted_ok = False
            exec_ok = False
            behav = "没测"
            reason = f"字段/方法耦合组 {cg} 内存在回退或冲突 ({coupled_group_failures[cg][0]})"
        else:
            all_adapted_ok = True
            real_mods = rec["real_mods"]
            unentered_mods = [m for m in real_mods if not mod_world_entered.get(m, False)]
            m_exec = rec["target_method_exec_count"]

            # Check handler/trace execution for every conflicting mod on this method
            adapted_list = rec["adapted"]
            wired_list = rec["wired_third_party_handlers"]

            inactive_mods: list[str] = []
            unexecuted_mods: list[str] = []
            for rm in real_mods:
                rm_trace_hits = sum(a["trace_exec_count"] for a in adapted_list if a["mod_slug"] == rm)
                rm_wired_hits = sum(w["exec_count"] for w in wired_list if w["mod_slug"] == rm)
                rm_had_inj = any(m["mod_slug"] == rm for m in rec["matched_injections"]) or any(
                    a["mod_slug"] == rm for a in adapted_list
                ) or any(w["mod_slug"] == rm for w in wired_list)
                if not rm_had_inj:
                    inactive_mods.append(rm)
                elif (rm_trace_hits + rm_wired_hits) <= 0:
                    unexecuted_mods.append(rm)

            unexecuted_traces = [
                f"{a['mod_slug']}:{a['rule_id']}({a['handler_name']})"
                for a in adapted_list
                if a["trace_exec_count"] <= 0
                and not any(
                    w["mixin_class"] == a["mixin_class"] and w["exec_count"] > 0
                    for w in wired_list
                )
            ]

            if unentered_mods:
                cat = "还看不出来"
                exec_ok = False
                behav = "没测"
                reason = f"冲突模组 {unentered_mods} 受 D3 渲染限制等未进世界，缺少完整运行时执行证据 (目标方法执行 {m_exec} 次)"
            elif inactive_mods:
                cat = "还看不出来"
                exec_ok = False
                behav = "没测"
                reason = f"冲突模组 {inactive_mods} 在默认配置下未启用针对该方法的注入，缺少冲突注入实测 (目标方法执行 {m_exec} 次)"
            elif m_exec <= 0:
                cat = "还看不出来"
                exec_ok = False
                behav = "没测"
                reason = "注入均在启动期适配/挂载成功（0 回退），但 200 刻世界运行中目标方法执行 0 次"
            elif unexecuted_traces:
                cat = "还看不出来"
                exec_ok = False
                behav = "没测"
                reason = f"目标方法已执行 {m_exec} 次，但规则适配注入未在运行时触发: {unexecuted_traces}"
            elif unexecuted_mods:
                cat = "还看不出来"
                exec_ok = False
                behav = "没测"
                reason = f"目标方法已执行 {m_exec} 次，但冲突模组 {unexecuted_mods} 的注入处理器执行 0 次"
            elif not real_mods and cg and coupled_group_handler_exec.get(cg, 0) <= 0:
                cat = "还看不出来"
                exec_ok = False
                behav = "没测"
                reason = f"耦合组 {cg} 方法已执行 {m_exec} 次，但组内冲突模组注入处理器执行 0 次"
            else:
                cat = "可以移出名单"
                exec_ok = True
                behav = "世界内运行无异常（未做专门行为对拍）"
                handler_total_hits = sum(w["exec_count"] for w in wired_list) + sum(
                    a["trace_exec_count"] for a in adapted_list
                )
                rules_used = sorted({a["rule_id"] for a in adapted_list if a.get("rule_id")})
                rule_note = f"规则 {','.join(rules_used)} 适配" if rules_used else "原注入直接兼容 Forge 方法体"
                reason = (
                    f"{rule_note}，0 回退/报错；目标方法运行时执行 {m_exec} 次，"
                    f"冲突模组注入处理器/追踪命中 {handler_total_hits} 次"
                )

        counts_by_cat[cat] += 1
        final_methods.append({
            **rec,
            "all_injections_adapted": all_adapted_ok,
            "executed_at_runtime": exec_ok,
            "behavior_verified": behav,
            "classification": cat,
            "classification_reason": reason,
        })

    assert len(final_methods) == 77
    assert sum(counts_by_cat.values()) == 77

    summary = {
        "total_methods": 77,
        "conflicting_top100_mods_tested": len(expected_real_slugs),
        "mod_world_entered": dict(sorted(mod_world_entered.items())),
        "classification_counts": {
            "可以移出名单": counts_by_cat["可以移出名单"],
            "需要手写": counts_by_cat["需要手写"],
            "还看不出来": counts_by_cat["还看不出来"],
        },
        "removable_methods": [
            f"[{m['index']:02d}] {m['moj_class']}#{m['srg_method']} ({m['method_inter']})"
            for m in final_methods if m["classification"] == "可以移出名单"
        ],
        "handwritten_methods": [
            f"[{m['index']:02d}] {m['moj_class']}#{m['srg_method']} ({m['method_inter']})"
            for m in final_methods if m["classification"] == "需要手写"
        ],
        "inconclusive_methods": [
            f"[{m['index']:02d}] {m['moj_class']}#{m['srg_method']} ({m['method_inter']})"
            for m in final_methods if m["classification"] == "还看不出来"
        ],
    }

    report = {
        "schema_version": 1,
        "summary": summary,
        "methods": final_methods,
    }
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(json.dumps(report, indent=2, ensure_ascii=False), encoding="utf-8")

    print("=== TASK 15 ITEM 4 (77 CONFLICT METHODS) SUMMARY ===", flush=True)
    print(json.dumps(summary["classification_counts"], ensure_ascii=False, indent=2), flush=True)
    for m in final_methods:
        print(
            f"[{m['index']:02d}] {m['classification']:6s} | exec={str(m['executed_at_runtime']):5s} "
            f"(m_hits={m.get('target_method_exec_count', 0):6d}) | "
            f"{m['moj_class'].rsplit('/', 1)[-1]}#{m['srg_method']} | {m['classification_reason']}",
            flush=True,
        )


def main() -> None:
    ap = argparse.ArgumentParser(description="Task 15 Item 4 experimental audit & runtime tracer for 77 conflict methods.")
    ap.add_argument("--shard", default="", help="Run shard i/n (e.g. 1/4)")
    ap.add_argument("--merge-dir", default="", help="Directory containing shard JSON files to merge")
    ap.add_argument("--expected-shards", type=int, default=4)
    ap.add_argument("--ticks", type=int, default=200)
    ap.add_argument("--timeout", type=int, default=240)
    ap.add_argument("--out", required=True, help="Output JSON path")
    args = ap.parse_args()

    out_path = Path(args.out)
    if args.merge_dir:
        merge_shards(Path(args.merge_dir), args.expected_shards, out_path)
    elif args.shard:
        run_shard(args.shard, out_path, args.ticks, args.timeout)
    else:
        raise SystemExit("Must specify either --shard <i>/<n> or --merge-dir <dir>")


if __name__ == "__main__":
    main()
