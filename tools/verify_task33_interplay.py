"""Task 33 Interplay round-2 live KnotServer and Real Forge 47.4.32 verification script."""

from __future__ import annotations

import json
import os
import shutil
import sys
from pathlib import Path

from env_utils import default_max_threads, java17_exe, javac17_exe, run_subprocess
from verify_fabric_api import CACHE, ROOT
from verify_task07_c1_c2_c4 import launch_fabric_server, launch_real_forge_server

OUT_ANALYSIS = CACHE / "analysis" / "task33_interplay.json"
OUT_LOGS = CACHE / "logs" / "task33-interplay"
JARS_DIR = CACHE / "t33-interplay-jars"
BUILD_DIR = CACHE / "t33-interplay-builder"


def _find_jar(root: Path, pattern: str) -> Path:
    matches = sorted(root.rglob(pattern))
    if not matches:
        raise FileNotFoundError(f"Could not find {pattern} under {root}")
    return matches[0]


def build_synthetic_jars() -> None:
    asm_jar = _find_jar(CACHE / "forge-client" / "libraries", "asm-9.*.jar")
    asm_tree_jar = _find_jar(CACHE / "forge-client" / "libraries", "asm-tree-9.*.jar")
    forge_univ = _find_jar(CACHE / "forge-client" / "libraries", "forge-1.20.1-47.4.32-universal.jar")

    if BUILD_DIR.exists():
        shutil.rmtree(BUILD_DIR)
    BUILD_DIR.mkdir(parents=True, exist_ok=True)
    if JARS_DIR.exists():
        shutil.rmtree(JARS_DIR)
    JARS_DIR.mkdir(parents=True, exist_ok=True)

    cp = os.pathsep.join([str(asm_jar), str(asm_tree_jar)])
    src = ROOT / "tools" / "java" / "Task33InterplayJarBuilder.java"
    run_subprocess([javac17_exe(), "-encoding", "UTF-8", "-cp", cp, "-d", str(BUILD_DIR), str(src)], check=True)
    run_subprocess(
        [java17_exe(), "-cp", os.pathsep.join([str(BUILD_DIR), cp]), "Task33InterplayJarBuilder", str(JARS_DIR), str(forge_univ)],
        check=True,
    )


def _copy_log(src: Path, name: str) -> None:
    OUT_LOGS.mkdir(parents=True, exist_ok=True)
    if src.is_file():
        shutil.copy2(src, OUT_LOGS / name)


