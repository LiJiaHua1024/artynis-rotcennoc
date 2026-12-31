"""Task 26 (cache direction): end-to-end player & runtime cache verification under KnotServer.

Runs all scenarios without short-circuiting so a single failing CI run records every defect's
reproduction outcome alongside clean-path parity and second-launch reuse checks:
  1. clean_player_first_and_second_launch_parity (clean path: first-launch provision, dev-vs-player
     per-class SHA-256 parity via verify_task19_cache_parity.py, second-launch VERIFY_OK reuse)
  2. t26_cache_e2_stale_sponge_locals_eviction (Defect C5)
  3. t26_cache_e3_jij_corrupted_same_size_recovery (Defect C4)
  4. t26_cache_e1_player_corrupt_manifest_and_stale_remapped (Defect C1)
"""

from __future__ import annotations

import argparse
import json
import os
import shutil
import subprocess
import sys
import zipfile
from pathlib import Path

from env_utils import javac17_exe, run_subprocess
from verify_fabric_api import get_fabric_classpath
from verify_task19_player import (
    MANIFEST_NAME,
    PLAYER_CACHE_NAME,
    _rmtree_retry,
    launch_player,
    parse_provision,
    require_jars,
    sha256_file,
    stage_player_run,
    world_entered,
)

ROOT = Path(__file__).resolve().parent.parent
CACHE = ROOT / ".cache"
OUT_DIR = ROOT / "task26-cache-out"


