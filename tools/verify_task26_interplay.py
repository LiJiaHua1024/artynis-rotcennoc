"""Task 26 Interplay live KnotServer and Real Forge 47.4.32 verification script."""

from __future__ import annotations

import json
import os
import shutil
import sys
from pathlib import Path

from env_utils import default_max_threads, java17_exe, javac17_exe, run_subprocess
from verify_fabric_api import CACHE, ROOT
from verify_task07_c1_c2_c4 import launch_fabric_server, launch_real_forge_server

OUT_ANALYSIS = CACHE / "analysis" / "task26_interplay.json"
OUT_LOGS = CACHE / "logs" / "task26-interplay"
JARS_DIR = CACHE / "t26-interplay-jars"
BUILD_DIR = CACHE / "t26-interplay-builder"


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
    src = ROOT / "tools" / "java" / "Task26InterplayJarBuilder.java"
    run_subprocess([javac17_exe(), "-encoding", "UTF-8", "-cp", cp, "-d", str(BUILD_DIR), str(src)], check=True)
    run_subprocess(
        [java17_exe(), "-cp", os.pathsep.join([str(BUILD_DIR), cp]), "Task26InterplayJarBuilder", str(JARS_DIR), str(forge_univ)],
        check=True,
    )


def _copy_log(src: Path, name: str) -> None:
    OUT_LOGS.mkdir(parents=True, exist_ok=True)
    if src.is_file():
        shutil.copy2(src, OUT_LOGS / name)


