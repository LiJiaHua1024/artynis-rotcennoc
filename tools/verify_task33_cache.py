"""Task 33 (cache direction, Round 2): end-to-end player & runtime cache verification under KnotServer.

Runs all scenarios without short-circuiting so a single failing CI run records every defect's
reproduction outcome alongside clean-path player cache and stamp-reuse checks:
  1. t33_cache_clean_player_verify_and_stamp_reuse (clean path: first-launch player provision,
     dev-vs-player per-class SHA-256 parity, second-launch VERIFY_OK + remap/eventbus/mod stamp reuse)
  2. t33_cache_e1_player_partial_manifest_and_rogue_jar_rejected (Defect D1 under KnotServer)
  3. t33_cache_e2_prelang_sibling_hierarchy_invalidation (Defect D2 under KnotServer)
  4. t33_cache_e3_d28_corrupted_merged_jar_recovery (Defect D3 under KnotServer)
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
OUT_DIR = ROOT / "task33-cache-out"


def _forge_compile_cp() -> str:
    entries: list[str] = []
    fb_cp, _ = get_fabric_classpath("server")
    entries.extend(fb_cp)
    for extra in (
        CACHE / "downloads" / "forge-1.20.1-47.4.32-universal.jar",
        CACHE / "forge-client" / "libraries" / "net" / "minecraftforge" / "eventbus" / "6.2.33" / "eventbus-6.2.33.jar",
        CACHE / "forge-client" / "libraries" / "net" / "minecraftforge" / "fmlcore" / "1.20.1-47.4.32" / "fmlcore-1.20.1-47.4.32.jar",
        CACHE / "forge-client" / "libraries" / "net" / "minecraftforge" / "fmlloader" / "1.20.1-47.4.32" / "fmlloader-1.20.1-47.4.32.jar",
        CACHE / "forge-client" / "libraries" / "net" / "minecraftforge" / "javafmllanguage" / "1.20.1-47.4.32" / "javafmllanguage-1.20.1-47.4.32.jar",
        CACHE / "forge-client" / "libraries" / "net" / "minecraftforge" / "forgespi" / "7.0.1" / "forgespi-7.0.1.jar",
    ):
        if extra.is_file():
            entries.append(str(extra))
    return os.pathsep.join(entries)


def build_e2_prelang_hierarchy_jars(work_dir: Path) -> tuple[Path, Path, Path, Path, Path]:
    """Build jars for Scenario E2 (pre-language sibling hierarchy invalidation):
      - lang_jar: minimal FMLModType=LANGPROVIDER jar triggering pre-language installation path
      - base_v1_jar: FMLModType=GAMELIBRARY where T33BaseEvent extends Object
      - base_v2_jar: FMLModType=GAMELIBRARY where T33BaseEvent extends net.minecraftforge.eventbus.api.Event
      - sub_jar: byte-identical FMLModType=GAMELIBRARY where @Cancelable T33SubEvent extends T33BaseEvent
      - consumer_mod_jar: @Mod("t33_cache_e2_mod") posting T33SubEvent on MinecraftForge.EVENT_BUS
    """
    e2_build = work_dir / "e2_build"
    e2_build.mkdir(parents=True, exist_ok=True)
    cp = _forge_compile_cp()

    # 0. Minimal LANGPROVIDER jar (no IModLanguageProvider service so FML javafml stays untouched)
    lang_src = e2_build / "lang_src" / "com" / "t33cache" / "e2lang"
    lang_cls = e2_build / "lang_cls"
    lang_src.mkdir(parents=True, exist_ok=True)
    lang_cls.mkdir(parents=True, exist_ok=True)
    lang_java = lang_src / "T33LangMarker.java"
    lang_java.write_text("package com.t33cache.e2lang;\npublic final class T33LangMarker {}\n", encoding="utf-8")
    run_subprocess([javac17_exe(), "-proc:none", "-encoding", "UTF-8", "-d", str(lang_cls), str(lang_java)], check=True)
    lang_jar = e2_build / "00_t33_lang_marker-1.0.jar"
    with zipfile.ZipFile(lang_jar, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        zf.writestr("META-INF/MANIFEST.MF", "Manifest-Version: 1.0\nFMLModType: LANGPROVIDER\n\n")
        zf.write(lang_cls / "com" / "t33cache" / "e2lang" / "T33LangMarker.class", "com/t33cache/e2lang/T33LangMarker.class")

    # 1. Base V1 (extends Object)
    b1_src = e2_build / "b1_src" / "com" / "t33cache" / "e2"
    b1_cls = e2_build / "b1_cls"
    b1_src.mkdir(parents=True, exist_ok=True)
    b1_cls.mkdir(parents=True, exist_ok=True)
    b1_java = b1_src / "T33BaseEvent.java"
    b1_java.write_text("package com.t33cache.e2;\npublic class T33BaseEvent {\n    public T33BaseEvent() {}\n}\n", encoding="utf-8")
    run_subprocess([javac17_exe(), "-proc:none", "-encoding", "UTF-8", "-d", str(b1_cls), str(b1_java)], check=True)
    base_v1_jar = e2_build / "a_t33_base_lib-v1.jar"
    with zipfile.ZipFile(base_v1_jar, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        zf.writestr("META-INF/MANIFEST.MF", "Manifest-Version: 1.0\nFMLModType: GAMELIBRARY\n\n")
        zf.write(b1_cls / "com" / "t33cache" / "e2" / "T33BaseEvent.class", "com/t33cache/e2/T33BaseEvent.class")

    # 2. Base V2 (extends net.minecraftforge.eventbus.api.Event)
    b2_src = e2_build / "b2_src" / "com" / "t33cache" / "e2"
    b2_cls = e2_build / "b2_cls"
    b2_src.mkdir(parents=True, exist_ok=True)
    b2_cls.mkdir(parents=True, exist_ok=True)
    b2_java = b2_src / "T33BaseEvent.java"
    b2_java.write_text(
        "package com.t33cache.e2;\n"
        "import net.minecraftforge.eventbus.api.Event;\n"
        "public class T33BaseEvent extends Event {\n"
        "    public T33BaseEvent() { super(); }\n"
        "}\n",
        encoding="utf-8",
    )
    run_subprocess([javac17_exe(), "-proc:none", "-encoding", "UTF-8", "-cp", cp, "-d", str(b2_cls), str(b2_java)], check=True)
    base_v2_jar = e2_build / "a_t33_base_lib-v2.jar"
    with zipfile.ZipFile(base_v2_jar, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        zf.writestr("META-INF/MANIFEST.MF", "Manifest-Version: 1.0\nFMLModType: GAMELIBRARY\n\n")
        zf.write(b2_cls / "com" / "t33cache" / "e2" / "T33BaseEvent.class", "com/t33cache/e2/T33BaseEvent.class")

    # 3. Sub-event library jar (compiled against Base V1 + EventBus @Cancelable, byte-identical across V1 & V2!)
    sub_src = e2_build / "sub_src" / "com" / "t33cache" / "e2"
    sub_cls = e2_build / "sub_cls"
    sub_src.mkdir(parents=True, exist_ok=True)
    sub_cls.mkdir(parents=True, exist_ok=True)
    sub_java = sub_src / "T33SubEvent.java"
    sub_java.write_text(
        "package com.t33cache.e2;\n"
        "import net.minecraftforge.eventbus.api.Cancelable;\n"
        "@Cancelable\n"
        "public class T33SubEvent extends T33BaseEvent {\n"
        "    public T33SubEvent() { super(); }\n"
        "}\n",
        encoding="utf-8",
    )
    run_subprocess(
        [javac17_exe(), "-proc:none", "-encoding", "UTF-8", "-cp", f"{b1_cls}{os.pathsep}{cp}", "-d", str(sub_cls), str(sub_java)],
        check=True,
    )
    sub_jar = e2_build / "z_t33_sub_lib-1.0.jar"
    with zipfile.ZipFile(sub_jar, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        zf.writestr("META-INF/MANIFEST.MF", "Manifest-Version: 1.0\nFMLModType: GAMELIBRARY\n\n")
        zf.write(sub_cls / "com" / "t33cache" / "e2" / "T33SubEvent.class", "com/t33cache/e2/T33SubEvent.class")

    # 4. Consumer Forge @Mod posting T33SubEvent on MinecraftForge.EVENT_BUS (compiled against Base V2 + Sub)
    mod_src = e2_build / "mod_src" / "com" / "t33cache" / "e2mod"
    mod_cls = e2_build / "mod_cls"
    mod_src.mkdir(parents=True, exist_ok=True)
    mod_cls.mkdir(parents=True, exist_ok=True)
    mod_java = mod_src / "T33EventConsumerMod.java"
    mod_java.write_text(
        """package com.t33cache.e2mod;

