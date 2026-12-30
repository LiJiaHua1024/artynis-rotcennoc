"""Task 24 Verifier for Criterion 1 (B1 thin-delegating constructor retargeting, B3 ArtynisFrapiBridge,
and startup/world-entry safety when fabric-renderer-api-v1 is absent).

Supports:
  --items b1,render_mod,b3,nofrapi
  --expect-fail     Pre-fix proof mode (verifies B1, external render mod world entry, and B3 fail before fix)
  --verify-reverts  Bytecode-level single-fix revert verification via KernelMethodReverter
"""

from __future__ import annotations

import argparse
import hashlib
import io
import json
import os
import shutil
import subprocess
import sys
import threading
import time
import urllib.request
import zipfile
from pathlib import Path

from env_utils import (
    default_low_priority,
    default_max_threads,
    gradlew_cmd,
    java17_exe,
    jdk17_env,
    jvm_thread_limit_args,
    run_subprocess,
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
from verify_task07_c1_c2_c4 import launch_real_forge_client
from verify_task09_repros import (
    build_fabric_repro,
    make_reverted_kernel_jar,
    write_server_files,
)

OUT_ANALYSIS = CACHE / "analysis" / "task24"
OUT_LOGS = CACHE / "logs" / "task24-repros"

MODLOAD_DIR = ROOT / "testmods" / "modloading-test"
WORLD_DRIVER_JAR = MODLOAD_DIR / "build" / "libs" / "forge-world-enter-driver-0.1.0.jar"
FORGE_B3_JAR = MODLOAD_DIR / "build" / "libs" / "forge-b3-model-repro-0.1.0.jar"

FABRIC_B1_DIR = ROOT / "testmods" / "fabric-b1-repro"
FABRIC_B1_JAR = FABRIC_B1_DIR / "build" / "libs" / "fabric-b1-repro-0.1.0.jar"

FABRIC_B3_DIR = ROOT / "testmods" / "fabric-b3-repro"
FABRIC_B3_JAR = FABRIC_B3_DIR / "build" / "libs" / "fabric-b3-repro-0.1.0.jar"

# Modrinth project IDs from tools/top100_lock.json test mod manifest
PRIMARY_RENDER_MOD_PROJECT_ID = "AANobbMI"
FRAPI_ADAPTER_MOD_PROJECT_ID = "Orvt0mRa"


def _read_json(p: Path) -> dict | None:
    return json.loads(p.read_text(encoding="utf-8")) if p.is_file() else None


def _unlink_if_exists(*paths: Path) -> None:
    for p in paths:
        if p.exists():
            p.unlink()


def ensure_lock_mod_by_project_id(project_id: str) -> Path:
    lock = json.loads((ROOT / "tools" / "top100_lock.json").read_text(encoding="utf-8"))
    entry = next(m for m in lock["top_mods"] if m.get("project_id") == project_id)
    jar_path = CACHE / "mods" / entry["local_filename"]
    if jar_path.is_file() and jar_path.stat().st_size > 0:
        return jar_path
    jar_path.parent.mkdir(parents=True, exist_ok=True)
    req = urllib.request.Request(entry["download_url"], headers={"User-Agent": "artynis-rotcennoc/0.1"})
    with urllib.request.urlopen(req, timeout=60) as resp:
        data = resp.read()
    expected_sha1 = entry.get("sha1")
    if expected_sha1:
        actual_sha1 = hashlib.sha1(data).hexdigest()
        if actual_sha1 != expected_sha1:
            raise RuntimeError(f"SHA1 mismatch for {project_id}: expected {expected_sha1}, got {actual_sha1}")
    jar_path.write_bytes(data)
    return jar_path


def ensure_task24_testmods_built(low_priority: bool, wanted: set[str]) -> None:
    env = jdk17_env()
    tw = gradlew_cmd(ROOT / "testmods")
    root_dev_jar = ROOT / "testmods" / "build" / "libs" / "rotcennoc-testmod-0.1.0-unobfuscated.jar"
    if not root_dev_jar.is_file():
        run_subprocess([*tw, "--no-daemon", "jar"], cwd=ROOT / "testmods", env=env, check=True, low_priority=low_priority)
    run_subprocess(
        [*tw, "-p", str(MODLOAD_DIR), "--no-daemon", "assemble"],
        cwd=MODLOAD_DIR,
        env=env,
        check=True,
        low_priority=low_priority,
    )
    for j in (WORLD_DRIVER_JAR, FORGE_B3_JAR):
        if not j.is_file():
            raise FileNotFoundError(f"Missing built Forge test jar: {j}")
    if "b1" in wanted:
        build_fabric_repro(FABRIC_B1_DIR, FABRIC_B1_JAR, low_priority)
    if "b3" in wanted:
        build_fabric_repro(FABRIC_B3_DIR, FABRIC_B3_JAR, low_priority)


def write_client_options(run_dir: Path) -> None:
    (run_dir / "options.txt").write_text(
        "\n".join(
            [
                "narrator:0",
                "tutorialStep:none",
                "soundCategory_master:0.0",
                "renderDistance:2",
                "simulationDistance:5",
                "maxFps:20",
                "graphicsMode:0",
                "particles:2",
                'renderClouds:"false"',
                "pauseOnLostFocus:false",
                "onboardAccessibility:false",
                "skipMultiplayerWarning:true",
            ]
        )
        + "\n",
        encoding="utf-8",
    )


def build_no_frapi_fapi_jar() -> tuple[Path, list[str]]:
    out_dir = CACHE / "t24-no-frapi"
    out_dir.mkdir(parents=True, exist_ok=True)
    dst_jar = out_dir / "fabric-api-no-frapi.jar"

    sub_meta: dict[str, tuple[str, set[str], set[str]]] = {}
    with zipfile.ZipFile(FABRIC_API_JAR, "r") as zf:
        top_mod_json = json.loads(zf.read("fabric.mod.json").decode("utf-8"))
        for info in zf.infolist():
            if info.filename.startswith("META-INF/jars/") and info.filename.endswith(".jar"):
                sub_bytes = zf.read(info.filename)
                with zipfile.ZipFile(io.BytesIO(sub_bytes), "r") as szf:
                    if "fabric.mod.json" not in szf.namelist():
                        continue
                    smeta = json.loads(szf.read("fabric.mod.json").decode("utf-8"))
                    mid = smeta.get("id", "")
                    provides = set(smeta.get("provides", []) or [])
                    if mid:
                        provides.add(mid)
                    deps = set((smeta.get("depends") or {}).keys())
                    sub_meta[info.filename] = (mid, provides, deps)

        removed_ids: set[str] = {"fabric-renderer-api-v1", "fabric-renderer-indigo"}
        removed_entries: set[str] = set()
        changed = True
        while changed:
            changed = False
            for entry_name, (mid, provides, deps) in sub_meta.items():
                if entry_name in removed_entries:
                    continue
                if (provides & removed_ids) or (deps & removed_ids):
                    removed_entries.add(entry_name)
                    if not provides.issubset(removed_ids):
                        removed_ids |= provides
                        changed = True

        if "jars" in top_mod_json and isinstance(top_mod_json["jars"], list):
            top_mod_json["jars"] = [
                j for j in top_mod_json["jars"] if j.get("file") not in removed_entries
            ]
        for field in ("depends", "recommends"):
            if isinstance(top_mod_json.get(field), dict):
                for rid in list(top_mod_json[field].keys()):
                    if rid in removed_ids:
                        del top_mod_json[field][rid]

        with zipfile.ZipFile(dst_jar, "w", compression=zipfile.ZIP_DEFLATED) as out_zf:
            for info in zf.infolist():
                name = info.filename
                if name in removed_entries:
                    continue
                upper = name.upper()
                if name.startswith("META-INF/") and upper.endswith((".SF", ".RSA", ".DSA", ".EC")):
                    continue
                if name == "fabric.mod.json":
                    out_zf.writestr(name, json.dumps(top_mod_json, indent=2).encode("utf-8"))
                else:
                    out_zf.writestr(info, zf.read(name))

    # Strictly verify zero net/fabricmc/fabric/api/renderer/ classes remain in outer or nested jars
    leaked: list[str] = []
    with zipfile.ZipFile(dst_jar, "r") as vzf:
        for info in vzf.infolist():
            if info.filename.startswith("net/fabricmc/fabric/api/renderer/"):
                leaked.append(info.filename)
            elif info.filename.startswith("META-INF/jars/") and info.filename.endswith(".jar"):
                with zipfile.ZipFile(io.BytesIO(vzf.read(info.filename)), "r") as nzf:
                    for nname in nzf.namelist():
                        if nname.startswith("net/fabricmc/fabric/api/renderer/"):
                            leaked.append(f"{info.filename}!{nname}")
    if leaked:
        raise RuntimeError(f"Stripped no-FRAPI jar still contains FRAPI entries: {leaked[:5]}")

    removed_mod_ids = sorted(sub_meta[e][0] for e in removed_entries)
    print(f"[t24-nofrapi] Built {dst_jar.name} (stripped {len(removed_entries)} nested jars: {removed_mod_ids})", flush=True)
    return dst_jar, removed_mod_ids


def launch_game(
    *,
    tag: str,
    side: str,
    mod_jars: list[Path],
    with_engine: bool,
    extra_jvm_args: list[str],
    max_threads: int,
    kernel_jar_override: Path | None = None,
    fapi_jar_override: Path | None = None,
    fresh_remapped: bool = True,
    timeout_s: int = 240,
) -> tuple[int, bool, int, list[str], list[str], Path]:
    run_dir = CACHE / "t24-repro-runs" / tag
    if run_dir.exists():
        shutil.rmtree(run_dir)
    run_dir.mkdir(parents=True, exist_ok=True)
    mods_dir = run_dir / "mods"
    mods_dir.mkdir(exist_ok=True)

    fapi_to_use = fapi_jar_override or FABRIC_API_JAR
    shutil.copy2(fapi_to_use, mods_dir / fapi_to_use.name)
    if with_engine:
        shutil.copy2(kernel_jar_override or KERNEL_JAR, mods_dir / KERNEL_JAR.name)
        shutil.copy2(PATCHES_JAR, mods_dir / PATCHES_JAR.name)
    for mj in mod_jars:
        shutil.copy2(mj, mods_dir / mj.name)

    common_engine_args: list[str] = []
    if with_engine:
        remap_dir = (run_dir / "remapped") if fresh_remapped else (CACHE / "remapped")
        common_engine_args = [
            f"-Dartynis.cache.dir={CACHE}",
            f"-Dartynis.manifest.path={ROOT / 'patches' / 'manifest.json'}",
            f"-Dartynis.conflicts.path={ROOT / 'patches' / 'conflicts.json'}",
            f"-Dartynis.remapped.dir={remap_dir}",
        ]

    if side == "server":
        write_server_files(run_dir)
        cp_entries, _ = get_fabric_classpath("server")
        cmd = [
            java17_exe(),
            "-Xmx2G",
            *jvm_thread_limit_args(max_threads),
            *common_engine_args,
            *extra_jvm_args,
            "-cp",
            os.pathsep.join(cp_entries),
            "net.fabricmc.loader.impl.launch.knot.KnotServer",
            "nogui",
        ]
    else:
        write_client_options(run_dir)
        display = os.environ.get("DISPLAY", "")
        cp_entries, main_class, meta = build_fabric_client_classpath()
        cmd = [
            java17_exe(),
            "-Xmx3G",
            *jvm_thread_limit_args(max_threads),
            f"-Djava.awt.headless={'false' if display else 'true'}",
            f"-Djava.library.path={meta['natives_dir']}",
            "-DFabricMcEmu= net.minecraft.client.main.Main ",
            *common_engine_args,
            *extra_jvm_args,
            "-cp",
            os.pathsep.join(cp_entries),
            main_class,
            "--username",
            "ArtynisT24",
            "--version",
            "fabric-loader-0.20.1-1.20.1",
            "--gameDir",
            str(run_dir),
            "--assetsDir",
            meta["assets_dir"],
            "--assetIndex",
            meta["asset_index"],
            "--uuid",
            "00000000000030009000000000000024",
            "--accessToken",
            "0",
            "--userType",
            "legacy",
            "--versionType",
            "release",
            "--width",
            "640",
            "--height",
            "360",
        ]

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

    crash_texts: list[str] = []
    crash_dir = run_dir / "crash-reports"
    if crash_dir.is_dir():
        for cf in sorted(crash_dir.glob("*.txt")):
            dst_cf = OUT_LOGS / f"crash-{tag}-{cf.name}"
            shutil.copy2(cf, dst_cf)
            crash_texts.append(cf.read_text(encoding="utf-8", errors="replace"))

    shutil.rmtree(run_dir, ignore_errors=True)
    print(f"[t24-repro] {tag:38s} exit={proc.returncode} timeout={timed_out} elapsed={elapsed_ms}ms", flush=True)
    return proc.returncode, timed_out, elapsed_ms, lines, crash_texts, log_file


def _world_ok(driver_rec: dict | None, side: str) -> bool:
    if not driver_rec or not driver_rec.get("passed"):
        return False
    if side == "client" and not driver_rec.get("client_entered_world"):
        return False
    if side == "server" and not driver_rec.get("is_dedicated"):
        return False
    return "artynis_forge_world_driver" in (driver_rec.get("loaded_mod_ids") or [])


def _has_baked_quad_npe(lines: list[str], crash_texts: list[str]) -> bool:
    combined = "\n".join(lines) + "\n" + "\n".join(crash_texts)
    if "NullPointerException" not in combined:
        return False
    return any(tok in combined for tok in ('"facing" is null', "BakedQuad", "class_777"))


def _no_linkage_error(lines: list[str], crash_texts: list[str]) -> bool:
    combined = "\n".join(lines) + "\n" + "\n".join(crash_texts)
    return ("NoClassDefFoundError" not in combined) and ("ClassNotFoundException" not in combined)


def check_b1(*, expect_fail: bool, verify_reverts: bool, max_threads: int) -> dict:
    OUT_ANALYSIS.mkdir(parents=True, exist_ok=True)
    pure_ok = True
    pure_rec = None
    if not expect_fail:
        pure_out = OUT_ANALYSIS / "t24_b1_pure_fabric.json"
        _unlink_if_exists(pure_out)
        rc_p, to_p, _, lines_p, _, _ = launch_game(
            tag="b1_pure_fabric_control",
            side="client",
            mod_jars=[FABRIC_B1_JAR],
            with_engine=False,
            extra_jvm_args=["-Dartynis.b1.pureFabricExit=true", f"-Dartynis.b1.out={pure_out}"],
            max_threads=max_threads,
        )
        pure_rec = _read_json(pure_out)
        pure_ok = (not to_p) and rc_p == 0 and bool(pure_rec and pure_rec.get("passed") is True)
        if not pure_ok:
            print(f"[FAIL] B1 pure Fabric control failed: rc={rc_p} rec={pure_rec}", flush=True)
            for ln in lines_p[-40:]:
                print("  [B1-PURE] " + ln, flush=True)

    tag = "b1_prefix" if expect_fail else "b1_fixed"
    b1_out = OUT_ANALYSIS / f"t24_{tag}.json"
    drv_out = OUT_ANALYSIS / f"t24_{tag}_driver.json"
    adp_out = OUT_ANALYSIS / f"t24_{tag}_adapt.json"
    _unlink_if_exists(b1_out, drv_out, adp_out)

    rc, to, ms, lines, crashes, log_f = launch_game(
        tag=tag,
        side="client",
        mod_jars=[FABRIC_B1_JAR, WORLD_DRIVER_JAR],
        with_engine=True,
        extra_jvm_args=[
            f"-Dartynis.b1.out={b1_out}",
            f"-Dartynis.forgeworld.out={drv_out}",
            "-Dartynis.forgeworld.ticks=45",
            f"-Dartynis.adapt.reportOut={adp_out}",
        ],
        max_threads=max_threads,
    )
    rec = _read_json(b1_out)
    drv = _read_json(drv_out)
    adp = _read_json(adp_out) or {}
    r3_hits = [
        a for a in adp.get("adapted", [])
        if "B1BakedQuadCtorMixin" in a.get("mixin_class", "") and "R3_DELEGATE_AND_OVERLOAD" in a.get("rule_id", "")
    ]

    if expect_fail:
        main_ok = (
            (not to)
            and bool(rec)
            and rec.get("passed") is False
            and rec.get("npe_on_baked_quad") is True
            and rec.get("baked_quads_initialized") == 0
        )
    else:
        main_ok = (
            pure_ok
            and (not to)
            and rc == 0
            and _world_ok(drv, "client")
            and bool(rec and rec.get("passed") is True)
            and len(r3_hits) >= 2
        )

    if not main_ok:
        print(f"[FAIL] B1 check failed (expect_fail={expect_fail}, rc={rc}, rec={rec}, r3_hits={len(r3_hits)})", flush=True)
        for ln in lines[-50:]:
            print("  [B1] " + ln, flush=True)

    revert_ok = True
    revert_res = None
    if verify_reverts and not expect_fail:
        rev_jar = make_reverted_kernel_jar(
            "t24_b1_thin_ctor",
            ["io/github/lijiahua1024/rotcennoc/kernel/adapt/Rule3DelegateAndOverload#isBypassedThinConstructorInject"],
        )
        rb_out = OUT_ANALYSIS / "t24_b1_reverted.json"
        rd_out = OUT_ANALYSIS / "t24_b1_reverted_driver.json"
        _unlink_if_exists(rb_out, rd_out)
        rc_r, to_r, ms_r, lines_r, crashes_r, log_r = launch_game(
            tag="b1_reverted",
            side="client",
            mod_jars=[FABRIC_B1_JAR, WORLD_DRIVER_JAR],
            with_engine=True,
            kernel_jar_override=rev_jar,
            extra_jvm_args=[
                f"-Dartynis.b1.out={rb_out}",
                f"-Dartynis.forgeworld.out={rd_out}",
                "-Dartynis.forgeworld.ticks=45",
            ],
            max_threads=max_threads,
        )
        rev_rec = _read_json(rb_out)
        no_link = _no_linkage_error(lines_r, crashes_r)
        revert_ok = (
            (not to_r)
            and no_link
            and bool(rev_rec)
            and rev_rec.get("passed") is False
            and rev_rec.get("npe_on_baked_quad") is True
        )
        revert_res = {
            "passed": revert_ok,
            "exit": rc_r,
            "elapsed_ms": ms_r,
            "no_linkage_error": no_link,
            "record": rev_rec,
            "log": str(log_r),
        }
        if not revert_ok:
            print(f"[FAIL] B1 revert check did NOT regress as expected: {revert_res}", flush=True)

    return {
        "item": "b1_thin_delegating_ctor",
        "expect_fail": expect_fail,
        "passed": main_ok and revert_ok,
        "pure_fabric_control": pure_rec,
        "main": {
            "passed": main_ok,
            "exit": rc,
            "elapsed_ms": ms,
            "r3_adapted_handlers": len(r3_hits),
            "record": rec,
            "driver": drv,
            "log": str(log_f),
        },
        "revert": revert_res,
    }


def check_render_mod(*, expect_fail: bool, verify_reverts: bool, max_threads: int) -> dict:
    OUT_ANALYSIS.mkdir(parents=True, exist_ok=True)
    primary_jar = ensure_lock_mod_by_project_id(PRIMARY_RENDER_MOD_PROJECT_ID)
    adapter_jar = ensure_lock_mod_by_project_id(FRAPI_ADAPTER_MOD_PROJECT_ID)

    tag = "render_mod_prefix" if expect_fail else "render_mod_fixed"
    drv_out = OUT_ANALYSIS / f"t24_{tag}_driver.json"
    adp_out = OUT_ANALYSIS / f"t24_{tag}_adapt.json"
    _unlink_if_exists(drv_out, adp_out)

    rc, to, ms, lines, crashes, log_f = launch_game(
        tag=tag,
        side="client",
        mod_jars=[primary_jar, adapter_jar, WORLD_DRIVER_JAR],
        with_engine=True,
        extra_jvm_args=[
            f"-Dartynis.forgeworld.out={drv_out}",
            "-Dartynis.forgeworld.ticks=60",
            f"-Dartynis.adapt.reportOut={adp_out}",
        ],
        max_threads=max_threads,
    )
    drv = _read_json(drv_out)
    adp = _read_json(adp_out) or {}
    world_ok = _world_ok(drv, "client")
    quad_npe = _has_baked_quad_npe(lines, crashes)
    r3_quad_hits = [
        a for a in adp.get("adapted", [])
        if "class_777" in a.get("target_class", "") and "R3_DELEGATE_AND_OVERLOAD" in a.get("rule_id", "")
    ]

    if expect_fail:
        main_ok = (not to) and (rc != 0 or not world_ok) and quad_npe
    else:
        main_ok = (not to) and rc == 0 and world_ok and (not quad_npe) and len(r3_quad_hits) >= 1

    if not main_ok:
        print(
            f"[FAIL] Render mod world check failed (expect_fail={expect_fail}, rc={rc}, world_ok={world_ok}, "
            f"quad_npe={quad_npe}, r3_quad_hits={len(r3_quad_hits)})",
            flush=True,
        )
        for ln in lines[-50:]:
            print("  [RENDER-MOD] " + ln, flush=True)

    revert_ok = True
    revert_res = None
    if verify_reverts and not expect_fail:
        rev_jar = make_reverted_kernel_jar(
            "t24_b1_thin_ctor",
            ["io/github/lijiahua1024/rotcennoc/kernel/adapt/Rule3DelegateAndOverload#isBypassedThinConstructorInject"],
        )
        rd_out = OUT_ANALYSIS / "t24_render_mod_reverted_driver.json"
        _unlink_if_exists(rd_out)
        rc_r, to_r, ms_r, lines_r, crashes_r, log_r = launch_game(
            tag="render_mod_reverted",
            side="client",
            mod_jars=[primary_jar, adapter_jar, WORLD_DRIVER_JAR],
            with_engine=True,
            kernel_jar_override=rev_jar,
            extra_jvm_args=[
                f"-Dartynis.forgeworld.out={rd_out}",
                "-Dartynis.forgeworld.ticks=60",
            ],
            max_threads=max_threads,
        )
        rev_drv = _read_json(rd_out)
        rev_world = _world_ok(rev_drv, "client")
        rev_npe = _has_baked_quad_npe(lines_r, crashes_r)
        no_link = _no_linkage_error(lines_r, crashes_r)
        revert_ok = (not to_r) and no_link and (rc_r != 0 or not rev_world) and rev_npe
        revert_res = {
            "passed": revert_ok,
            "exit": rc_r,
            "elapsed_ms": ms_r,
            "world_entered": rev_world,
            "baked_quad_npe": rev_npe,
            "no_linkage_error": no_link,
            "log": str(log_r),
        }
        if not revert_ok:
            print(f"[FAIL] Render mod revert check did NOT regress as expected: {revert_res}", flush=True)

    return {
        "item": "b1_render_mod_world_entry",
        "expect_fail": expect_fail,
        "passed": main_ok and revert_ok,
        "main": {
            "passed": main_ok,
            "exit": rc,
            "elapsed_ms": ms,
            "world_entered": world_ok,
            "baked_quad_npe": quad_npe,
            "r3_quad_adapted": len(r3_quad_hits),
            "driver": drv,
            "log": str(log_f),
        },
        "revert": revert_res,
    }


def _item_layers_match_forge(forge_rec: dict | None, actual_rec: dict | None) -> bool:
    if not forge_rec or not actual_rec:
        return False
    if not (forge_rec.get("passed") is True and actual_rec.get("passed") is True):
        return False
    return (
        actual_rec.get("render_types") == forge_rec.get("render_types")
        and actual_rec.get("vertex_count") == forge_rec.get("vertex_count")
        and actual_rec.get("get_render_types_call_count") == forge_rec.get("get_render_types_call_count")
    )


def _run_real_forge_b3_item_baseline(max_threads: int) -> dict:
    forge_item_out = OUT_ANALYSIS / "t24_b3_real_forge_item.json"
    forge_drv_out = OUT_ANALYSIS / "t24_b3_real_forge_driver.json"
    _unlink_if_exists(forge_item_out, forge_drv_out)
    run_dir = CACHE / "t24-repro-runs" / "b3_real_forge_item"
    rc, to, ms, lines, log_f = launch_real_forge_client(
        "t24_b3_real_forge_item",
        run_dir,
        [FORGE_B3_JAR, WORLD_DRIVER_JAR],
        [
            f"-Dartynis.b3.itemOut={forge_item_out}",
            f"-Dartynis.forgeworld.out={forge_drv_out}",
            "-Dartynis.forgeworld.ticks=40",
        ],
        max_threads=max_threads,
    )
    shutil.rmtree(run_dir, ignore_errors=True)
    OUT_LOGS.mkdir(parents=True, exist_ok=True)
    dst_log = OUT_LOGS / "b3_real_forge_item.log"
    if log_f.is_file():
        shutil.copy2(log_f, dst_log)
    item_rec = _read_json(forge_item_out)
    drv_rec = _read_json(forge_drv_out)
    expected_rts = [
        "solid|minecraft:textures/atlas/blocks.png",
        "translucent|minecraft:textures/atlas/blocks.png",
    ]
    ok = (
        (not to)
        and rc == 0
        and _world_ok(drv_rec, "client")
        and bool(item_rec and item_rec.get("passed") is True)
        and item_rec.get("render_types") == expected_rts
        and item_rec.get("vertex_count") == 8
        and item_rec.get("get_render_types_call_count") == 2
    )
    if not ok:
        print(f"[FAIL] B3 Real Forge item baseline failed: rc={rc} to={to} item={item_rec} drv={drv_rec}", flush=True)
        for ln in lines[-40:]:
            print("  [B3-FORGE] " + ln, flush=True)
    return {
        "passed": ok,
        "exit": rc,
        "elapsed_ms": ms,
        "record": item_rec,
        "driver": drv_rec,
        "log": str(dst_log),
    }


def check_b3(*, expect_fail: bool, verify_reverts: bool, max_threads: int) -> dict:
    OUT_ANALYSIS.mkdir(parents=True, exist_ok=True)
    forge_item_baseline = None if expect_fail else _run_real_forge_b3_item_baseline(max_threads)
    forge_item_rec = forge_item_baseline["record"] if forge_item_baseline else None

    tag = "b3_prefix" if expect_fail else "b3_fixed_default_frapi"
    b3_out = OUT_ANALYSIS / f"t24_{tag}.json"
    drv_out = OUT_ANALYSIS / f"t24_{tag}_driver.json"
    item_out = OUT_ANALYSIS / f"t24_{tag}_item.json"
    _unlink_if_exists(b3_out, drv_out, item_out)

    rc, to, ms, lines, crashes, log_f = launch_game(
        tag=tag,
        side="client",
        mod_jars=[FORGE_B3_JAR, FABRIC_B3_JAR, WORLD_DRIVER_JAR],
        with_engine=True,
        extra_jvm_args=[
            f"-Dartynis.b3.out={b3_out}",
            f"-Dartynis.b3.itemOut={item_out}",
            f"-Dartynis.forgeworld.out={drv_out}",
            "-Dartynis.forgeworld.ticks=55",
        ],
        max_threads=max_threads,
    )
    rec = _read_json(b3_out)
    drv = _read_json(drv_out)
    item_rec = _read_json(item_out)
    world_ok = _world_ok(drv, "client")

    ext_renderer_res = None
    default_item_parity = False
    if expect_fail:
        main_ok = (
            (not to)
            and bool(rec)
            and rec.get("passed") is False
            and (
                rec.get("is_vanilla_adapter") is True
                or rec.get("has_concrete_emit_block") is False
                or rec.get("emit_3arg_assertion_error") is True
            )
        )
    else:
        default_item_parity = _item_layers_match_forge(forge_item_rec, item_rec)
        if not default_item_parity:
            print(
                f"[FAIL] B3 default FRAPI item render layers mismatch Real Forge: "
                f"forge={forge_item_rec} actual={item_rec}",
                flush=True,
            )
        default_ok = (
            bool(forge_item_baseline and forge_item_baseline["passed"])
            and (not to)
            and rc == 0
            and world_ok
            and bool(rec and rec.get("passed") is True)
            and default_item_parity
        )
        # Also verify under external chunk renderer + FRAPI adapter where BakedModel carries a shadowing default method
        primary_jar = ensure_lock_mod_by_project_id(PRIMARY_RENDER_MOD_PROJECT_ID)
        adapter_jar = ensure_lock_mod_by_project_id(FRAPI_ADAPTER_MOD_PROJECT_ID)
        ext_out = OUT_ANALYSIS / "t24_b3_fixed_ext_renderer.json"
        ext_drv_out = OUT_ANALYSIS / "t24_b3_fixed_ext_renderer_driver.json"
        ext_item_out = OUT_ANALYSIS / "t24_b3_fixed_ext_renderer_item.json"
        _unlink_if_exists(ext_out, ext_drv_out, ext_item_out)
        rc_e, to_e, ms_e, lines_e, _, log_e = launch_game(
            tag="b3_fixed_ext_renderer",
            side="client",
            mod_jars=[primary_jar, adapter_jar, FORGE_B3_JAR, FABRIC_B3_JAR, WORLD_DRIVER_JAR],
            with_engine=True,
            extra_jvm_args=[
                f"-Dartynis.b3.out={ext_out}",
                f"-Dartynis.b3.itemOut={ext_item_out}",
                f"-Dartynis.forgeworld.out={ext_drv_out}",
                "-Dartynis.forgeworld.ticks=55",
            ],
            max_threads=max_threads,
        )
        ext_rec = _read_json(ext_out)
        ext_drv = _read_json(ext_drv_out)
        ext_item_rec = _read_json(ext_item_out)
        ext_item_parity = _item_layers_match_forge(forge_item_rec, ext_item_rec)
        if not ext_item_parity:
            print(
                f"[FAIL] B3 external FRAPI renderer item render layers mismatch Real Forge: "
                f"forge={forge_item_rec} actual={ext_item_rec}",
                flush=True,
            )
        ext_ok = (
            (not to_e)
            and rc_e == 0
            and _world_ok(ext_drv, "client")
            and bool(ext_rec and ext_rec.get("passed") is True)
            and ext_item_parity
        )
        if not ext_ok:
            print(f"[FAIL] B3 external FRAPI renderer run failed: rc={rc_e} rec={ext_rec} item={ext_item_rec}", flush=True)
            for ln in lines_e[-40:]:
                print("  [B3-EXT] " + ln, flush=True)
        ext_renderer_res = {
            "passed": ext_ok,
            "exit": rc_e,
            "elapsed_ms": ms_e,
            "item_layers_match_forge": ext_item_parity,
            "record": ext_rec,
            "item_record": ext_item_rec,
            "log": str(log_e),
        }
        main_ok = default_ok and ext_ok

    if not main_ok:
        print(f"[FAIL] B3 check failed (expect_fail={expect_fail}, rc={rc}, world_ok={world_ok}, rec={rec})", flush=True)
        for ln in lines[-50:]:
            print("  [B3] " + ln, flush=True)

    revert_ok = True
    revert_res = None
    if verify_reverts and not expect_fail:
        # Revert 1: stub remapper concrete FRAPI method synthesis
        rev_remap_jar = make_reverted_kernel_jar(
            "t24_b3_remapper",
            [
                "io/github/lijiahua1024/rotcennoc/kernel/remap/ForgeModRemapper#injectForgeModelFrapiBridge",
                "io/github/lijiahua1024/rotcennoc/kernel/remap/ForgeApiRemapper#injectForgeModelFrapiBridge",
            ],
        )
        r1_out = OUT_ANALYSIS / "t24_b3_reverted_remapper.json"
        r1_drv = OUT_ANALYSIS / "t24_b3_reverted_remapper_driver.json"
        _unlink_if_exists(r1_out, r1_drv)
        rc_r1, to_r1, ms_r1, lines_r1, crashes_r1, log_r1 = launch_game(
            tag="b3_reverted_remapper",
            side="client",
            mod_jars=[FORGE_B3_JAR, FABRIC_B3_JAR, WORLD_DRIVER_JAR],
            with_engine=True,
            kernel_jar_override=rev_remap_jar,
            fresh_remapped=True,
            extra_jvm_args=[
                f"-Dartynis.b3.out={r1_out}",
                f"-Dartynis.forgeworld.out={r1_drv}",
                "-Dartynis.forgeworld.ticks=55",
            ],
            max_threads=max_threads,
        )
        rec_r1 = _read_json(r1_out)
        no_link_r1 = _no_linkage_error(lines_r1, crashes_r1)
        ok_r1 = (
            (not to_r1)
            and no_link_r1
            and bool(rec_r1)
            and rec_r1.get("passed") is False
            and rec_r1.get("has_concrete_emit_block") is False
        )

        # Revert 2: stub ArtynisFrapiBridge#isBridgeActive
        rev_bridge_jar = make_reverted_kernel_jar(
            "t24_b3_bridge",
            ["io/github/lijiahua1024/rotcennoc/kernel/bridge/ArtynisFrapiBridge#isBridgeActive"],
        )
        r2_out = OUT_ANALYSIS / "t24_b3_reverted_bridge.json"
        r2_drv = OUT_ANALYSIS / "t24_b3_reverted_bridge_driver.json"
        _unlink_if_exists(r2_out, r2_drv)
        rc_r2, to_r2, ms_r2, lines_r2, crashes_r2, log_r2 = launch_game(
            tag="b3_reverted_bridge",
            side="client",
            mod_jars=[FORGE_B3_JAR, FABRIC_B3_JAR, WORLD_DRIVER_JAR],
            with_engine=True,
            kernel_jar_override=rev_bridge_jar,
            fresh_remapped=True,
            extra_jvm_args=[
                f"-Dartynis.b3.out={r2_out}",
                f"-Dartynis.forgeworld.out={r2_drv}",
                "-Dartynis.forgeworld.ticks=55",
            ],
            max_threads=max_threads,
        )
        rec_r2 = _read_json(r2_out)
        no_link_r2 = _no_linkage_error(lines_r2, crashes_r2)
        ok_r2 = (
            (not to_r2)
            and no_link_r2
            and bool(rec_r2)
            and rec_r2.get("passed") is False
            and rec_r2.get("is_vanilla_adapter") is True
        )

        # Revert 3: stub ArtynisFrapiBridge#beginItemRenderVanillaBypass -> item render layers regress to Indigo/Indium BlendMode
        rev_item_bypass_jar = make_reverted_kernel_jar(
            "t24_b3_item_bypass",
            ["io/github/lijiahua1024/rotcennoc/kernel/bridge/ArtynisFrapiBridge#beginItemRenderVanillaBypass"],
        )
        r3_out = OUT_ANALYSIS / "t24_b3_reverted_item_bypass_item.json"
        r3_drv = OUT_ANALYSIS / "t24_b3_reverted_item_bypass_driver.json"
        _unlink_if_exists(r3_out, r3_drv)
        rc_r3, to_r3, ms_r3, lines_r3, crashes_r3, log_r3 = launch_game(
            tag="b3_reverted_item_bypass",
            side="client",
            mod_jars=[FORGE_B3_JAR, FABRIC_B3_JAR, WORLD_DRIVER_JAR],
            with_engine=True,
            kernel_jar_override=rev_item_bypass_jar,
            fresh_remapped=True,
            extra_jvm_args=[
                f"-Dartynis.b3.itemOut={r3_out}",
                f"-Dartynis.forgeworld.out={r3_drv}",
                "-Dartynis.forgeworld.ticks=45",
            ],
            max_threads=max_threads,
        )
        rec_r3 = _read_json(r3_out)
        no_link_r3 = _no_linkage_error(lines_r3, crashes_r3)
        ok_r3 = (
            (not to_r3)
            and no_link_r3
            and bool(rec_r3 and rec_r3.get("passed") is True)
            and (not _item_layers_match_forge(forge_item_rec, rec_r3))
        )

        revert_ok = ok_r1 and ok_r2 and ok_r3
        revert_res = {
            "passed": revert_ok,
            "remapper_revert": {"passed": ok_r1, "exit": rc_r1, "elapsed_ms": ms_r1, "record": rec_r1, "log": str(log_r1)},
            "bridge_revert": {"passed": ok_r2, "exit": rc_r2, "elapsed_ms": ms_r2, "record": rec_r2, "log": str(log_r2)},
            "item_bypass_revert": {
                "passed": ok_r3,
                "exit": rc_r3,
                "elapsed_ms": ms_r3,
                "no_linkage_error": no_link_r3,
                "item_record": rec_r3,
                "log": str(log_r3),
            },
        }
        if not revert_ok:
            print(f"[FAIL] B3 revert check did NOT regress as expected: {revert_res}", flush=True)

    return {
        "item": "b3_frapi_model_bridge",
        "expect_fail": expect_fail,
        "passed": main_ok and revert_ok,
        "real_forge_item_baseline": forge_item_baseline,
        "main": {
            "passed": main_ok,
            "exit": rc,
            "elapsed_ms": ms,
            "world_entered": world_ok,
            "item_layers_match_forge": default_item_parity,
            "record": rec,
            "item_record": item_rec,
            "external_renderer": ext_renderer_res,
            "log": str(log_f),
        },
        "revert": revert_res,
    }


def check_nofrapi(*, max_threads: int) -> dict:
    OUT_ANALYSIS.mkdir(parents=True, exist_ok=True)
    stripped_fapi, stripped_ids = build_no_frapi_fapi_jar()

    sides_out: dict[str, dict] = {}
    all_ok = True
    for side in ("server", "client"):
        nf_out = OUT_ANALYSIS / f"t24_nofrapi_{side}.json"
        drv_out = OUT_ANALYSIS / f"t24_nofrapi_{side}_driver.json"
        _unlink_if_exists(nf_out, drv_out)
        rc, to, ms, lines, crashes, log_f = launch_game(
            tag=f"nofrapi_{side}",
            side=side,
            mod_jars=[FORGE_B3_JAR, WORLD_DRIVER_JAR],
            with_engine=True,
            fapi_jar_override=stripped_fapi,
            fresh_remapped=True,
            extra_jvm_args=[
                f"-Dartynis.b3.nofrapiOut={nf_out}",
                f"-Dartynis.forgeworld.out={drv_out}",
                "-Dartynis.forgeworld.ticks=40",
            ],
            max_threads=max_threads,
        )
        rec = _read_json(nf_out)
        drv = _read_json(drv_out)
        world_ok = _world_ok(drv, side)
        no_link = _no_linkage_error(lines, crashes)
        ok = (not to) and rc == 0 and world_ok and no_link and bool(rec and rec.get("passed") is True)
        if not ok:
            all_ok = False
            print(f"[FAIL] No-FRAPI {side} check failed: rc={rc} world_ok={world_ok} no_link={no_link} rec={rec}", flush=True)
            for ln in lines[-50:]:
                print(f"  [NOFRAPI-{side}] " + ln, flush=True)
        sides_out[side] = {
            "passed": ok,
            "exit": rc,
            "elapsed_ms": ms,
            "world_entered": world_ok,
            "no_linkage_error": no_link,
            "record": rec,
            "log": str(log_f),
        }

    return {
        "item": "b3_no_frapi_startup_and_world",
        "passed": all_ok,
        "stripped_submods": stripped_ids,
        "sides": sides_out,
    }


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--items", default="b1,render_mod,b3,nofrapi")
    parser.add_argument("--expect-fail", action="store_true")
    parser.add_argument("--verify-reverts", action="store_true")
    parser.add_argument("--skip-build", action="store_true")
    parser.add_argument("--out", default="")
    parser.add_argument("--max-threads", type=int, default=default_max_threads())
    parser.add_argument("--low-priority", action=argparse.BooleanOptionalAction, default=default_low_priority())
    args = parser.parse_args()

    wanted_list = [x.strip() for x in args.items.split(",") if x.strip()]
    wanted_set = set(wanted_list)
    if not args.skip_build:
        ensure_task24_testmods_built(args.low_priority, wanted_set)

    results: dict[str, dict] = {}
    all_ok = True
    for item in wanted_list:
        if item == "b1":
            r = check_b1(expect_fail=args.expect_fail, verify_reverts=args.verify_reverts, max_threads=args.max_threads)
        elif item == "render_mod":
            r = check_render_mod(expect_fail=args.expect_fail, verify_reverts=args.verify_reverts, max_threads=args.max_threads)
        elif item == "b3":
            r = check_b3(expect_fail=args.expect_fail, verify_reverts=args.verify_reverts, max_threads=args.max_threads)
        elif item == "nofrapi":
            r = check_nofrapi(max_threads=args.max_threads)
        else:
            raise ValueError(f"Unknown --items entry: {item}")
        results[item] = r
        all_ok = all_ok and r["passed"]

    summary = {
        "passed": all_ok,
        "expect_fail": args.expect_fail,
        "verify_reverts": args.verify_reverts,
        "results": results,
    }
    out_path = Path(args.out) if args.out else (OUT_ANALYSIS / "task24_repros.json")
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(json.dumps(summary, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")

    print("\n================ TASK 24 REPRO SUMMARY ================")
    for k, v in results.items():
        print(f"  {k:20s}: passed={v['passed']}")
    print(f"  Written -> {out_path}", flush=True)
    sys.exit(0 if all_ok else 1)


if __name__ == "__main__":
    main()