def main() -> int:
    max_threads = default_max_threads()
    build_synthetic_jars()

    mod_a = JARS_DIR / "t26_interplay_mixmod_a.jar"
    mod_b = JARS_DIR / "t26_interplay_mixmod_b.jar"
    fab_shadow = JARS_DIR / "t26_interplay_fab_shadow.jar"
    conn_lib = JARS_DIR / "t26_interplay_forge_connlib.jar"
    cp1 = JARS_DIR / "t26_interplay_compat_1.jar"
    cp2 = JARS_DIR / "t26_interplay_compat_2.jar"
    d28_a = JARS_DIR / "t26_interplay_d28_faba.jar"
    d28_b = JARS_DIR / "t26_interplay_d28_fabb.jar"
    clean_base = JARS_DIR / "t26_interplay_clean_base.jar"
    clean_addon = JARS_DIR / "t26_interplay_clean_addon.jar"

    results: dict[str, dict] = {}

    # 1. Real Forge 47.4.32 standard answer for Defect 1 (mod_a + mod_b)
    rc_rf1, to_rf1, _, lines_rf1, log_rf1 = launch_real_forge_server(
        tag="t26_interplay_d1_real_forge",
        run_dir=CACHE / "t26-runs" / "d1_rf",
        forge_mod_jars=[mod_a, mod_b],
        extra_jvm_args=[],
        max_threads=max_threads,
        timeout_s=180,
        stop_on_done=True,
    )
    _copy_log(log_rf1, "d1_real_forge.log")
    rf1_mixa = any("[T26Interplay-D1-ModA] mixa=hit" in ln for ln in lines_rf1)
    rf1_mixb = any("[T26Interplay-D1-ModB] mixb=hit" in ln for ln in lines_rf1)

    # 2. Artynis KnotServer for Defect 1 (colliding Mixin config, colliding refmap, overlapping GAMELIBRARY connector, colliding compat Mixin configs)
    rc_k1, to_k1, _, lines_k1, log_k1 = launch_fabric_server(
        tag="t26_interplay_d1_knot",
        run_dir=CACHE / "t26-runs" / "d1_knot",
        forge_mod_jars=[mod_a, mod_b, conn_lib, cp1, cp2],
        extra_jvm_args=[],
        extra_fabric_jars=[fab_shadow],
        remapped_dir=CACHE / "t26-runs" / "d1_remapped",
        max_threads=max_threads,
        timeout_s=180,
        stop_on_done=True,
    )
    _copy_log(log_k1, "d1_knot.log")
    k1_mixa = any("[T26Interplay-D1-ModA] mixa=hit" in ln for ln in lines_k1)
    k1_mixb = any("[T26Interplay-D1-ModB] mixb=hit" in ln for ln in lines_k1)
    k1_conn = any("[T26Interplay-Connector] t26.interplay.d1.conn=hit" in ln for ln in lines_k1)
    k1_cp1 = any("[T26Interplay-Compat] t26.interplay.d1.cp1=hit" in ln for ln in lines_k1)
    k1_cp2 = any("[T26Interplay-Compat] t26.interplay.d1.cp2=hit" in ln for ln in lines_k1)
    results["d1_shared_mixin_and_connector"] = {
        "real_forge_rc": rc_rf1,
        "real_forge_mixa_hit": rf1_mixa,
        "real_forge_mixb_hit": rf1_mixb,
        "knot_rc": rc_k1,
        "knot_timeout": to_k1,
        "knot_mixa_hit": k1_mixa,
        "knot_mixb_hit": k1_mixb,
        "knot_connector_hit": k1_conn,
        "knot_compat1_hit": k1_cp1,
        "knot_compat2_hit": k1_cp2,
        "passed": (
            rc_rf1 == 0
            and rf1_mixa
            and rf1_mixb
            and rc_k1 == 0
            and not to_k1
            and k1_mixa
            and k1_mixb
            and k1_conn
            and k1_cp1
            and k1_cp2
        ),
    }

    # 3. Artynis KnotServer for Defect 2 (two Fabric mods colliding on the same net.minecraftforge.* class)
    rc_k2, to_k2, _, lines_k2, log_k2 = launch_fabric_server(
        tag="t26_interplay_d2_d28_multi",
        run_dir=CACHE / "t26-runs" / "d2_knot",
        forge_mod_jars=[],
        extra_jvm_args=[],
        extra_fabric_jars=[d28_a, d28_b],
        remapped_dir=CACHE / "t26-runs" / "d2_remapped",
        max_threads=max_threads,
        timeout_s=180,
        stop_on_done=True,
    )
    _copy_log(log_k2, "d2_knot.log")
    d2_a_ok = any("[T26Interplay-D28-FabA] fabA_ok" in ln for ln in lines_k2)
    d2_b_ok = any("[T26Interplay-D28-FabB] fabB_ok" in ln for ln in lines_k2)
    results["d2_multi_fabric_d28_merge"] = {
        "knot_rc": rc_k2,
        "knot_timeout": to_k2,
        "faba_ok": d2_a_ok,
        "fabb_ok": d2_b_ok,
        "passed": (rc_k2 == 0 and not to_k2 and d2_a_ok and d2_b_ok),
    }

    # 4. Clean paths C1/C2/C3/C4 parity against Real Forge 47.4.32
    rc_rfc, _, _, lines_rfc, log_rfc = launch_real_forge_server(
        tag="t26_interplay_clean_real_forge",
        run_dir=CACHE / "t26-runs" / "clean_rf",
        forge_mod_jars=[clean_addon, clean_base],
        extra_jvm_args=[],
        max_threads=max_threads,
        timeout_s=180,
        stop_on_done=True,
    )
    _copy_log(log_rfc, "clean_real_forge.log")
    rc_kc, to_kc, _, lines_kc, log_kc = launch_fabric_server(
        tag="t26_interplay_clean_knot",
        run_dir=CACHE / "t26-runs" / "clean_knot",
        forge_mod_jars=[clean_addon, clean_base],
        extra_jvm_args=[],
        remapped_dir=CACHE / "t26-runs" / "clean_remapped",
        max_threads=max_threads,
        timeout_s=180,
        stop_on_done=True,
    )
    _copy_log(log_kc, "clean_knot.log")
    expected_clean = "[T26Interplay-Clean] at=at_widened_ok event=1 jij=1.4.0"
    rf_clean_ok = any(expected_clean in ln for ln in lines_rfc)
    k_clean_ok = any(expected_clean in ln for ln in lines_kc)
    k_order = [ln.split("[T26Interplay-Order] ", 1)[1].strip() for ln in lines_kc if "[T26Interplay-Order] " in ln]
    results["clean_cross_mod_at_event_jij_order"] = {
        "real_forge_rc": rc_rfc,
        "real_forge_matched": rf_clean_ok,
        "knot_rc": rc_kc,
        "knot_matched": k_clean_ok,
        "knot_init_order": k_order,
        "passed": (rc_rfc == 0 and rf_clean_ok and rc_kc == 0 and not to_kc and k_clean_ok and k_order == ["base_init", "addon_init"]),
    }

    all_passed = all(v["passed"] for v in results.values())
    OUT_ANALYSIS.parent.mkdir(parents=True, exist_ok=True)
    OUT_ANALYSIS.write_text(json.dumps({"all_passed": all_passed, "scenarios": results}, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({"all_passed": all_passed, "scenarios": results}, indent=2))
    return 0 if all_passed else 1


if __name__ == "__main__":
    sys.exit(main())