import com.t33cache.e2.T33SubEvent;
import net.minecraftforge.eventbus.api.BusBuilder;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.common.Mod;

@Mod("t33_cache_e2_mod")
public final class T33EventConsumerMod {
    public T33EventConsumerMod() {
        IEventBus bus = BusBuilder.builder().build();
        bus.addListener(EventPriority.NORMAL, false, T33SubEvent.class, ev -> ev.setCanceled(true));
        T33SubEvent ev = new T33SubEvent();
        if (!ev.isCancelable()) {
            throw new IllegalStateException("T33_E2_STALE_CACHE: T33SubEvent.isCancelable() returned false");
        }
        boolean canceled = bus.post(ev);
        if (!canceled || !ev.isCanceled()) {
            throw new IllegalStateException("T33_E2_STALE_CACHE: T33SubEvent cancellation did not propagate");
        }
        System.out.println("[t33-cache-e2] EVENT_SUBCLASS_SYNTHESIS_OK");
    }
}
""",
        encoding="utf-8",
    )
    run_subprocess(
        [
            javac17_exe(),
            "-proc:none",
            "-encoding",
            "UTF-8",
            "-cp",
            f"{b2_cls}{os.pathsep}{sub_cls}{os.pathsep}{cp}",
            "-d",
            str(mod_cls),
            str(mod_java),
        ],
        check=True,
    )
    mods_toml = """modLoader="javafml"
