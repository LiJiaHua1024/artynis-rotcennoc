"""Task 09 Repro & Revert Verifier (Items 1, 2, 4).

Builds and runs the minimal Task 09 reproduction mods on Fabric + Artynis (and Vanilla Fabric
baseline where applicable), supporting both normal verification and genuine bytecode-level
single-fix revert checks (via tools/java/KernelMethodReverter.java).
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import shutil
import subprocess
import sys
import threading
import time
import urllib.request
from pathlib import Path

from dump_real_forge_classes import find_jar
from env_utils import (
    default_low_priority,
    default_max_threads,
    gradlew_cmd,
    java17_exe,
    javac17_exe,
    jdk17_env,
    jvm_thread_limit_args,
    run_subprocess,
)
from verify_bytecode import build_fabric_client_classpath
from verify_fabric_api import get_fabric_classpath

ROOT = Path(__file__).resolve().parent.parent
CACHE = ROOT / ".cache"
OUT_ANALYSIS = CACHE / "analysis"
OUT_LOGS = CACHE / "logs" / "task09-repros"
REVERT_BUILD_DIR = CACHE / "tools-build" / "kernel-reverter"
ITEM4_BUILD_DIR = CACHE / "tools-build" / "item4-repro-verifier"
REVERT_JARS_DIR = CACHE / "t09-reverts"

FABRIC_API_JAR = CACHE / "downloads" / "fabric-api-0.92.13+1.20.1.jar"
KERNEL_JAR = ROOT / "kernel" / "build" / "libs" / "artynis-rotcennoc-kernel-0.1.0.jar"
PATCHES_JAR = ROOT / "patches" / "build" / "libs" / "artynis-rotcennoc-patches-0.1.0.jar"

D27_REPRO_DIR = ROOT / "testmods" / "fabric-d27-repro"
D27_REPRO_JAR = D27_REPRO_DIR / "build" / "libs" / "fabric-d27-repro-0.1.0.jar"

D28_REPRO_DIR = ROOT / "testmods" / "fabric-d28-repro"
D28_REPRO_JAR = D28_REPRO_DIR / "build" / "libs" / "fabric-d28-repro-0.1.0.jar"
FCAP_JAR = CACHE / "mods" / "032_forge-config-api-port.jar"
TESTMOD_JAR = ROOT / "testmods" / "build" / "libs" / "rotcennoc-testmod-0.1.0.jar"
MODLOAD_TEST_JAR = ROOT / "testmods" / "modloading-test" / "build" / "libs" / "rotcennoc-modloading-test-0.1.0.jar"


def ensure_top100_mod_jar(slug: str) -> Path:
    lock = json.loads((ROOT / "tools" / "top100_lock.json").read_text(encoding="utf-8"))
    entry = next(m for m in lock["top_mods"] if m["slug"] == slug)
    rank = int(entry["rank"])
    jar_path = CACHE / "mods" / f"{rank:03d}_{slug}.jar"
    if jar_path.is_file():
        return jar_path
    jar_path.parent.mkdir(parents=True, exist_ok=True)
    req = urllib.request.Request(entry["download_url"], headers={"User-Agent": "artynis-rotcennoc/0.1"})
    with urllib.request.urlopen(req, timeout=60) as resp:
        data = resp.read()
    sha1 = hashlib.sha1(data).hexdigest()
    if sha1 != entry["sha1"]:
        raise RuntimeError(f"{slug} sha1 mismatch: got {sha1}, expected {entry['sha1']}")
    jar_path.write_bytes(data)
    return jar_path


def ensure_fcap_jar() -> Path:
    if FCAP_JAR.is_file():
        return FCAP_JAR
    return ensure_top100_mod_jar("forge-config-api-port")


def ensure_reverter_compiled() -> tuple[Path, Path]:
    asm_jar = find_jar(CACHE / "forge-client" / "libraries", "asm-9.*.jar")
    classes_dir = REVERT_BUILD_DIR / "classes"
    cls_file = classes_dir / "KernelMethodReverter.class"
    src_file = ROOT / "tools" / "java" / "KernelMethodReverter.java"
    if not cls_file.is_file() or cls_file.stat().st_mtime < src_file.stat().st_mtime:
        if classes_dir.exists():
            shutil.rmtree(classes_dir)
        classes_dir.mkdir(parents=True, exist_ok=True)
        run_subprocess(
            [javac17_exe(), "-encoding", "UTF-8", "-cp", str(asm_jar), "-d", str(classes_dir), str(src_file)],
            check=True,
        )
    return classes_dir, asm_jar


def make_reverted_kernel_jar(tag: str, targets: list[str]) -> Path:
    classes_dir, asm_jar = ensure_reverter_compiled()
    REVERT_JARS_DIR.mkdir(parents=True, exist_ok=True)
    dst = REVERT_JARS_DIR / f"kernel-reverted-{tag}.jar"
    if dst.exists():
        dst.unlink()
    run_subprocess(
        [
            java17_exe(),
            "-cp",
            os.pathsep.join([str(classes_dir), str(asm_jar)]),
            "KernelMethodReverter",
            str(KERNEL_JAR),
            str(dst),
            *targets,
        ],
        check=True,
    )
    return dst


def build_fabric_repro(project_dir: Path, expected_jar: Path, low_priority: bool) -> Path:
    env = jdk17_env()
    rw = gradlew_cmd(ROOT)
    run_subprocess(
        [*rw, "-p", str(project_dir), "--no-daemon", "build"],
        cwd=ROOT,
        env=env,
        check=True,
        low_priority=low_priority,
    )
    if not expected_jar.is_file():
        raise FileNotFoundError(f"Expected repro jar missing: {expected_jar}")
    return expected_jar


def ensure_forge_testmods_built(low_priority: bool) -> tuple[Path, Path]:
    if TESTMOD_JAR.is_file() and MODLOAD_TEST_JAR.is_file():
        return TESTMOD_JAR, MODLOAD_TEST_JAR
    env = jdk17_env()
    tw = gradlew_cmd(ROOT / "testmods")
    if not TESTMOD_JAR.is_file():
        run_subprocess([*tw, "--no-daemon", "build"], cwd=ROOT / "testmods", env=env, check=True, low_priority=low_priority)
    if not MODLOAD_TEST_JAR.is_file():
        run_subprocess(
            [*tw, "-p", str(ROOT / "testmods" / "modloading-test"), "--no-daemon", "assemble"],
            cwd=ROOT / "testmods" / "modloading-test",
            env=env,
            check=True,
            low_priority=low_priority,
        )
    if not TESTMOD_JAR.is_file() or not MODLOAD_TEST_JAR.is_file():
        raise FileNotFoundError(f"Missing Forge testmod jars: {TESTMOD_JAR}, {MODLOAD_TEST_JAR}")
    return TESTMOD_JAR, MODLOAD_TEST_JAR


def write_server_files(run_dir: Path) -> None:
    (run_dir / "eula.txt").write_text("eula=true\n", encoding="utf-8")
    (run_dir / "server.properties").write_text(
        "\n".join([
            "online-mode=false",
            "server-port=0",
            "level-name=world",
            "level-type=minecraft\\:flat",
            "level-seed=20261227",
            "difficulty=peaceful",
            "spawn-protection=0",
            "max-tick-time=-1",
            "enable-status=false",
            "view-distance=4",
            "simulation-distance=4",
        ]) + "\n",
        encoding="utf-8",
    )


def run_fabric_server(
    *,
    tag: str,
    run_dir: Path,
    mod_jars: list[Path],
    with_engine: bool,
    kernel_jar_override: Path | None = None,
    extra_jvm_args: list[str],
    max_threads: int,
    timeout_s: int = 180,
) -> tuple[int, bool, int, list[str], Path]:
    if run_dir.exists():
        shutil.rmtree(run_dir)
    run_dir.mkdir(parents=True, exist_ok=True)
    mods_dir = run_dir / "mods"
    mods_dir.mkdir(exist_ok=True)
    shutil.copy2(FABRIC_API_JAR, mods_dir / FABRIC_API_JAR.name)
    if with_engine:
        kj = kernel_jar_override or KERNEL_JAR
        shutil.copy2(kj, mods_dir / KERNEL_JAR.name)
        shutil.copy2(PATCHES_JAR, mods_dir / PATCHES_JAR.name)
    for mj in mod_jars:
        shutil.copy2(mj, mods_dir / mj.name)
    write_server_files(run_dir)

    cp_entries, _ = get_fabric_classpath("server")
    cmd = [
        java17_exe(),
        "-Xmx2G",
        *jvm_thread_limit_args(max_threads),
    ]
    if with_engine:
        cmd.extend([
            f"-Dartynis.cache.dir={CACHE}",
            f"-Dartynis.manifest.path={ROOT / 'patches' / 'manifest.json'}",
            f"-Dartynis.conflicts.path={ROOT / 'patches' / 'conflicts.json'}",
        ])
    cmd.extend(extra_jvm_args)
    cmd.extend([
        "-cp", os.pathsep.join(cp_entries),
        "net.fabricmc.loader.impl.launch.knot.KnotServer",
        "nogui",
    ])

    OUT_LOGS.mkdir(parents=True, exist_ok=True)
    log_file = OUT_LOGS / f"{tag}.log"
    lines: list[str] = []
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

    def reader() -> None:
        assert proc.stdout is not None
        with log_file.open("w", encoding="utf-8", errors="replace") as lf:
            for raw in proc.stdout:
                lf.write(raw)
                lf.flush()
                lines.append(raw.rstrip("\r\n"))

    th = threading.Thread(target=reader, daemon=True)
    th.start()
    timed_out = False
    try:
        proc.wait(timeout=timeout_s)
    except subprocess.TimeoutExpired:
        timed_out = True
        proc.kill()
        proc.wait(timeout=15)
    th.join(timeout=10)
    elapsed_ms = int((time.monotonic() - t0) * 1000)
    print(f"[t09-repro] {tag:30s} exit={proc.returncode} timeout={timed_out} elapsed={elapsed_ms}ms", flush=True)
    return proc.returncode, timed_out, elapsed_ms, lines, log_file


def check_d27(
    *,
    expect_engine_fail: bool,
    verify_reverts: bool,
    max_threads: int,
    low_priority: bool,
) -> dict:
    jar = build_fabric_repro(D27_REPRO_DIR, D27_REPRO_JAR, low_priority)

    # 1. Vanilla Fabric baseline: MUST ALWAYS PASS
    base_out = OUT_ANALYSIS / "t09_d27_baseline.json"
    if base_out.exists():
        base_out.unlink()
    rc_b, to_b, ms_b, lines_b, log_b = run_fabric_server(
        tag="d27_vanilla_fabric",
        run_dir=CACHE / "t09-d27-baseline",
        mod_jars=[jar],
        with_engine=False,
        extra_jvm_args=[f"-Dartynis.d27.out={base_out}"],
        max_threads=max_threads,
    )
    base_rec = json.loads(base_out.read_text(encoding="utf-8")) if base_out.exists() else None
    base_ok = (not to_b) and rc_b == 0 and bool(base_rec and base_rec.get("passed"))

    # 2. Fabric + Artynis engine
    eng_out = OUT_ANALYSIS / "t09_d27_engine.json"
    if eng_out.exists():
        eng_out.unlink()
    rc_e, to_e, ms_e, lines_e, log_e = run_fabric_server(
        tag="d27_fabric_artynis",
        run_dir=CACHE / "t09-d27-engine",
        mod_jars=[jar],
        with_engine=True,
        extra_jvm_args=[f"-Dartynis.d27.out={eng_out}"],
        max_threads=max_threads,
    )
    eng_rec = json.loads(eng_out.read_text(encoding="utf-8")) if eng_out.exists() else None
    eng_text = "\n".join(lines_e)
    hit_swim_speed_npe = "Registry Object not present: forge:swim_speed" in eng_text

    if expect_engine_fail:
        eng_ok = (not to_e) and (rc_e != 0 or not (eng_rec and eng_rec.get("passed"))) and hit_swim_speed_npe
    else:
        eng_ok = (
            not to_e
            and rc_e == 0
            and bool(eng_rec and eng_rec.get("passed"))
            and eng_rec.get("init_forge_attr_count") == 6
            and eng_rec.get("runtime_forge_attr_count") == 6
            and bool(eng_rec.get("attribute_identity_preserved"))
            and eng_rec.get("init_water_path_type") == "WATER"
            and eng_rec.get("init_lava_path_type") == "LAVA"
        )

    # 3. Single-fix revert check (strip preRegisterForgeBuiltInRegistries + preRegisterForgeFluidTypes)
    revert_res: dict | None = None
    revert_ok = True
    if verify_reverts and not expect_engine_fail:
        reverted_kernel = make_reverted_kernel_jar(
            "d27",
            [
                "io/github/lijiahua1024/rotcennoc/kernel/bridge/ArtynisForgeBootstrap#preRegisterForgeBuiltInRegistries",
                "io/github/lijiahua1024/rotcennoc/kernel/bridge/ArtynisForgeBootstrap#preRegisterForgeFluidTypes",
            ],
        )
        rev_out = OUT_ANALYSIS / "t09_d27_reverted.json"
        if rev_out.exists():
            rev_out.unlink()
        rc_r, to_r, ms_r, lines_r, log_r = run_fabric_server(
            tag="d27_reverted_kernel",
            run_dir=CACHE / "t09-d27-reverted",
            mod_jars=[jar],
            with_engine=True,
            kernel_jar_override=reverted_kernel,
            extra_jvm_args=[f"-Dartynis.d27.out={rev_out}"],
            max_threads=max_threads,
        )
        rev_rec = json.loads(rev_out.read_text(encoding="utf-8")) if rev_out.exists() else None
        rev_text = "\n".join(lines_r)
        rev_hit_npe = (
            "Registry Object not present: forge:swim_speed" in rev_text
            or "Registry Object not present: minecraft:water" in rev_text
        )
        revert_ok = (not to_r) and (rc_r != 0 or not (rev_rec and rev_rec.get("passed"))) and rev_hit_npe
        revert_res = {
            "passed": revert_ok,
            "exit": rc_r,
            "elapsed_ms": ms_r,
            "hit_expected_registry_npe": rev_hit_npe,
            "record": rev_rec,
            "log": str(log_r),
        }
        if not revert_ok:
            print("[FAIL] D27 revert check did not fail as expected; tail:", flush=True)
            for ln in lines_r[-50:]:
                print("  [REV]  " + ln, flush=True)

    passed = base_ok and eng_ok and revert_ok
    if not passed:
        if not base_ok:
            print("[FAIL] D27 vanilla baseline failed; tail:", flush=True)
            for ln in lines_b[-50:]:
                print("  [BASE] " + ln, flush=True)
        if not eng_ok:
            print(f"[FAIL] D27 engine check failed (expect_engine_fail={expect_engine_fail}); tail:", flush=True)
            for ln in lines_e[-60:]:
                print("  [ENG]  " + ln, flush=True)

    return {
        "item": "d27_early_forge_registries",
        "expect_engine_fail": expect_engine_fail,
        "passed": passed,
        "baseline": {"passed": base_ok, "exit": rc_b, "elapsed_ms": ms_b, "record": base_rec, "log": str(log_b)},
        "engine": {
            "passed": eng_ok,
            "exit": rc_e,
            "elapsed_ms": ms_e,
            "hit_swim_speed_npe": hit_swim_speed_npe,
            "record": eng_rec,
            "log": str(log_e),
        },
        "revert": revert_res,
    }


def check_d28(
    *,
    expect_engine_fail: bool,
    verify_reverts: bool,
    max_threads: int,
    low_priority: bool,
) -> dict:
    fcap_jar = ensure_fcap_jar()
    d28_jar = build_fabric_repro(D28_REPRO_DIR, D28_REPRO_JAR, low_priority)
    testmod_jar, modload_jar = ensure_forge_testmods_built(low_priority)

    # 1. Vanilla Fabric + FCAP baseline: MUST ALWAYS PASS
    base_out = OUT_ANALYSIS / "t09_d28_baseline.json"
    if base_out.exists():
        base_out.unlink()
    rc_b, to_b, ms_b, lines_b, log_b = run_fabric_server(
        tag="d28_vanilla_fabric",
        run_dir=CACHE / "t09-d28-baseline",
        mod_jars=[fcap_jar, d28_jar],
        with_engine=False,
        extra_jvm_args=[f"-Dartynis.d28.out={base_out}"],
        max_threads=max_threads,
    )
    base_rec = json.loads(base_out.read_text(encoding="utf-8")) if base_out.exists() else None
    base_ok = (not to_b) and rc_b == 0 and bool(base_rec and base_rec.get("passed"))

    # 2. Fabric + Artynis + FCAP + Fabric D28 repro + Forge modloading-test simultaneously
    eng_out = OUT_ANALYSIS / "t09_d28_engine.json"
    forge_out = OUT_ANALYSIS / "t09_d28_forge_modloading.json"
    for p in (eng_out, forge_out):
        if p.exists():
            p.unlink()
    rc_e, to_e, ms_e, lines_e, log_e = run_fabric_server(
        tag="d28_fabric_artynis",
        run_dir=CACHE / "t09-d28-engine",
        mod_jars=[fcap_jar, d28_jar, testmod_jar, modload_jar],
        with_engine=True,
        extra_jvm_args=[
            f"-Dartynis.d28.out={eng_out}",
            "-Dartynis.d28.ticks=6",
            f"-Dartynis.modloading.out={forge_out}",
        ],
        max_threads=max_threads,
    )
    eng_rec = json.loads(eng_out.read_text(encoding="utf-8")) if eng_out.exists() else None
    forge_rec = json.loads(forge_out.read_text(encoding="utf-8")) if forge_out.exists() else None
    eng_text = "\n".join(lines_e)
    hit_collision_error = (
        "NoSuchMethodError" in eng_text
        and "net.minecraftforge.fml.config.ModConfig" in eng_text
    ) or "FORGE_API_SHADOWED" in eng_text

    forge_cfg_ok = bool(
        forge_rec
        and (forge_rec.get("common") or {}).get("lifecycle", {}).get("configLoadedEventFired") is True
        and (forge_rec.get("common") or {}).get("lifecycle", {}).get("configMultiplier") == 42
    )
    if expect_engine_fail:
        eng_ok = (not to_e) and (not (eng_rec and eng_rec.get("passed")) or not forge_cfg_ok) and hit_collision_error
    else:
        eng_ok = (
            not to_e
            and rc_e == 0
            and bool(eng_rec and eng_rec.get("passed"))
            and forge_cfg_ok
            and "FORGE_API_SHADOWED" not in eng_text
        )

    # 3. Single-fix revert check (strip ForgePackageCollisionMerger#merge)
    revert_res: dict | None = None
    revert_ok = True
    if verify_reverts and not expect_engine_fail:
        reverted_kernel = make_reverted_kernel_jar(
            "d28",
            ["io/github/lijiahua1024/rotcennoc/kernel/patch/ForgePackageCollisionMerger#merge"],
        )
        rev_out = OUT_ANALYSIS / "t09_d28_reverted.json"
        rev_forge_out = OUT_ANALYSIS / "t09_d28_reverted_forge.json"
        for p in (rev_out, rev_forge_out):
            if p.exists():
                p.unlink()
        rc_r, to_r, ms_r, lines_r, log_r = run_fabric_server(
            tag="d28_reverted_kernel",
            run_dir=CACHE / "t09-d28-reverted",
            mod_jars=[fcap_jar, d28_jar, testmod_jar, modload_jar],
            with_engine=True,
            kernel_jar_override=reverted_kernel,
            extra_jvm_args=[
                f"-Dartynis.d28.out={rev_out}",
                f"-Dartynis.modloading.out={rev_forge_out}",
            ],
            max_threads=max_threads,
        )
        rev_rec = json.loads(rev_out.read_text(encoding="utf-8")) if rev_out.exists() else None
        rev_forge_rec = json.loads(rev_forge_out.read_text(encoding="utf-8")) if rev_forge_out.exists() else None
        rev_text = "\n".join(lines_r)
        rev_hit_collision = (
            "NoSuchMethodError" in rev_text and "net.minecraftforge.fml.config.ModConfig" in rev_text
        )
        revert_ok = (not to_r) and (not rev_forge_rec) and rev_hit_collision
        revert_res = {
            "passed": revert_ok,
            "exit": rc_r,
            "elapsed_ms": ms_r,
            "hit_modconfig_nosuchmethod": rev_hit_collision,
            "fabric_record": rev_rec,
            "forge_record": rev_forge_rec,
            "log": str(log_r),
        }
        if not revert_ok:
            print("[FAIL] D28 revert check did not fail as expected; tail:", flush=True)
            for ln in lines_r[-60:]:
                print("  [REV]  " + ln, flush=True)

    passed = base_ok and eng_ok and revert_ok
    if not passed:
        if not base_ok:
            print("[FAIL] D28 vanilla baseline failed; tail:", flush=True)
            for ln in lines_b[-60:]:
                print("  [BASE] " + ln, flush=True)
        if not eng_ok:
            print(f"[FAIL] D28 engine check failed (expect_engine_fail={expect_engine_fail}, forge_cfg_ok={forge_cfg_ok}); tail:", flush=True)
            for ln in lines_e[-80:]:
                print("  [ENG]  " + ln, flush=True)

    return {
        "item": "d28_forge_package_collision",
        "expect_engine_fail": expect_engine_fail,
        "passed": passed,
        "baseline": {"passed": base_ok, "exit": rc_b, "elapsed_ms": ms_b, "record": base_rec, "log": str(log_b)},
        "engine": {
            "passed": eng_ok,
            "exit": rc_e,
            "elapsed_ms": ms_e,
            "forge_cfg_ok": forge_cfg_ok,
            "fabric_record": eng_rec,
            "forge_lifecycle": (forge_rec or {}).get("common", {}).get("lifecycle"),
            "log": str(log_e),
        },
        "revert": revert_res,
    }


def collect_item4_dep_jars() -> list[str]:
    jars: list[str] = []
    seen_names: set[str] = set()
    for lib_root in (CACHE / "forge-client" / "libraries", CACHE / "mc-client-libs"):
        if not lib_root.is_dir():
            continue
        for p in sorted(lib_root.rglob("*.jar")):
            name = p.name
            if name.startswith("client-1.20.1-") or name.startswith("forge-1.20.1-"):
                continue
            if name not in seen_names:
                seen_names.add(name)
                jars.append(str(p))
    return jars


def ensure_item4_verifier_compiled(dep_jars: list[str]) -> Path:
    classes_dir = ITEM4_BUILD_DIR / "classes"
    cls_file = classes_dir / "Item4ReproVerifier.class"
    src_file = ROOT / "tools" / "java" / "Item4ReproVerifier.java"
    if not cls_file.is_file() or cls_file.stat().st_mtime < src_file.stat().st_mtime:
        if classes_dir.exists():
            shutil.rmtree(classes_dir)
        classes_dir.mkdir(parents=True, exist_ok=True)
        cp = os.pathsep.join([str(KERNEL_JAR), *dep_jars])
        run_subprocess(
            [javac17_exe(), "-encoding", "UTF-8", "-cp", cp, "-d", str(classes_dir), str(src_file)],
            check=True,
        )
    return classes_dir


def run_item4_case(classes_dir: Path, kernel_jar: Path, dep_jars: list[str], case_id: str) -> tuple[int, str]:
    cp = os.pathsep.join([str(classes_dir), str(kernel_jar), *dep_jars])
    proc = run_subprocess(
        [java17_exe(), "-cp", cp, "Item4ReproVerifier", case_id, str(CACHE)],
        cwd=ROOT,
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
    )
    out = proc.stdout.decode("utf-8", errors="replace")
    return proc.returncode, out


def check_item4(*, verify_reverts: bool) -> dict:
    dep_jars = collect_item4_dep_jars()
    classes_dir = ensure_item4_verifier_compiled(dep_jars)

    cases = [
        (
            "4a",
            "multirelease_jar",
            ["io/github/lijiahua1024/rotcennoc/kernel/remap/ForgeModRemapper#extractMultiReleasePrefix"],
        ),
        (
            "4b",
            "norefmap_parent_interface_srg",
            [
                "io/github/lijiahua1024/rotcennoc/kernel/remap/SrgToIntermediaryMapper#mapMethodNameBySrgOnly",
                "io/github/lijiahua1024/rotcennoc/kernel/remap/SrgToIntermediaryMapper#populateUnobfuscatedSrgFallbacks",
            ],
        ),
        (
            "4c",
            "mixin_target_whitespace",
            ["io/github/lijiahua1024/rotcennoc/kernel/remap/MixinRemapper#normalizeTargetWhitespace"],
        ),
        (
            "4d",
            "forge_synthetic_lambda",
            ["io/github/lijiahua1024/rotcennoc/kernel/remap/SyntheticLambdaResolver#resolve"],
        ),
    ]

    case_results: dict[str, dict] = {}
    all_ok = True
    for cid, label, revert_targets in cases:
        rc_fix, out_fix = run_item4_case(classes_dir, KERNEL_JAR, dep_jars, cid)
        fix_ok = rc_fix == 0 and f"PASS: {cid}" in out_fix
        print(f"[t09-repro] item4_{cid}_{label:28s} fixed_ok={fix_ok} exit={rc_fix}", flush=True)
        if not fix_ok:
            print(out_fix, flush=True)

        rev_res: dict | None = None
        rev_ok = True
        if verify_reverts:
            rev_jar = make_reverted_kernel_jar(f"item4_{cid}", revert_targets)
            rc_rev, out_rev = run_item4_case(classes_dir, rev_jar, dep_jars, cid)
            rev_ok = (
                rc_rev != 0
                and "NoClassDefFoundError" not in out_rev
                and "ClassNotFoundException" not in out_rev
            )
            print(f"[t09-repro] item4_{cid}_revert{' ' * 22} revert_failed_as_expected={rev_ok} exit={rc_rev}", flush=True)
            if not rev_ok:
                print(out_rev, flush=True)
            rev_res = {
                "passed": rev_ok,
                "exit": rc_rev,
                "targets": revert_targets,
                "output_tail": out_rev.strip().splitlines()[-8:],
            }

        c_ok = fix_ok and rev_ok
        if not c_ok:
            all_ok = False
        case_results[cid] = {
            "label": label,
            "passed": c_ok,
            "fixed": {
                "passed": fix_ok,
                "exit": rc_fix,
                "output": out_fix.strip().splitlines(),
            },
            "revert": rev_res,
        }

    return {
        "item": "item4_four_modloading_gaps",
        "passed": all_ok,
        "cases": case_results,
    }


def check_window(*, max_threads: int, low_priority: bool) -> dict:
    """Verifies Item 3 (Window.<init> D8 conflict): both Fabric Sodium and Fabric Embeddium pass
    GLFW/OpenGL window creation under Fabric + Artynis (with Forge testmods loaded)."""
    testmod_jar, modload_jar = ensure_forge_testmods_built(low_priority)
    cp_entries, main_class, meta = build_fabric_client_classpath()
    display = os.environ.get("DISPLAY", "")
    use_headless = not bool(display)

    mod_results: dict[str, dict] = {}
    all_ok = True
    for slug in ("sodium", "embeddium"):
        mod_jar = ensure_top100_mod_jar(slug)
        run_dir = CACHE / f"t09-window-{slug}"
        if run_dir.exists():
            shutil.rmtree(run_dir)
        run_dir.mkdir(parents=True, exist_ok=True)
        mods_dir = run_dir / "mods"
        mods_dir.mkdir(exist_ok=True)
        shutil.copy2(FABRIC_API_JAR, mods_dir / FABRIC_API_JAR.name)
        shutil.copy2(KERNEL_JAR, mods_dir / KERNEL_JAR.name)
        shutil.copy2(PATCHES_JAR, mods_dir / PATCHES_JAR.name)
        shutil.copy2(mod_jar, mods_dir / mod_jar.name)
        shutil.copy2(testmod_jar, mods_dir / testmod_jar.name)
        shutil.copy2(modload_jar, mods_dir / modload_jar.name)

        (run_dir / "options.txt").write_text(
            "narrator:0\ntutorialStep:none\nsoundCategory_master:0.0\nmaxFps:10\n",
            encoding="utf-8",
        )
        cmd = [
            java17_exe(),
            "-Xmx3G",
            *jvm_thread_limit_args(max_threads),
            f"-Djava.awt.headless={'true' if use_headless else 'false'}",
            f"-Djava.library.path={meta['natives_dir']}",
            "-DFabricMcEmu= net.minecraft.client.main.Main ",
            f"-Dartynis.cache.dir={CACHE}",
            f"-Dartynis.manifest.path={ROOT / 'patches' / 'manifest.json'}",
            f"-Dartynis.conflicts.path={ROOT / 'patches' / 'conflicts.json'}",
            "-cp", os.pathsep.join(cp_entries),
            main_class,
            "--username", "ArtynisT09Win",
            "--version", "fabric-loader-0.20.1-1.20.1",
            "--gameDir", str(run_dir),
            "--assetsDir", meta["assets_dir"],
            "--assetIndex", meta["asset_index"],
            "--uuid", "00000000000030009000000000000009",
            "--accessToken", "0",
            "--userType", "legacy",
            "--versionType", "release",
            "--width", "640",
            "--height", "360",
        ]

        OUT_LOGS.mkdir(parents=True, exist_ok=True)
        log_file = OUT_LOGS / f"window_{slug}_engine.log"
        lines: list[str] = []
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
        saw_gl_and_cml = threading.Event()

        def reader() -> None:
            assert proc.stdout is not None
            has_gl = False
            has_cml = False
            with log_file.open("w", encoding="utf-8", errors="replace") as lf:
                for raw in proc.stdout:
                    lf.write(raw)
                    lf.flush()
                    ln = raw.rstrip("\r\n")
                    lines.append(ln)
                    if "OpenGL Version:" in ln or "Backend API: llvmpipe" in ln:
                        has_gl = True
                    if "Completed Forge ClientModLoader.begin()" in ln:
                        has_cml = True
                    if has_gl and has_cml:
                        saw_gl_and_cml.set()

        th = threading.Thread(target=reader, daemon=True)
        th.start()
        timed_out = False
        stopped_after_window = False
        try:
            proc.wait(timeout=90)
        except subprocess.TimeoutExpired:
            if saw_gl_and_cml.is_set():
                stopped_after_window = True
            else:
                timed_out = True
            proc.kill()
            proc.wait(timeout=15)
        th.join(timeout=10)
        elapsed_ms = int((time.monotonic() - t0) * 1000)

        text = "\n".join(lines)
        gl_version_line = next((ln.strip() for ln in lines if "OpenGL Version:" in ln), "")
        window_created = bool(gl_version_line) or ("Backend API: llvmpipe" in text)
        cml_begin_completed = "Completed Forge ClientModLoader.begin()" in text
        mixin_failures = [ln.strip() for ln in lines if "MIXIN_FAILURE" in ln]
        window_mixin_failed = any("class_1041" in ln or "WindowMixin" in ln for ln in mixin_failures)
        ok = (not timed_out) and window_created and (not window_mixin_failed)
        if not ok:
            all_ok = False
        print(
            f"[t09-repro] window_{slug:10s} ok={ok} window_created={window_created} "
            f"cml_begin={cml_begin_completed} win_mixin_fail={window_mixin_failed} "
            f"next_mixins={len(mixin_failures)} exit={proc.returncode} elapsed={elapsed_ms}ms",
            flush=True,
        )
        if not ok:
            for ln in lines[-40:]:
                print(f"  [WIN:{slug}] " + ln, flush=True)
        mod_results[slug] = {
            "passed": ok,
            "exit": proc.returncode,
            "timed_out": timed_out,
            "stopped_after_window": stopped_after_window,
            "elapsed_ms": elapsed_ms,
            "window_created": window_created,
            "opengl_version_line": gl_version_line,
            "cml_begin_completed": cml_begin_completed,
            "window_mixin_failed": window_mixin_failed,
            "post_window_mixin_failures": mixin_failures,
            "log": str(log_file),
        }

    return {
        "item": "item3_window_init",
        "passed": all_ok,
        "mods": mod_results,
    }


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--items", default="d27,d28,item4", help="Comma-separated items (d27,d28,item4,window)")
    parser.add_argument("--expect-fail", action="store_true", help="Pre-fix repro mode: expect engine failure")
    parser.add_argument("--verify-reverts", action="store_true", help="Verify reverting each single fix causes failure")
    parser.add_argument("--out", default="")
    parser.add_argument("--max-threads", type=int, default=default_max_threads())
    parser.add_argument("--low-priority", action=argparse.BooleanOptionalAction, default=default_low_priority())
    args = parser.parse_args()

    items = [x.strip() for x in args.items.split(",") if x.strip()]
    results: dict[str, dict] = {}
    all_passed = True

    if "d27" in items:
        r = check_d27(
            expect_engine_fail=args.expect_fail,
            verify_reverts=args.verify_reverts,
            max_threads=args.max_threads,
            low_priority=args.low_priority,
        )
        results["d27"] = r
        if not r["passed"]:
            all_passed = False

    if "d28" in items:
        r = check_d28(
            expect_engine_fail=args.expect_fail,
            verify_reverts=args.verify_reverts,
            max_threads=args.max_threads,
            low_priority=args.low_priority,
        )
        results["d28"] = r
        if not r["passed"]:
            all_passed = False

    if "item4" in items:
        r = check_item4(verify_reverts=args.verify_reverts)
        results["item4"] = r
        if not r["passed"]:
            all_passed = False

    if "window" in items:
        r = check_window(
            max_threads=args.max_threads,
            low_priority=args.low_priority,
        )
        results["window"] = r
        if not r["passed"]:
            all_passed = False

    report = {
        "passed": all_passed,
        "expect_fail": args.expect_fail,
        "verify_reverts": args.verify_reverts,
        "results": results,
    }
    OUT_ANALYSIS.mkdir(parents=True, exist_ok=True)
    out_path = Path(args.out) if args.out else (OUT_ANALYSIS / "task09_repros.json")
    out_path.write_text(json.dumps(report, indent=2, ensure_ascii=False), encoding="utf-8")
    print(f"\n[t09-repro] passed={all_passed} -> {out_path}", flush=True)
    print(json.dumps(report, indent=2, ensure_ascii=False), flush=True)
    if not all_passed:
        sys.exit(1)


if __name__ == "__main__":
    main()