def main() -> int:
    max_threads = default_max_threads()
    build_synthetic_jars()

    d1_fabshadow = JARS_DIR / "t33_interplay_d1_fabshadow.jar"
    d1_connmod = JARS_DIR / "t33_interplay_d1_connmod.jar"
    d2_faba = JARS_DIR / "t33_interplay_d2_faba.jar"
    d2_fabb = JARS_DIR / "t33_interplay_d2_fabb.jar"
    d4_fab_shared = JARS_DIR / "t33_interplay_d4_fab_shared.jar"
    d4_forge_shared = JARS_DIR / "t33_interplay_d4_forge_shared.jar"
    d4_cp_forge = JARS_DIR / "t33_interplay_d4_cp_forge.jar"
    d4_cp_provides = JARS_DIR / "t33_interplay_d4_cp_provides.jar"
    d5_fab_prelib = JARS_DIR / "t33_interplay_d5_fab_prelib.jar"
    d5_forge_prelib = JARS_DIR / "t33_interplay_d5_forge_prelib.jar"
    d5_mod = JARS_DIR / "t33_interplay_d5_mod.jar"
    clean_d32_fab = JARS_DIR / "t33_interplay_clean_d32_fab.jar"
    clean_d32_forge = JARS_DIR / "t33_interplay_clean_d32_forge.jar"

    results: dict[str, dict] = {}

    # 1. Defect 1: Real Forge 47.4.32 standard answer + Artynis KnotServer with colliding Fabric shared.mixins.json
    rc_rf1, _, _, lines_rf1, log_rf1 = launch_real_forge_server(
        tag="t33_interplay_d1_real_forge",
        run_dir=CACHE / "t33-runs" / "d1_rf",
        forge_mod_jars=[d1_connmod],
        extra_jvm_args=[],
        max_threads=max_threads,
        timeout_s=180,
        stop_on_done=True,
    )
    _copy_log(log_rf1, "t33_d1_real_forge.log")
    rf1_hit = any("[T33Interplay-D1-ConnMixin] hit=true" in ln for ln in lines_rf1)

    rc_k1, to_k1, _, lines_k1, log_k1 = launch_fabric_server(
        tag="t33_interplay_d1_knot",
        run_dir=CACHE / "t33-runs" / "d1_knot",
        forge_mod_jars=[d1_connmod],
        extra_jvm_args=[],
        extra_fabric_jars=[d1_fabshadow],
        remapped_dir=CACHE / "t33-runs" / "d1_remapped",
        max_threads=max_threads,
        timeout_s=180,
        stop_on_done=True,
    )
    _copy_log(log_k1, "t33_d1_knot.log")
    k1_hit = any("[T33Interplay-D1-ConnMixin] hit=true" in ln for ln in lines_k1)
    results["t33_interplay_d1_connector_mixin_collision"] = {
        "real_forge_rc": rc_rf1,
        "real_forge_hit": rf1_hit,
        "knot_rc": rc_k1,
        "knot_timeout": to_k1,
        "knot_hit": k1_hit,
        "passed": (rc_rf1 == 0 and rf1_hit and rc_k1 == 0 and not to_k1 and k1_hit),
    }

    # 2. Defect 2: Multi-Fabric D28 merge preserving private static fields, <clinit>, colliding private field names, and synthetic bridge
    rc_k2, to_k2, _, lines_k2, log_k2 = launch_fabric_server(
        tag="t33_interplay_d2_knot",
        run_dir=CACHE / "t33-runs" / "d2_knot",
        forge_mod_jars=[],
        extra_jvm_args=[],
        extra_fabric_jars=[d2_faba, d2_fabb],
        remapped_dir=CACHE / "t33-runs" / "d2_remapped",
        max_threads=max_threads,
        timeout_s=180,
        stop_on_done=True,
    )
    _copy_log(log_k2, "t33_d2_knot.log")
    d2_a_ok = any("[T33Interplay-D2-FabA] faba_clinit:slotA" in ln for ln in lines_k2)
    d2_b_ok = any("[T33Interplay-D2-FabB] val=99" in ln for ln in lines_k2)
    results["t33_interplay_d2_d28_private_static_and_bridge"] = {
        "knot_rc": rc_k2,
        "knot_timeout": to_k2,
        "faba_ok": d2_a_ok,
        "fabb_ok": d2_b_ok,
        "passed": (rc_k2 == 0 and not to_k2 and d2_a_ok and d2_b_ok),
    }

    # 3. Defect 4: CompatManager loader-specific version lookup under shared mod ID + Fabric 'provides' alias
    rc_k4, to_k4, _, lines_k4, log_k4 = launch_fabric_server(
        tag="t33_interplay_d4_knot",
        run_dir=CACHE / "t33-runs" / "d4_knot",
        forge_mod_jars=[d4_forge_shared, d4_cp_forge, d4_cp_provides],
        extra_jvm_args=[],
        extra_fabric_jars=[d4_fab_shared],
        remapped_dir=CACHE / "t33-runs" / "d4_remapped",
        max_threads=max_threads,
        timeout_s=180,
        stop_on_done=True,
    )
    _copy_log(log_k4, "t33_d4_knot.log")
    d4_forge_cp = any("[T33Interplay-D4-ForgeCompat] active=true" in ln for ln in lines_k4)
    d4_provides_cp = any("[T33Interplay-D4-ProvidesCompat] active=true" in ln for ln in lines_k4)
    results["t33_interplay_d4_compat_loader_version_and_provides"] = {
        "knot_rc": rc_k4,
        "knot_timeout": to_k4,
        "forge_compat_active": d4_forge_cp,
        "provides_compat_active": d4_provides_cp,
        "passed": (rc_k4 == 0 and not to_k4 and d4_forge_cp and d4_provides_cp),
    }

    # 4. Defect 5: Real Forge 47.4.32 standard answer + Artynis KnotServer for D17 + external coremod stacking & pre-installed library AT
    expected_d5 = "[T33Interplay-D5] f2m=true delta=17 cloneable=true vault=vault_mutated_ok"
    rc_rf5, _, _, lines_rf5, log_rf5 = launch_real_forge_server(
        tag="t33_interplay_d5_real_forge",
        run_dir=CACHE / "t33-runs" / "d5_rf",
        forge_mod_jars=[d5_forge_prelib, d5_mod],
        extra_jvm_args=[],
        max_threads=max_threads,
        timeout_s=180,
        stop_on_done=True,
    )
    _copy_log(log_rf5, "t33_d5_real_forge.log")
    rf5_lines = [ln.strip() for ln in lines_rf5 if "[T33Interplay-D5]" in ln]
    rf5_ok = any(expected_d5 in ln for ln in lines_rf5)

    rc_k5, to_k5, _, lines_k5, log_k5 = launch_fabric_server(
        tag="t33_interplay_d5_knot",
        run_dir=CACHE / "t33-runs" / "d5_knot",
        forge_mod_jars=[d5_forge_prelib, d5_mod],
        extra_jvm_args=[],
        extra_fabric_jars=[d5_fab_prelib],
        remapped_dir=CACHE / "t33-runs" / "d5_remapped",
        max_threads=max_threads,
        timeout_s=180,
        stop_on_done=True,
    )
    _copy_log(log_k5, "t33_d5_knot.log")
    k5_lines = [ln.strip() for ln in lines_k5 if "[T33Interplay-D5]" in ln]
    k5_ok = any(expected_d5 in ln for ln in lines_k5)
    results["t33_interplay_d5_coremod_stacking_and_prelib_at"] = {
        "real_forge_rc": rc_rf5,
        "real_forge_matched": rf5_ok,
        "real_forge_probe_lines": rf5_lines,
        "knot_rc": rc_k5,
        "knot_timeout": to_k5,
        "knot_matched": k5_ok,
        "knot_probe_lines": k5_lines,
        "passed": (rc_rf5 == 0 and rf5_ok and rc_k5 == 0 and not to_k5 and k5_ok),
    }

    # 5. Clean path: D32 pack-origin recipe condition isolation (Fabric pack ignores Forge conditions vs Forge pack enforces Forge conditions)
    rc_rf_c, _, _, lines_rf_c, log_rf_c = launch_real_forge_server(
        tag="t33_interplay_clean_d32_real_forge",
        run_dir=CACHE / "t33-runs" / "clean_d32_rf",
        forge_mod_jars=[clean_d32_forge],
        extra_jvm_args=[],
        max_threads=max_threads,
        timeout_s=180,
        stop_on_done=True,
    )
    _copy_log(log_rf_c, "t33_clean_d32_real_forge.log")
    rf_c_ok = any("[T33Interplay-Clean-D32] fab_present=false forge_present=false" in ln for ln in lines_rf_c)

    rc_k_c, to_k_c, _, lines_k_c, log_k_c = launch_fabric_server(
        tag="t33_interplay_clean_d32_knot",
        run_dir=CACHE / "t33-runs" / "clean_d32_knot",
        forge_mod_jars=[clean_d32_forge],
        extra_jvm_args=[],
        extra_fabric_jars=[clean_d32_fab],
        remapped_dir=CACHE / "t33-runs" / "clean_d32_remapped",
        max_threads=max_threads,
        timeout_s=180,
        stop_on_done=True,
    )
    _copy_log(log_k_c, "t33_clean_d32_knot.log")
    k_c_ok = any("[T33Interplay-Clean-D32] fab_present=true forge_present=false" in ln for ln in lines_k_c)
    results["t33_interplay_clean_d32_pack_origin_recipe_conditions"] = {
        "real_forge_rc": rc_rf_c,
        "real_forge_forge_cond_skipped": rf_c_ok,
        "knot_rc": rc_k_c,
        "knot_timeout": to_k_c,
        "knot_fab_kept_and_forge_skipped": k_c_ok,
        "passed": (rc_rf_c == 0 and rf_c_ok and rc_k_c == 0 and not to_k_c and k_c_ok),
    }

    all_passed = all(v["passed"] for v in results.values())
    OUT_ANALYSIS.parent.mkdir(parents=True, exist_ok=True)
    OUT_ANALYSIS.write_text(json.dumps({"all_passed": all_passed, "scenarios": results}, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({"all_passed": all_passed, "scenarios": results}, indent=2))
    return 0 if all_passed else 1


if __name__ == "__main__":
    sys.exit(main())