loaderVersion="[47,)"
license="LGPL-2.1-only"

[[mods]]
modId="t33_cache_e2_mod"
version="1.0.0"
displayName="T33 Cache E2 Consumer Mod"
"""
    consumer_mod_jar = e2_build / "t33_event_consumer_mod-1.0.jar"
    with zipfile.ZipFile(consumer_mod_jar, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        zf.writestr("META-INF/mods.toml", mods_toml)
        for cls_file in sorted((mod_cls / "com" / "t33cache" / "e2mod").glob("*.class")):
            zf.write(cls_file, f"com/t33cache/e2mod/{cls_file.name}")

    return lang_jar, base_v1_jar, base_v2_jar, sub_jar, consumer_mod_jar


def build_e3_d28_fabric_probe_jar(work_dir: Path) -> Path:
    """Build a Fabric mod bundling a colliding net.minecraftforge.api.distmarker.Dist enum
    with an extra helper method t33FabricD28Marker(), plus a ModInitializer verifying that
    ClassLoader.getResourceAsStream('net/minecraftforge/api/distmarker/Dist.class') serves
    the D28-merged bytecode containing both Forge's isClient() and Fabric's t33FabricD28Marker().
    """
    e3_build = work_dir / "e3_build"
    src_dir = e3_build / "src"
    cls_dir = e3_build / "cls"
    dist_pkg = src_dir / "net" / "minecraftforge" / "api" / "distmarker"
    init_pkg = src_dir / "com" / "t33cache" / "e3"
    dist_pkg.mkdir(parents=True, exist_ok=True)
    init_pkg.mkdir(parents=True, exist_ok=True)
    cls_dir.mkdir(parents=True, exist_ok=True)

    dist_java = dist_pkg / "Dist.java"
    dist_java.write_text(
        """package net.minecraftforge.api.distmarker;