def build_early_locals_polluting_fabric_probe_jar(work_dir: Path) -> Path:
    """Compile a minimal Fabric mod whose IMixinConfigPlugin sorts before artynis_rotcennoc.

    During MixinProcessor.selectConfigs(), EarlyLocalsPollutingPlugin.onLoad() runs before
    ArtynisEarlyPlugin.onLoad() and populates Sponge Mixin's static Locals.calculatedLocalVariables
    cache for DedicatedServer.initServer (net/minecraft/class_3176.method_3823()Z) from pre-patch
    vanilla bytecode. When ArtynisPatchInstaller replaces method_3823()Z with Forge's patched
    MethodNode without evicting Locals.calculatedLocalVariables, EarlyPreparedMixin's
    @ModifyVariable injection hits stale LabelNode ranges in Locals.getLocalsAt and crashes startup.
    """
    src_dir = work_dir / "probe_src"
    cls_dir = work_dir / "probe_cls"
    pkg_dir = src_dir / "com" / "example" / "t26cache"
    pkg_dir.mkdir(parents=True, exist_ok=True)
    cls_dir.mkdir(parents=True, exist_ok=True)

    plugin_file = pkg_dir / "EarlyLocalsPollutingPlugin.java"
    plugin_file.write_text(
        """package com.example.t26cache;

import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;
import org.spongepowered.asm.service.MixinService;
import org.spongepowered.asm.util.Locals;

import java.util.List;
import java.util.Set;

public final class EarlyLocalsPollutingPlugin implements IMixinConfigPlugin {
    @Override
    public void onLoad(String mixinPackage) {
        try {
            ClassNode cn = MixinService.getService().getBytecodeProvider().getClassNode("net/minecraft/class_3176");
            for (MethodNode mn : cn.methods) {
                if ("method_3823".equals(mn.name) && "()Z".equals(mn.desc)) {
                    Locals.getGeneratedLocalVariableTable(cn, mn);
                }
            }
        } catch (Exception e) {
            throw new RuntimeException("EarlyLocalsPollutingPlugin failed to inspect class_3176", e);
        }
    }

    @Override public String getRefMapperConfig() { return null; }
    @Override public boolean shouldApplyMixin(String targetClassName, String mixinClassName) { return true; }
    @Override public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {}
    @Override public List<String> getMixins() { return null; }
    @Override public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}
    @Override public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}
}
""",
        encoding="utf-8",
    )

    mixin_file = pkg_dir / "EarlyPreparedMixin.java"
    mixin_file.write_text(
        """package com.example.t26cache;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(targets = "net.minecraft.class_3176", remap = false)
public abstract class EarlyPreparedMixin {
    @ModifyVariable(method = "method_3823()Z", at = @At("STORE"), ordinal = 0, remap = false)
    private Thread t26ObserveConsoleThread(Thread consoleThread) {
        return consoleThread;
    }
}
""",
        encoding="utf-8",
    )

    cp_entries, _ = get_fabric_classpath("server")
    run_subprocess(
        [
            javac17_exe(),
            "-proc:none",
            "-encoding",
            "UTF-8",
            "-cp",
            os.pathsep.join(cp_entries),
            "-d",
            str(cls_dir),
            str(plugin_file),
            str(mixin_file),
        ],
        check=True,
    )

    fabric_mod_json = {
        "schemaVersion": 1,
        "id": "aaa_t26_cache_probe",
        "version": "0.1.0",
        "name": "T26 Cache Early Sponge Locals Probe",
        "environment": "*",
        "mixins": ["aaa_t26_cache_probe.mixins.json"],
    }
    mixins_json = {
        "required": True,
        "minVersion": "0.8",
        "package": "com.example.t26cache",
        "plugin": "com.example.t26cache.EarlyLocalsPollutingPlugin",
        "compatibilityLevel": "JAVA_17",
        "mixins": ["EarlyPreparedMixin"],
        "injectors": {"defaultRequire": 1},
    }

    jar_path = work_dir / "aaa_t26_cache_probe-0.1.0.jar"
    with zipfile.ZipFile(jar_path, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        zf.writestr("fabric.mod.json", json.dumps(fabric_mod_json, indent=2))
        zf.writestr("aaa_t26_cache_probe.mixins.json", json.dumps(mixins_json, indent=2))
        for cls_file in sorted((cls_dir / "com" / "example" / "t26cache").glob("*.class")):
            zf.write(cls_file, f"com/example/t26cache/{cls_file.name}")
    return jar_path


def build_jij_container_forge_library_jar(work_dir: Path) -> tuple[Path, str]:
    """Build a GAMELIBRARY jar embedding an inner Jar-in-Jar library archive."""
    src_dir = work_dir / "jij_src"
    cls_dir = work_dir / "jij_cls"
    pkg_dir = src_dir / "com" / "example" / "t26jij"
    pkg_dir.mkdir(parents=True, exist_ok=True)
    cls_dir.mkdir(parents=True, exist_ok=True)

    marker_java = pkg_dir / "T26JijMarker.java"
    marker_java.write_text(
        "package com.example.t26jij;\npublic final class T26JijMarker {}\n",
        encoding="utf-8",
    )
    run_subprocess(
        [javac17_exe(), "-proc:none", "-encoding", "UTF-8", "-d", str(cls_dir), str(marker_java)],
        check=True,
    )

    inner_jar = work_dir / "t26-inner-lib-1.0.0.jar"
    with zipfile.ZipFile(inner_jar, "w", compression=zipfile.ZIP_STORED) as zf:
        zf.writestr("META-INF/MANIFEST.MF", "Manifest-Version: 1.0\nFMLModType: GAMELIBRARY\n\n")
        zf.write(
            cls_dir / "com" / "example" / "t26jij" / "T26JijMarker.class",
            "com/example/t26jij/T26JijMarker.class",
        )
    inner_sha = sha256_file(inner_jar)

    jarjar_meta = {
        "jars": [
            {
                "identifier": {"group": "com.example.t26cache", "artifact": "t26-inner-lib"},
                "version": {"range": "[1.0.0,2.0.0)", "artifactVersion": "1.0.0"},
                "path": "META-INF/jarjar/t26-inner-lib-1.0.0.jar",
                "isObfuscated": False,
            }
        ]
    }
    outer_jar = work_dir / "t26-jij-holder-0.1.0.jar"
    with zipfile.ZipFile(outer_jar, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        zf.writestr("META-INF/MANIFEST.MF", "Manifest-Version: 1.0\nFMLModType: GAMELIBRARY\n\n")
        zf.writestr("META-INF/jarjar/metadata.json", json.dumps(jarjar_meta, indent=2))
        zf.write(inner_jar, "META-INF/jarjar/t26-inner-lib-1.0.0.jar")
    return outer_jar, inner_sha


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--work-dir", default="/tmp/task26-cache-e2e")
    parser.add_argument("--out", default=str(OUT_DIR / "report.json"))
    args = parser.parse_args()

    require_jars()
    work_dir = Path(args.work_dir).resolve()
    out_path = Path(args.out).resolve()
    if work_dir.exists():
        _rmtree_retry(work_dir)
    work_dir.mkdir(parents=True, exist_ok=True)
    out_path.parent.mkdir(parents=True, exist_ok=True)

    scenarios: dict[str, dict] = {}
    all_ok = True

    def record(name: str, ok: bool, detail: dict) -> None:
        nonlocal all_ok
        scenarios[name] = {"passed": ok, **detail}
        if not ok:
            all_ok = False
        print(f"[task26-cache] {name}: passed={ok}", flush=True)

    # ---- Clean Path Audit: Fresh player provision + dev parity + second-launch reuse ----
    run_dir = work_dir / "player_run"
    stage_player_run(run_dir)
    r_fresh = launch_player("t26_fresh_server", run_dir, "server", ticks=20, timeout_s=600)
    cache_dir = run_dir / PLAYER_CACHE_NAME
    p_fresh = parse_provision(r_fresh["lines"])
    fresh_ok = (
        not r_fresh["timed_out"]
        and r_fresh["exit_code"] == 0
        and world_entered(r_fresh)
        and p_fresh["provision_done"] is not None
        and (cache_dir / MANIFEST_NAME).is_file()
    )

    parity_json = out_path.parent / "parity.json"
    parity_ok = False
    parity_summary = {}
    if fresh_ok and CACHE.is_dir():
        pr = subprocess.run(
            [
                sys.executable,
                str(ROOT / "tools" / "verify_task19_cache_parity.py"),
                "--dev-cache",
                str(CACHE),
                "--player-cache",
                str(cache_dir),
                "--out",
                str(parity_json),
            ],
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
        )
        if parity_json.is_file():
            pdata = json.loads(parity_json.read_text(encoding="utf-8"))
            parity_ok = pr.returncode == 0 and bool(pdata.get("passed"))
            parity_summary = pdata.get("summary") or {}

    tracked_client = cache_dir / "forge-client/libraries/net/minecraftforge/forge/1.20.1-47.4.32/forge-1.20.1-47.4.32-client.jar"
    mtime_before = tracked_client.stat().st_mtime_ns if tracked_client.is_file() else -1
    r_reuse = launch_player("t26_second_reuse", run_dir, "server", ticks=20, timeout_s=300)
    p_reuse = parse_provision(r_reuse["lines"])
    mtime_after = tracked_client.stat().st_mtime_ns if tracked_client.is_file() else -2
    reuse_ok = (
        not r_reuse["timed_out"]
        and r_reuse["exit_code"] == 0
        and world_entered(r_reuse)
        and p_reuse["verify_ok"] is not None
        and p_reuse["provision_done"] is None
        and mtime_before == mtime_after
    )
    record(
        "clean_player_first_and_second_launch_parity",
        fresh_ok and parity_ok and reuse_ok,
        {
            "fresh_ok": fresh_ok,
            "parity_ok": parity_ok,
            "parity_summary": parity_summary,
            "second_launch_reuse_ok": reuse_ok,
            "verify_ok": p_reuse["verify_ok"],
        },
    )

    # Snapshot healthy .artynis-cache so scenarios E2 and E3 run quickly without re-downloading Forge
    healthy_cache_backup = work_dir / "healthy_cache_backup"
    if cache_dir.is_dir():
        shutil.copytree(cache_dir, healthy_cache_backup)

    # ---- Scenario E2 (Defect C5): Early IMixinConfigPlugin populates Locals.calculatedLocalVariables ----
    e2_dir = work_dir / "e2_stale_locals"
    stage_player_run(e2_dir)
    if healthy_cache_backup.is_dir():
        shutil.copytree(healthy_cache_backup, e2_dir / PLAYER_CACHE_NAME)
    probe_jar = build_early_locals_polluting_fabric_probe_jar(work_dir)
    shutil.copy2(probe_jar, e2_dir / "mods" / probe_jar.name)

    r_e2 = launch_player("t26_e2_stale_sponge_locals", e2_dir, "server", ticks=20, timeout_s=300)
    e2_ok = (
        not r_e2["timed_out"]
        and r_e2["exit_code"] == 0
        and world_entered(r_e2)
    )
    record(
        "t26_cache_e2_stale_sponge_locals_eviction",
        e2_ok,
        {
            "exit_code": r_e2["exit_code"],
            "world_entered": world_entered(r_e2),
            "error_lines": [
                ln for ln in r_e2["lines"]
                if any(k in ln for k in ("NullPointerException", "Locals.getLocalsAt", "MixinApplyError", "InvalidInjectionException", "Exception"))
            ][-12:],
            "log": r_e2["log_file"],
        },
    )

    # ---- Scenario E3 (Defect C4): Same-size in-place corrupted cached JiJ jar recovery ----
    e3_dir = work_dir / "e3_jij_corrupt"
    stage_player_run(e3_dir)
    if healthy_cache_backup.is_dir():
        shutil.copytree(healthy_cache_backup, e3_dir / PLAYER_CACHE_NAME)
    outer_jij_jar, expected_inner_sha = build_jij_container_forge_library_jar(work_dir)
    shutil.copy2(outer_jij_jar, e3_dir / "mods" / outer_jij_jar.name)

    r_e3_first = launch_player("t26_e3_jij_first", e3_dir, "server", ticks=20, timeout_s=300)
    jij_dir = e3_dir / PLAYER_CACHE_NAME / "remapped" / "jij"
    jij_files = sorted(jij_dir.glob("*t26-inner-lib*.jar")) if jij_dir.is_dir() else []
    e3_seeded = (
        not r_e3_first["timed_out"]
        and r_e3_first["exit_code"] == 0
        and world_entered(r_e3_first)
        and len(jij_files) == 1
    )
    e3_recovered = False
    e3_sha_restored = False
    r_e3_second_rc = -1
    r_e3_second_err: list[str] = []
    if jij_files:
        target_jij = jij_files[0]
        orig_len = target_jij.stat().st_size
        target_jij.write_bytes(b"\x55" * orig_len)
        r_e3_second = launch_player("t26_e3_jij_corrupted_relaunch", e3_dir, "server", ticks=20, timeout_s=300)
        r_e3_second_rc = r_e3_second["exit_code"]
        e3_sha_restored = target_jij.is_file() and sha256_file(target_jij) == expected_inner_sha
        e3_recovered = (
            e3_seeded
            and not r_e3_second["timed_out"]
            and r_e3_second["exit_code"] == 0
            and world_entered(r_e3_second)
            and e3_sha_restored
        )
        r_e3_second_err = [
            ln for ln in r_e3_second["lines"]
            if any(k in ln for k in ("ZipException", "ArtynisPatchInstaller failed", "Exception"))
        ][-12:]
    record(
        "t26_cache_e3_jij_corrupted_same_size_recovery",
        e3_recovered,
        {
            "seeded_ok": e3_seeded,
            "relaunch_exit_code": r_e3_second_rc,
            "sha256_restored": e3_sha_restored,
            "error_lines": r_e3_second_err,
        },
    )

    # ---- Scenario E1 (Defect C1): Corrupted manifest schema/fields + stale remapped/ cleanup ----
    stale_sentinel = cache_dir / "remapped" / "t26-stale-sentinel.jar"
    stale_sentinel.parent.mkdir(parents=True, exist_ok=True)
    stale_sentinel.write_bytes(b"stale-remapped-artifact")
    (cache_dir / MANIFEST_NAME).write_text(
        json.dumps(
            {
                "schema": 1,
                "mc_version": "1.20.1",
                "forge_version": "47.4.32",
                "files": [{}],
            }
        ),
        encoding="utf-8",
    )
    r_e1 = launch_player("t26_e1_corrupt_manifest_relaunch", run_dir, "server", ticks=20, timeout_s=600)
    p_e1 = parse_provision(r_e1["lines"])
    sentinel_removed = not stale_sentinel.exists()
    e1_ok = (
        not r_e1["timed_out"]
        and r_e1["exit_code"] == 0
        and world_entered(r_e1)
        and p_e1["verify_failed"]
        and p_e1["provision_done"] is not None
        and sentinel_removed
    )
    record(
        "t26_cache_e1_player_corrupt_manifest_and_stale_remapped",
        e1_ok,
        {
            "exit_code": r_e1["exit_code"],
            "world_entered": world_entered(r_e1),
            "verify_failed": p_e1["verify_failed"],
            "provision_done": p_e1["provision_done"],
            "stale_remapped_sentinel_removed": sentinel_removed,
            "error_lines": [
                ln for ln in r_e1["lines"]
                if any(k in ln for k in ("NullPointerException", "PROVISION_FAILED", "VERIFY_FAILED", "Exception"))
            ][-12:],
            "log": r_e1["log_file"],
        },
    )

    report = {"passed": all_ok, "scenarios": scenarios}
    out_path.write_text(json.dumps(report, indent=2, ensure_ascii=False), encoding="utf-8")
    print(json.dumps(report, indent=2, ensure_ascii=False), flush=True)
    if not all_ok:
        sys.exit(1)


if __name__ == "__main__":
    main()