public enum Dist {
    CLIENT,
    DEDICATED_SERVER;

    public static String t33FabricD28Marker() {
        return "t33-d28-merged-ok";
    }
}
""",
        encoding="utf-8",
    )

    init_java = init_pkg / "T33D28ProbeInit.java"
    init_java.write_text(
        """package com.t33cache.e3;

import net.fabricmc.api.ModInitializer;
import net.minecraftforge.api.distmarker.Dist;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;

import java.io.InputStream;

public final class T33D28ProbeInit implements ModInitializer {
    @Override
    public void onInitialize() {
        String marker = Dist.t33FabricD28Marker();
        if (!"t33-d28-merged-ok".equals(marker)) {
            throw new IllegalStateException("T33_E3_UNEXPECTED_MARKER: " + marker);
        }
        try (InputStream is = T33D28ProbeInit.class.getClassLoader()
                .getResourceAsStream("net/minecraftforge/api/distmarker/Dist.class")) {
            if (is == null) {
                throw new IllegalStateException("T33_E3_MISSING_DIST_RESOURCE");
            }
            ClassNode cn = new ClassNode();
            new ClassReader(is.readAllBytes()).accept(cn, ClassReader.SKIP_CODE);
            boolean hasForgeIsClient = cn.methods.stream().anyMatch(m -> "isClient".equals(m.name));
            boolean hasFabricMarker = cn.methods.stream().anyMatch(m -> "t33FabricD28Marker".equals(m.name));
            if (!hasForgeIsClient || !hasFabricMarker) {
                throw new IllegalStateException(
                        "T33_E3_CORRUPT_D28_RESOURCE: isClient=" + hasForgeIsClient + " marker=" + hasFabricMarker
                );
            }
        } catch (RuntimeException re) {
            throw re;
        } catch (Exception e) {
            throw new RuntimeException("T33_E3_RESOURCE_READ_FAILED", e);
        }
        System.out.println("[t33-cache-e3] D28_MERGED_RESOURCE_OK");
    }
}
""",
        encoding="utf-8",
    )

    fb_cp, _ = get_fabric_classpath("server")
    run_subprocess(
        [
            javac17_exe(),
            "-proc:none",
            "-encoding",
            "UTF-8",
            "-cp",
            os.pathsep.join(fb_cp),
            "-d",
            str(cls_dir),
            str(dist_java),
            str(init_java),
        ],
        check=True,
    )

    fabric_mod_json = {
        "schemaVersion": 1,
        "id": "t33_cache_e3_d28_probe",
        "version": "1.0.0",
        "name": "T33 Cache E3 D28 Merged Jar Probe",
        "environment": "*",
        "entrypoints": {"main": ["com.t33cache.e3.T33D28ProbeInit"]},
    }
    out_jar = e3_build / "t33_cache_e3_d28_probe-1.0.0.jar"
    with zipfile.ZipFile(out_jar, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        zf.writestr("fabric.mod.json", json.dumps(fabric_mod_json, indent=2))
        zf.write(
            cls_dir / "net" / "minecraftforge" / "api" / "distmarker" / "Dist.class",
            "net/minecraftforge/api/distmarker/Dist.class",
        )
        zf.write(
            cls_dir / "com" / "t33cache" / "e3" / "T33D28ProbeInit.class",
            "com/t33cache/e3/T33D28ProbeInit.class",
        )
    return out_jar


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--work-dir", default="/tmp/task33-cache-e2e")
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
        print(f"[task33-cache] {name}: passed={ok}", flush=True)

    # ---- Scenario 0 (Clean Path): Fresh player provision + parity + second-launch stamp reuse ----
    run_dir = work_dir / "player_clean"
    stage_player_run(run_dir)
    r_fresh = launch_player("t33_cache_fresh_server", run_dir, "server", ticks=20, timeout_s=600)
    cache_dir = run_dir / PLAYER_CACHE_NAME
    p_fresh = parse_provision(r_fresh["lines"])
    fresh_ok = (
        not r_fresh["timed_out"]
        and r_fresh["exit_code"] == 0
        and world_entered(r_fresh)
        and p_fresh["provision_done"] is not None
        and (cache_dir / MANIFEST_NAME).is_file()
    )

    parity_json = out_path.parent / "t33-parity.json"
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

    remap_stamp = cache_dir / "remapped" / "remap.stamp"
    eb_stamp = cache_dir / "remapped" / "eventbus.stamp"
    mod_stamps = sorted((cache_dir / "remapped" / "mods").glob("*.stamp")) if (cache_dir / "remapped" / "mods").is_dir() else []
    remap_mtime_before = remap_stamp.stat().st_mtime_ns if remap_stamp.is_file() else -1
    eb_mtime_before = eb_stamp.stat().st_mtime_ns if eb_stamp.is_file() else -1
    mod_mtime_before = mod_stamps[0].stat().st_mtime_ns if mod_stamps else -1

    r_reuse = launch_player("t33_cache_second_reuse", run_dir, "server", ticks=20, timeout_s=300)
    p_reuse = parse_provision(r_reuse["lines"])
    stamps_reused = (
        remap_mtime_before > 0
        and eb_mtime_before > 0
        and mod_mtime_before > 0
        and remap_stamp.stat().st_mtime_ns == remap_mtime_before
        and eb_stamp.stat().st_mtime_ns == eb_mtime_before
        and mod_stamps[0].stat().st_mtime_ns == mod_mtime_before
    )
    reuse_ok = (
        not r_reuse["timed_out"]
        and r_reuse["exit_code"] == 0
        and world_entered(r_reuse)
        and p_reuse["verify_ok"] is not None
        and p_reuse["provision_done"] is None
        and stamps_reused
    )
    record(
        "t33_cache_clean_player_verify_and_stamp_reuse",
        fresh_ok and parity_ok and reuse_ok,
        {
            "fresh_ok": fresh_ok,
            "parity_ok": parity_ok,
            "parity_summary": parity_summary,
            "second_launch_reuse_ok": reuse_ok,
            "stamps_reused": stamps_reused,
            "verify_ok": p_reuse["verify_ok"],
        },
    )

    healthy_cache_backup = work_dir / "healthy_cache_backup"
    if cache_dir.is_dir():
        shutil.copytree(cache_dir, healthy_cache_backup)

    # ---- Scenario E2 (Defect D2): Pre-language sibling hierarchy update invalidates cached child Event jar ----
    e2_dir = work_dir / "e2_prelang_hierarchy"
    stage_player_run(e2_dir)
    if healthy_cache_backup.is_dir():
        shutil.copytree(healthy_cache_backup, e2_dir / PLAYER_CACHE_NAME)
    lang_jar, base_v1_jar, base_v2_jar, sub_jar, consumer_mod_jar = build_e2_prelang_hierarchy_jars(work_dir)
    shutil.copy2(lang_jar, e2_dir / "mods" / lang_jar.name)
    shutil.copy2(base_v1_jar, e2_dir / "mods" / "a_t33_base_lib-1.0.jar")
    shutil.copy2(sub_jar, e2_dir / "mods" / sub_jar.name)

    r_e2_v1 = launch_player("t33_cache_e2_seed_v1", e2_dir, "server", ticks=20, timeout_s=300)
    e2_v1_ok = not r_e2_v1["timed_out"] and r_e2_v1["exit_code"] == 0 and world_entered(r_e2_v1)

    # Upgrade base library V1 -> V2 (now extends Event) without touching z_t33_sub_lib-1.0.jar, and add consumer mod
    shutil.copy2(base_v2_jar, e2_dir / "mods" / "a_t33_base_lib-1.0.jar")
    shutil.copy2(consumer_mod_jar, e2_dir / "mods" / consumer_mod_jar.name)
    r_e2_v2 = launch_player("t33_cache_e2_upgrade_v2", e2_dir, "server", ticks=20, timeout_s=300)
    e2_marker_seen = any("[t33-cache-e2] EVENT_SUBCLASS_SYNTHESIS_OK" in ln for ln in r_e2_v2["lines"])
    e2_ok = (
        e2_v1_ok
        and not r_e2_v2["timed_out"]
        and r_e2_v2["exit_code"] == 0
        and world_entered(r_e2_v2)
        and e2_marker_seen
    )
    record(
        "t33_cache_e2_prelang_sibling_hierarchy_invalidation",
        e2_ok,
        {
            "seed_v1_ok": e2_v1_ok,
            "upgrade_v2_exit_code": r_e2_v2["exit_code"],
            "upgrade_v2_world_entered": world_entered(r_e2_v2),
            "event_subclass_synthesis_ok": e2_marker_seen,
            "error_lines": [
                ln for ln in r_e2_v2["lines"]
                if any(k in ln for k in ("T33_E2_STALE_CACHE", "ListenerList", "NullPointerException", "Exception", "Error"))
            ][-12:],
            "log": r_e2_v2["log_file"],
        },
    )

    # ---- Scenario E3 (Defect D3): Corrupted d28-merged-collisions jar detected and regenerated ----
    e3_dir = work_dir / "e3_d28_corrupt"
    stage_player_run(e3_dir)
    if healthy_cache_backup.is_dir():
        shutil.copytree(healthy_cache_backup, e3_dir / PLAYER_CACHE_NAME)
    d28_probe_jar = build_e3_d28_fabric_probe_jar(work_dir)
    shutil.copy2(d28_probe_jar, e3_dir / "mods" / d28_probe_jar.name)

    r_e3_first = launch_player("t33_cache_e3_d28_seed", e3_dir, "server", ticks=20, timeout_s=300)
    remapped_dir = e3_dir / PLAYER_CACHE_NAME / "remapped"
    d28_jars = sorted(remapped_dir.glob("d28-merged-collisions-*.jar")) if remapped_dir.is_dir() else []
    e3_seeded = (
        not r_e3_first["timed_out"]
        and r_e3_first["exit_code"] == 0
        and world_entered(r_e3_first)
        and len(d28_jars) == 1
    )
    e3_recovered = False
    e3_sha_restored = False
    e3_second_rc = -1
    e3_err_lines: list[str] = []
    if d28_jars:
        target_d28 = d28_jars[0]
        expected_d28_sha = sha256_file(target_d28)
        orig_size = target_d28.stat().st_size
        target_d28.write_bytes(b"\x5A" * orig_size)
        r_e3_second = launch_player("t33_cache_e3_d28_corrupted_relaunch", e3_dir, "server", ticks=20, timeout_s=300)
        e3_second_rc = r_e3_second["exit_code"]
        e3_sha_restored = target_d28.is_file() and sha256_file(target_d28) == expected_d28_sha
        e3_marker_seen = any("[t33-cache-e3] D28_MERGED_RESOURCE_OK" in ln for ln in r_e3_second["lines"])
        e3_recovered = (
            e3_seeded
            and not r_e3_second["timed_out"]
            and r_e3_second["exit_code"] == 0
            and world_entered(r_e3_second)
            and e3_sha_restored
            and e3_marker_seen
        )
        e3_err_lines = [
            ln for ln in r_e3_second["lines"]
            if any(k in ln for k in ("T33_E3_", "ZipException", "Exception", "Error"))
        ][-12:]
    record(
        "t33_cache_e3_d28_corrupted_merged_jar_recovery",
        e3_recovered,
        {
            "seeded_ok": e3_seeded,
            "relaunch_exit_code": e3_second_rc,
            "sha256_restored": e3_sha_restored,
            "error_lines": e3_err_lines,
        },
    )

    # ---- Scenario E1 (Defect D1): Partial manifest omitting tampered required file + rogue jar under forge-client/ ----
    e1_dir = work_dir / "e1_partial_and_rogue"
    stage_player_run(e1_dir)
    if healthy_cache_backup.is_dir():
        shutil.copytree(healthy_cache_backup, e1_dir / PLAYER_CACHE_NAME)
    e1_cache = e1_dir / PLAYER_CACHE_NAME
    e1_manifest_path = e1_cache / MANIFEST_NAME

    omitted_rel = "forge-client/libraries/net/minecraft/client/1.20.1-20230612.114412/client-1.20.1-20230612.114412-mappings.txt"
    rogue_file = e1_cache / "forge-client" / "libraries" / "com" / "t33cache" / "rogue" / "1.0" / "rogue-1.0.jar"
    e1_partial_rejected = False
    e1_rogue_cleaned = False
    e1_exit_code = -1
    e1_err_lines: list[str] = []

    if e1_manifest_path.is_file():
        m_obj = json.loads(e1_manifest_path.read_text(encoding="utf-8"))
        m_obj["files"] = [entry for entry in m_obj.get("files", []) if entry.get("path") != omitted_rel]
        e1_manifest_path.write_text(json.dumps(m_obj), encoding="utf-8")

        # Tamper the unlisted required mappings file (non-empty so missingRequiredInputs does not catch it)
        (e1_cache / omitted_rel).write_text("# corrupted unlisted mappings\n", encoding="utf-8")
        # Also plant an unmanaged rogue file under forge-client/
        rogue_file.parent.mkdir(parents=True, exist_ok=True)
        with zipfile.ZipFile(rogue_file, "w") as rzf:
            rzf.writestr("rogue.txt", "unmanaged")

        r_e1 = launch_player("t33_cache_e1_partial_manifest_relaunch", e1_dir, "server", ticks=20, timeout_s=600)
        p_e1 = parse_provision(r_e1["lines"])
        e1_exit_code = r_e1["exit_code"]
        e1_partial_rejected = bool(p_e1["verify_failed"]) and p_e1["provision_done"] is not None
        e1_rogue_cleaned = not rogue_file.exists()
        e1_ok = (
            not r_e1["timed_out"]
            and r_e1["exit_code"] == 0
            and world_entered(r_e1)
            and e1_partial_rejected
            and e1_rogue_cleaned
        )
        e1_err_lines = [
            ln for ln in r_e1["lines"]
            if any(k in ln for k in ("VERIFY_OK", "VERIFY_FAILED", "PROVISION_DONE", "Exception", "Error"))
        ][-12:]
    else:
        e1_ok = False

    record(
        "t33_cache_e1_player_partial_manifest_and_rogue_jar_rejected",
        e1_ok,
        {
            "exit_code": e1_exit_code,
            "partial_manifest_rejected_and_reprovisioned": e1_partial_rejected,
            "rogue_jar_cleaned": e1_rogue_cleaned,
            "log_highlights": e1_err_lines,
        },
    )

    report = {"passed": all_ok, "scenarios": scenarios}
    out_path.write_text(json.dumps(report, indent=2, ensure_ascii=False), encoding="utf-8")
    print(json.dumps(report, indent=2, ensure_ascii=False), flush=True)
    if not all_ok:
        sys.exit(1)


if __name__ == "__main__":
    main()
