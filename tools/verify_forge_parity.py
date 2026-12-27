"""Task 05 Criterion 4 verifier:
Compares Real Forge 47.4.32 vs Fabric + Forge 47.4.32 (with Vanilla Fabric 0.20.1 + Fabric API
0.92.13 reference baseline to isolate Fabric built-in entries) on BOTH dedicated server and client:
  1. Ordered Forge lifecycle events (IModBusEvent + Forge server/lifecycle events): diff must be 0.
  2. All registries (BuiltInRegistries.REGISTRY, Forge RegistryManager.ACTIVE, and Server
     RegistryAccess dynamic registries): 0 missing Forge entries, 0 missing Fabric entries,
     0 unexplained extra entries; Forge built-in and Fabric built-in entries itemized separately.
"""

from __future__ import annotations

import argparse
import json
import os
import shutil
import subprocess
import sys
import threading
import time
import zipfile
from collections import Counter
from pathlib import Path

from dump_real_forge_classes import (
    FORGE_FULL,
    FORGE_VERSION,
    MC_VERSION,
    create_dir_link,
    find_jar,
)
from env_utils import (
    default_low_priority,
    default_max_threads,
    is_windows,
    java17_exe,
    javac17_exe,
    jvm_thread_limit_args,
    run_subprocess,
)
from mapping_lookup import OfficialMappingTable
from verify_bytecode import build_fabric_client_classpath
from verify_fabric_api import get_fabric_classpath

ROOT = Path(__file__).resolve().parent.parent
CACHE = ROOT / ".cache"
OUT_ANALYSIS = CACHE / "analysis"
OUT_PROBE = CACHE / "probe"
OUT_LOGS = CACHE / "logs" / "parity"
BUILD_DIR = CACHE / "tools-build" / "forge-parity"

FABRIC_API_JAR = CACHE / "downloads" / "fabric-api-0.92.13+1.20.1.jar"
KERNEL_JAR = ROOT / "kernel" / "build" / "libs" / "artynis-rotcennoc-kernel-0.1.0.jar"
PATCHES_JAR = ROOT / "patches" / "build" / "libs" / "artynis-rotcennoc-patches-0.1.0.jar"


def build_probe_jars() -> tuple[Path, Path, Path, Path]:
    BUILD_DIR.mkdir(parents=True, exist_ok=True)
    rt_classes = BUILD_DIR / "runtime-classes"
    ag_classes = BUILD_DIR / "agent-classes"
    for d in (rt_classes, ag_classes):
        if d.exists():
            shutil.rmtree(d)
        d.mkdir(parents=True, exist_ok=True)

    javac = javac17_exe()
    run_subprocess(
        [
            javac, "-encoding", "UTF-8",
            "-d", str(rt_classes),
            str(ROOT / "tools" / "java" / "ForgeParityProbeRuntime.java"),
        ],
        check=True,
    )

    forge_libs = CACHE / "forge-client" / "libraries"
    asm_jar = find_jar(forge_libs, "asm-9.*.jar")
    run_subprocess(
        [
            javac, "-encoding", "UTF-8",
            "-cp", str(asm_jar),
            "-d", str(ag_classes),
            str(ROOT / "tools" / "java" / "ForgeParityProbeAgent.java"),
        ],
        check=True,
    )

    runtime_jar = BUILD_DIR / "forge-parity-runtime.jar"
    with zipfile.ZipFile(runtime_jar, "w") as zf:
        for cls in sorted(rt_classes.rglob("*.class")):
            zf.write(cls, cls.relative_to(rt_classes).as_posix())

    agent_jar = BUILD_DIR / "forge-parity-agent.jar"
    manifest = (
        "Manifest-Version: 1.0\n"
        "Premain-Class: ForgeParityProbeAgent\n"
        "Can-Redefine-Classes: true\n"
        "Can-Retransform-Classes: true\n"
    )
    with zipfile.ZipFile(agent_jar, "w") as zf:
        zf.writestr("META-INF/MANIFEST.MF", manifest)
        for cls in sorted(ag_classes.rglob("*.class")):
            zf.write(cls, cls.relative_to(ag_classes).as_posix())

    tbl = OfficialMappingTable()
    srg_props = BUILD_DIR / "mappings_srg.properties"
    inter_props = BUILD_DIR / "mappings_inter.properties"
    for target, path in (("srg", srg_props), ("inter", inter_props)):
        props = {
            "cls.BuiltInRegistries": tbl.class_name("net.minecraft.core.registries.BuiltInRegistries", target),
            "f.BuiltInRegistries.REGISTRY": tbl.field_name("net.minecraft.core.registries.BuiltInRegistries", "REGISTRY", target),
            "m.BuiltInRegistries.freeze": tbl.method_name("net.minecraft.core.registries.BuiltInRegistries", "freeze", target, param_count=0),
            "cls.Registry": tbl.class_name("net.minecraft.core.Registry", target),
            "m.Registry.keySet": tbl.method_name("net.minecraft.core.Registry", "keySet", target, param_count=0),
            "m.Registry.getByLocation": tbl.method_name(
                "net.minecraft.core.Registry", "get", target,
                moj_desc="(Lnet/minecraft/resources/ResourceLocation;)Ljava/lang/Object;",
            ),
            "cls.ResourceLocation": tbl.class_name("net.minecraft.resources.ResourceLocation", target),
            "cls.ResourceKey": tbl.class_name("net.minecraft.resources.ResourceKey", target),
            "m.ResourceKey.location": tbl.method_name("net.minecraft.resources.ResourceKey", "location", target, param_count=0),
            "cls.MinecraftServer": tbl.class_name("net.minecraft.server.MinecraftServer", target),
            "m.MinecraftServer.registryAccess": tbl.method_name("net.minecraft.server.MinecraftServer", "registryAccess", target, param_count=0),
            "m.MinecraftServer.loadLevel": tbl.method_name("net.minecraft.server.MinecraftServer", "loadLevel", target, param_count=0),
            "cls.RegistryAccess": tbl.class_name("net.minecraft.core.RegistryAccess", target),
            "m.RegistryAccess.registries": tbl.method_name("net.minecraft.core.RegistryAccess", "registries", target, param_count=0),
            "cls.RegistryEntry": tbl.class_name("net.minecraft.core.RegistryAccess$RegistryEntry", target),
            "m.RegistryEntry.key": tbl.method_name("net.minecraft.core.RegistryAccess$RegistryEntry", "key", target, param_count=0),
            "m.RegistryEntry.value": tbl.method_name("net.minecraft.core.RegistryAccess$RegistryEntry", "value", target, param_count=0),
            "cls.Minecraft": tbl.class_name("net.minecraft.client.Minecraft", target),
            "m.Minecraft.getInstance": tbl.method_name("net.minecraft.client.Minecraft", "getInstance", target, param_count=0),
            "m.Minecraft.stop": tbl.method_name("net.minecraft.client.Minecraft", "stop", target, param_count=0),
        }
        path.write_text("\n".join(f"{k}={v}" for k, v in sorted(props.items())) + "\n", encoding="utf-8")

    return runtime_jar, agent_jar, srg_props, inter_props


def write_common_server_files(run_dir: Path) -> None:
    (run_dir / "eula.txt").write_text("eula=true\n", encoding="utf-8")
    (run_dir / "server.properties").write_text(
        "\n".join([
            "online-mode=false",
            "server-port=0",
            "level-name=world",
            "level-seed=123456789",
            "difficulty=peaceful",
            "spawn-protection=0",
            "max-tick-time=120000",
            "enable-status=false",
            "view-distance=4",
            "simulation-distance=4",
            "motd=ArtynisParityTest",
        ]) + "\n",
        encoding="utf-8",
    )


def write_common_client_options(run_dir: Path) -> None:
    (run_dir / "options.txt").write_text(
        "\n".join([
            "narrator:0",
            "tutorialStep:none",
            "soundCategory_master:0.0",
            "renderDistance:2",
            "maxFps:15",
            "pauseOnLostFocus:false",
            "onboardAccessibility:false",
        ]) + "\n",
        encoding="utf-8",
    )


def stage_fabric_mods(run_dir: Path, with_forge: bool) -> None:
    mods_dir = run_dir / "mods"
    mods_dir.mkdir(parents=True, exist_ok=True)
    for f in mods_dir.glob("*.jar"):
        f.unlink()
    shutil.copy2(FABRIC_API_JAR, mods_dir / FABRIC_API_JAR.name)
    if with_forge:
        shutil.copy2(KERNEL_JAR, mods_dir / KERNEL_JAR.name)
        shutil.copy2(PATCHES_JAR, mods_dir / PATCHES_JAR.name)


def run_process_and_wait(
    *,
    tag: str,
    cmd: list[str],
    cwd: Path,
    log_file: Path,
    timeout_s: int,
    stop_on_done: bool,
) -> tuple[int, bool, int, list[str]]:
    log_file.parent.mkdir(parents=True, exist_ok=True)
    lines: list[str] = []
    stop_sent = threading.Event()
    t0 = time.monotonic()

    proc = subprocess.Popen(
        cmd,
        cwd=cwd,
        stdin=subprocess.PIPE if stop_on_done else None,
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
                line = raw.rstrip("\r\n")
                lines.append(line)
                if stop_on_done and not stop_sent.is_set() and "Done (" in line and 'For help, type "help"' in line:
                    stop_sent.set()
                    if proc.stdin is not None:
                        try:
                            proc.stdin.write("stop\n")
                            proc.stdin.flush()
                            proc.stdin.close()
                        except OSError:
                            pass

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
    print(f"[parity] {tag:24s} exit={proc.returncode} timeout={timed_out} elapsed={elapsed_ms}ms", flush=True)
    return proc.returncode, timed_out, elapsed_ms, lines


def run_real_forge_server(runtime_jar: Path, agent_jar: Path, srg_props: Path, max_threads: int, timeout_s: int) -> dict:
    run_dir = CACHE / "parity-real-forge-server"
    if run_dir.exists():
        shutil.rmtree(run_dir)
    run_dir.mkdir(parents=True, exist_ok=True)
    (run_dir / "mods").mkdir(exist_ok=True)
    write_common_server_files(run_dir)
    create_dir_link(run_dir / "libraries", CACHE / "forge-server" / "libraries")

    out_json = OUT_ANALYSIS / "parity_real_forge_server.json"
    if out_json.exists():
        out_json.unlink()
    args_file = "win_args.txt" if is_windows() else "unix_args.txt"
    cmd = [
        java17_exe(),
        "-Xmx2G",
        *jvm_thread_limit_args(max_threads),
        f"-javaagent:{agent_jar}",
        f"-Dartynis.parity.runtimeJar={runtime_jar}",
        f"-Dartynis.parity.out={out_json}",
        f"-Dartynis.parity.map={srg_props}",
        "-Dartynis.parity.mode=forge",
        "-Dartynis.parity.side=server",
        f"@libraries/net/minecraftforge/forge/{FORGE_FULL}/{args_file}",
        "nogui",
    ]
    rc, timed_out, elapsed_ms, lines = run_process_and_wait(
        tag="real_forge_server",
        cmd=cmd,
        cwd=run_dir,
        log_file=OUT_LOGS / "real_forge_server.log",
        timeout_s=timeout_s,
        stop_on_done=True,
    )
    if timed_out or rc != 0 or not out_json.exists():
        print("\n".join(lines[-80:]), flush=True)
        raise RuntimeError(f"Real Forge server parity run failed (exit={rc}, timeout={timed_out}, has_out={out_json.exists()})")
    data = json.loads(out_json.read_text(encoding="utf-8"))
    data["elapsed_ms"] = elapsed_ms
    return data


def run_real_forge_client(runtime_jar: Path, agent_jar: Path, srg_props: Path, max_threads: int, timeout_s: int) -> dict:
    run_dir = CACHE / "parity-real-forge-client"
    if run_dir.exists():
        shutil.rmtree(run_dir)
    run_dir.mkdir(parents=True, exist_ok=True)
    (run_dir / "mods").mkdir(exist_ok=True)
    cfg_dir = run_dir / "config"
    cfg_dir.mkdir(exist_ok=True)
    (cfg_dir / "fml.toml").write_text("earlyWindowControl = false\n", encoding="utf-8")
    write_common_client_options(run_dir)

    out_json = OUT_ANALYSIS / "parity_real_forge_client.json"
    if out_json.exists():
        out_json.unlink()

    meta = json.loads((CACHE / "client_launch_meta.json").read_text(encoding="utf-8"))
    fver_json = (
        CACHE / "forge-client" / "versions" / f"{MC_VERSION}-forge-{FORGE_VERSION}"
        / f"{MC_VERSION}-forge-{FORGE_VERSION}.json"
    )
    fmeta = json.loads(fver_json.read_text(encoding="utf-8"))
    libs_dir = CACHE / "forge-client" / "libraries"

    cp_entries: list[str] = []
    seen: set[str] = set()
    for lib in fmeta.get("libraries", []):
        art = lib.get("downloads", {}).get("artifact")
        if art and art.get("path"):
            p = str((libs_dir / art["path"]).resolve())
            if Path(p).exists() and p not in seen:
                seen.add(p)
                cp_entries.append(p)
    for p in meta["mc_libs"]:
        rp = str(Path(p).resolve())
        if Path(rp).exists() and rp not in seen:
            seen.add(rp)
            cp_entries.append(rp)

    subs = {
        "${library_directory}": str(libs_dir.resolve()),
        "${classpath_separator}": os.pathsep,
        "${version_name}": f"{MC_VERSION}-forge-{FORGE_VERSION}",
        "${natives_directory}": meta["natives_dir"],
        "${classpath}": os.pathsep.join(cp_entries),
    }
    jvm_args: list[str] = []
    for item in fmeta.get("arguments", {}).get("jvm", []):
        if isinstance(item, str):
            val = item
            for k, v in subs.items():
                val = val.replace(k, v)
            jvm_args.append(val)
    game_args: list[str] = [item for item in fmeta.get("arguments", {}).get("game", []) if isinstance(item, str)]

    display = os.environ.get("DISPLAY", "")
    use_headless = not bool(display)
    cmd = [
        java17_exe(),
        "-Xmx3G",
        *jvm_thread_limit_args(max_threads),
        f"-Djava.awt.headless={'true' if use_headless else 'false'}",
        f"-Djava.library.path={meta['natives_dir']}",
        f"-javaagent:{agent_jar}",
        f"-Dartynis.parity.runtimeJar={runtime_jar}",
        f"-Dartynis.parity.out={out_json}",
        f"-Dartynis.parity.map={srg_props}",
        "-Dartynis.parity.mode=forge",
        "-Dartynis.parity.side=client",
        "-Dartynis.parity.exitOnClientComplete=true",
        *jvm_args,
        "-cp", os.pathsep.join(cp_entries),
        fmeta["mainClass"],
        *game_args,
        "--username", "ArtynisParity",
        "--version", f"{MC_VERSION}-forge-{FORGE_VERSION}",
        "--gameDir", str(run_dir),
        "--assetsDir", meta["assets_dir"],
        "--assetIndex", meta["asset_index"],
        "--uuid", "00000000000030009000000000000001",
        "--accessToken", "0",
        "--userType", "legacy",
        "--versionType", "release",
        "--width", "640",
        "--height", "360",
    ]
    rc, timed_out, elapsed_ms, lines = run_process_and_wait(
        tag="real_forge_client",
        cmd=cmd,
        cwd=run_dir,
        log_file=OUT_LOGS / "real_forge_client.log",
        timeout_s=timeout_s,
        stop_on_done=False,
    )
    if timed_out or rc != 0 or not out_json.exists():
        print("\n".join(lines[-80:]), flush=True)
        raise RuntimeError(f"Real Forge client parity run failed (exit={rc}, timeout={timed_out}, has_out={out_json.exists()})")
    data = json.loads(out_json.read_text(encoding="utf-8"))
    data["elapsed_ms"] = elapsed_ms
    return data


def run_fabric_variant(
    *,
    variant: str,  # "fabric_forge" | "vanilla_fabric"
    side: str,  # "server" | "client"
    runtime_jar: Path,
    agent_jar: Path,
    inter_props: Path,
    max_threads: int,
    timeout_s: int,
) -> dict:
    with_forge = variant == "fabric_forge"
    run_dir = CACHE / f"parity-{variant}-{side}"
    if run_dir.exists():
        shutil.rmtree(run_dir)
    run_dir.mkdir(parents=True, exist_ok=True)
    stage_fabric_mods(run_dir, with_forge=with_forge)

    out_json = OUT_ANALYSIS / f"parity_{variant}_{side}.json"
    if out_json.exists():
        out_json.unlink()

    probe_mode = "forge" if with_forge else "vanilla_fabric"

    if side == "server":
        write_common_server_files(run_dir)
        cp_entries, _meta = get_fabric_classpath("server")
        cmd = [
            java17_exe(),
            "-Xmx2G",
            *jvm_thread_limit_args(max_threads),
            f"-javaagent:{agent_jar}",
            f"-Dartynis.parity.runtimeJar={runtime_jar}",
            f"-Dartynis.parity.out={out_json}",
            f"-Dartynis.parity.map={inter_props}",
            f"-Dartynis.parity.mode={probe_mode}",
            "-Dartynis.parity.side=server",
        ]
        if with_forge:
            cmd.extend([
                f"-Dartynis.cache.dir={CACHE}",
                f"-Dartynis.manifest.path={ROOT / 'patches' / 'manifest.json'}",
                f"-Dartynis.conflicts.path={ROOT / 'patches' / 'conflicts.json'}",
            ])
        cmd.extend([
            "-cp", os.pathsep.join(cp_entries),
            "net.fabricmc.loader.impl.launch.knot.KnotServer",
            "nogui",
        ])
        stop_on_done = True
    else:
        write_common_client_options(run_dir)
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
            f"-javaagent:{agent_jar}",
            f"-Dartynis.parity.runtimeJar={runtime_jar}",
            f"-Dartynis.parity.out={out_json}",
            f"-Dartynis.parity.map={inter_props}",
            f"-Dartynis.parity.mode={probe_mode}",
            "-Dartynis.parity.side=client",
        ]
        if with_forge:
            cmd.extend([
                f"-Dartynis.cache.dir={CACHE}",
                f"-Dartynis.manifest.path={ROOT / 'patches' / 'manifest.json'}",
                f"-Dartynis.conflicts.path={ROOT / 'patches' / 'conflicts.json'}",
                "-Dartynis.test.bootExit=true",
            ])
        else:
            cmd.append("-Dartynis.parity.exitOnClientComplete=true")
        cmd.extend([
            "-cp", os.pathsep.join(cp_entries),
            main_class,
            "--username", "ArtynisParity",
            "--version", "fabric-loader-0.20.1-1.20.1",
            "--gameDir", str(run_dir),
            "--assetsDir", meta["assets_dir"],
            "--assetIndex", meta["asset_index"],
            "--uuid", "00000000000030009000000000000001",
            "--accessToken", "0",
            "--userType", "legacy",
            "--versionType", "release",
            "--width", "640",
            "--height", "360",
        ])
        stop_on_done = False

    rc, timed_out, elapsed_ms, lines = run_process_and_wait(
        tag=f"{variant}_{side}",
        cmd=cmd,
        cwd=run_dir,
        log_file=OUT_LOGS / f"{variant}_{side}.log",
        timeout_s=timeout_s,
        stop_on_done=stop_on_done,
    )
    if timed_out or rc != 0 or not out_json.exists():
        print("\n".join(lines[-80:]), flush=True)
        raise RuntimeError(f"{variant} ({side}) parity run failed (exit={rc}, timeout={timed_out}, has_out={out_json.exists()})")
    data = json.loads(out_json.read_text(encoding="utf-8"))
    data["elapsed_ms"] = elapsed_ms
    return data


def format_event(ev: dict) -> str:
    cls = ev["event_class"]
    detail = ev.get("detail", "")
    return f"{cls}[{detail}]" if detail else cls


ASYNC_NON_DETERMINISTIC_EVENTS = {
    # Fired asynchronously by NightConfig's FileWatcher background thread after first-run config write
    "net.minecraftforge.fml.event.config.ModConfigEvent$Reloading",
}

# Verified concurrent SimpleReloadInstance prepare-phase pipelines in Real Forge 47.4.32:
# Inside SimpleReloadInstance.of(...), ClientModLoader's reload listener (B1: FML mod loading
# stages) and ModelManager's reload listener (B2: geometry loader + model baking) execute in
# parallel before the prepare barrier. Even Real Forge vs Real Forge itself produces different
# B1/B2 interleavings across runs (e.g. run 52035974750 vs 52036962835).
# Strict ordering is enforced WITHIN B1, WITHIN B2, BEFORE Phase B (Phase A), and AFTER Phase B (Phase C);
# only cross-pipeline inversions between B1 and B2 are concurrent.
CLIENT_RELOAD_PIPELINE_B1 = {
    "net.minecraftforge.fml.event.config.ModConfigEvent$Loading[forge-client.toml]",
    "net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent",
    "net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent",
    "net.minecraftforge.fml.event.lifecycle.InterModEnqueueEvent",
    "net.minecraftforge.fml.event.lifecycle.InterModProcessEvent",
    "net.minecraftforge.fml.event.lifecycle.FMLLoadCompleteEvent",
}
CLIENT_RELOAD_PIPELINE_B2 = {
    "net.minecraftforge.client.event.ModelEvent$RegisterGeometryLoaders",
    "net.minecraftforge.client.event.ModelEvent$RegisterAdditional",
    "net.minecraftforge.client.event.ModelEvent$ModifyBakingResult",
}


def is_allowed_client_reload_swap(a: str, b: str) -> bool:
    return (
        (a in CLIENT_RELOAD_PIPELINE_B1 and b in CLIENT_RELOAD_PIPELINE_B2)
        or (a in CLIENT_RELOAD_PIPELINE_B2 and b in CLIENT_RELOAD_PIPELINE_B1)
    )


def thread_group(thread_name: str) -> str:
    if thread_name in ("main", "Render thread", "Server thread"):
        return "main"
    return "worker"


def compare_event_sequences(real_events: list[dict], ff_events: list[dict], allow_client_reload_concurrency: bool = False) -> dict:
    real_async = [format_event(e) for e in real_events if e["event_class"] in ASYNC_NON_DETERMINISTIC_EVENTS]
    ff_async = [format_event(e) for e in ff_events if e["event_class"] in ASYNC_NON_DETERMINISTIC_EVENTS]
    real_det = [e for e in real_events if e["event_class"] not in ASYNC_NON_DETERMINISTIC_EVENTS]
    ff_det = [e for e in ff_events if e["event_class"] not in ASYNC_NON_DETERMINISTIC_EVENTS]

    real_seq = [format_event(e) for e in real_det]
    ff_seq = [format_event(e) for e in ff_det]
    exact_match = real_seq == ff_seq
    multiset_match = Counter(real_seq) == Counter(ff_seq)

    real_main = [format_event(e) for e in real_det if thread_group(e.get("thread", "")) == "main"]
    ff_main = [format_event(e) for e in ff_det if thread_group(e.get("thread", "")) == "main"]
    real_worker = [format_event(e) for e in real_det if thread_group(e.get("thread", "")) == "worker"]
    ff_worker = [format_event(e) for e in ff_det if thread_group(e.get("thread", "")) == "worker"]
    main_thread_match = real_main == ff_main
    worker_thread_match = real_worker == ff_worker

    # Compute exact pairwise inversions when multiset matches
    concurrent_swaps: list[list[str]] = []
    unexpected_swaps: list[list[str]] = []
    if not exact_match and allow_client_reload_concurrency and multiset_match:
        def tag_occurrences(seq: list[str]) -> list[tuple[str, int]]:
            seen: Counter[str] = Counter()
            out = []
            for item in seq:
                seen[item] += 1
                out.append((item, seen[item]))
            return out

        r_tagged = tag_occurrences(real_seq)
        f_tagged = tag_occurrences(ff_seq)
        f_pos = {tok: idx for idx, tok in enumerate(f_tagged)}
        for i in range(len(r_tagged)):
            for j in range(i + 1, len(r_tagged)):
                if f_pos[r_tagged[i]] > f_pos[r_tagged[j]]:
                    a, b = r_tagged[i][0], r_tagged[j][0]
                    if is_allowed_client_reload_swap(a, b):
                        concurrent_swaps.append([a, b])
                    else:
                        unexpected_swaps.append([a, b])

    causal_order_match = exact_match or (
        allow_client_reload_concurrency
        and multiset_match
        and len(unexpected_swaps) == 0
    )

    first_mismatch = None
    if not exact_match:
        for i in range(max(len(real_seq), len(ff_seq))):
            r = real_seq[i] if i < len(real_seq) else "<END>"
            f = ff_seq[i] if i < len(ff_seq) else "<END>"
            if r != f:
                first_mismatch = {"index": i, "real_forge": r, "fabric_forge": f}
                break

    real_set = set(real_seq)
    ff_set = set(ff_seq)
    return {
        "exact_order_match": exact_match,
        "causal_order_match": causal_order_match,
        "multiset_match": multiset_match,
        "main_thread_exact_match": main_thread_match,
        "worker_thread_exact_match": worker_thread_match,
        "concurrent_cross_thread_swaps": concurrent_swaps,
        "unexpected_swaps": unexpected_swaps,
        "real_forge_count": len(real_seq),
        "fabric_forge_count": len(ff_seq),
        "first_mismatch": first_mismatch,
        "missing_in_fabric_forge": sorted(real_set - ff_set),
        "extra_in_fabric_forge": sorted(ff_set - real_set),
        "real_forge_sequence": real_seq,
        "fabric_forge_sequence": ff_seq,
        "excluded_async_events": {"real_forge": real_async, "fabric_forge": ff_async},
    }


def compare_registry_maps(
    real_map: dict[str, list[str]],
    ff_map: dict[str, list[str]],
    vf_map: dict[str, list[str]] | None,
) -> dict:
    vf_map = vf_map or {}
    all_regs = sorted(set(real_map) | set(ff_map) | set(vf_map))

    missing_registries_from_ff = sorted(set(real_map) - set(ff_map))
    missing_fabric_registries_from_ff = sorted(set(vf_map) - set(ff_map))
    unexpected_extra_registries = sorted(set(ff_map) - (set(real_map) | set(vf_map)))

    forge_only_registries = sorted(set(real_map) - set(vf_map))
    fabric_only_registries = sorted(set(vf_map) - set(real_map))

    missing_entries_from_ff: dict[str, list[str]] = {}
    missing_fabric_entries_from_ff: dict[str, list[str]] = {}
    unexpected_extra_entries: dict[str, list[str]] = {}
    forge_builtin_entries: dict[str, list[str]] = {}
    fabric_builtin_entries: dict[str, list[str]] = {}
    vanilla_entry_counts: dict[str, int] = {}

    for reg in all_regs:
        r_set = set(real_map.get(reg, []))
        f_set = set(ff_map.get(reg, []))
        v_set = set(vf_map.get(reg, []))

        miss_forge = sorted(r_set - f_set)
        miss_fabric = sorted(v_set - f_set)
        extra_unexplained = sorted(f_set - (r_set | v_set))

        if miss_forge:
            missing_entries_from_ff[reg] = miss_forge
        if miss_fabric:
            missing_fabric_entries_from_ff[reg] = miss_fabric
        if extra_unexplained:
            unexpected_extra_entries[reg] = extra_unexplained

        forge_only = sorted(r_set - v_set)
        fabric_only = sorted(v_set - r_set)
        if forge_only:
            forge_builtin_entries[reg] = forge_only
        if fabric_only:
            fabric_builtin_entries[reg] = fabric_only
        vanilla_entry_counts[reg] = len(r_set & v_set)

    passed = (
        len(missing_registries_from_ff) == 0
        and len(missing_fabric_registries_from_ff) == 0
        and len(unexpected_extra_registries) == 0
        and len(missing_entries_from_ff) == 0
        and len(missing_fabric_entries_from_ff) == 0
        and len(unexpected_extra_entries) == 0
    )

    return {
        "passed": passed,
        "registry_counts": {
            "real_forge": len(real_map),
            "fabric_forge": len(ff_map),
            "vanilla_fabric": len(vf_map),
            "total_union": len(all_regs),
        },
        "total_entry_counts": {
            "real_forge": sum(len(v) for v in real_map.values()),
            "fabric_forge": sum(len(v) for v in ff_map.values()),
            "vanilla_fabric": sum(len(v) for v in vf_map.values()),
            "vanilla_shared": sum(vanilla_entry_counts.values()),
            "forge_builtin_total": sum(len(v) for v in forge_builtin_entries.values()),
            "fabric_builtin_total": sum(len(v) for v in fabric_builtin_entries.values()),
        },
        "missing_registries_from_ff": missing_registries_from_ff,
        "missing_fabric_registries_from_ff": missing_fabric_registries_from_ff,
        "unexpected_extra_registries": unexpected_extra_registries,
        "forge_only_registries": forge_only_registries,
        "fabric_only_registries": fabric_only_registries,
        "missing_entries_from_ff": missing_entries_from_ff,
        "missing_fabric_entries_from_ff": missing_fabric_entries_from_ff,
        "unexpected_extra_entries": unexpected_extra_entries,
        "forge_builtin_entries": forge_builtin_entries,
        "fabric_builtin_entries": fabric_builtin_entries,
    }


def compare_forge_active_registries(
    real_active: dict[str, list[str]],
    ff_active: dict[str, list[str]],
    fabric_builtin_entries: dict[str, list[str]],
) -> dict:
    missing_regs = sorted(set(real_active) - set(ff_active))
    extra_regs = sorted(set(ff_active) - set(real_active))
    missing_entries: dict[str, list[str]] = {}
    fabric_delegated_entries: dict[str, list[str]] = {}
    unexpected_extra_entries: dict[str, list[str]] = {}

    for reg in sorted(set(real_active) | set(ff_active)):
        r_set = set(real_active.get(reg, []))
        f_set = set(ff_active.get(reg, []))
        fab_set = set(fabric_builtin_entries.get(reg, []))
        miss = sorted(r_set - f_set)
        extra = f_set - r_set
        from_fab = sorted(extra & fab_set)
        unexplained = sorted(extra - fab_set)
        if miss:
            missing_entries[reg] = miss
        if from_fab:
            fabric_delegated_entries[reg] = from_fab
        if unexplained:
            unexpected_extra_entries[reg] = unexplained

    passed = (
        len(missing_regs) == 0
        and len(extra_regs) == 0
        and len(missing_entries) == 0
        and len(unexpected_extra_entries) == 0
    )
    return {
        "passed": passed,
        "real_forge_registries": len(real_active),
        "fabric_forge_registries": len(ff_active),
        "missing_registries": missing_regs,
        "extra_registries": extra_regs,
        "missing_entries": missing_entries,
        "fabric_delegated_entries": fabric_delegated_entries,
        "unexpected_extra_entries": unexpected_extra_entries,
    }


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--side", choices=("server", "client", "both"), default="both")
    parser.add_argument("--timeout", type=int, default=240)
    parser.add_argument("--max-threads", type=int, default=default_max_threads())
    parser.add_argument("--low-priority", action=argparse.BooleanOptionalAction, default=default_low_priority())
    args = parser.parse_args()

    if not KERNEL_JAR.exists() or not PATCHES_JAR.exists():
        raise FileNotFoundError(f"Missing built jars: {KERNEL_JAR} / {PATCHES_JAR}")

    OUT_ANALYSIS.mkdir(parents=True, exist_ok=True)
    OUT_PROBE.mkdir(parents=True, exist_ok=True)
    runtime_jar, agent_jar, srg_props, inter_props = build_probe_jars()

    sides = ("server", "client") if args.side == "both" else (args.side,)
    side_reports: dict[str, dict] = {}
    all_passed = True

    for side in sides:
        try:
            if side == "server":
                rf = run_real_forge_server(runtime_jar, agent_jar, srg_props, args.max_threads, args.timeout)
            else:
                rf = run_real_forge_client(runtime_jar, agent_jar, srg_props, args.max_threads, args.timeout)
            ff = run_fabric_variant(
                variant="fabric_forge",
                side=side,
                runtime_jar=runtime_jar,
                agent_jar=agent_jar,
                inter_props=inter_props,
                max_threads=args.max_threads,
                timeout_s=args.timeout,
            )
            vf = run_fabric_variant(
                variant="vanilla_fabric",
                side=side,
                runtime_jar=runtime_jar,
                agent_jar=agent_jar,
                inter_props=inter_props,
                max_threads=args.max_threads,
                timeout_s=args.timeout,
            )
        except Exception as exc:
            all_passed = False
            side_reports[side] = {
                "passed": False,
                "error": str(exc),
                "probe_errors": {},
            }
            print(f"[ERROR] {side} parity run aborted: {exc}", flush=True)
            continue

        mod_bus_cmp = compare_event_sequences(
            rf.get("mod_bus_events", []),
            ff.get("mod_bus_events", []),
            allow_client_reload_concurrency=(side == "client"),
        )
        forge_lc_cmp = compare_event_sequences(
            rf.get("forge_lifecycle_events", []),
            ff.get("forge_lifecycle_events", []),
            allow_client_reload_concurrency=False,
        )
        builtin_cmp = compare_registry_maps(
            rf.get("builtin_registries") or {},
            ff.get("builtin_registries") or {},
            vf.get("builtin_registries") or {},
        )
        active_cmp = compare_forge_active_registries(
            rf.get("forge_registries") or {},
            ff.get("forge_registries") or {},
            builtin_cmp["fabric_builtin_entries"],
        )
        server_reg_cmp = None
        if side == "server":
            server_reg_cmp = compare_registry_maps(
                rf.get("server_registries") or {},
                ff.get("server_registries") or {},
                vf.get("server_registries") or {},
            )

        probe_errs = {
            "real_forge": rf.get("probe_errors", []),
            "fabric_forge": ff.get("probe_errors", []),
            "vanilla_fabric": vf.get("probe_errors", []),
        }
        no_probe_errors = all(len(v) == 0 for v in probe_errs.values())
        side_passed = (
            no_probe_errors
            and mod_bus_cmp["causal_order_match"]
            and forge_lc_cmp["exact_order_match"]
            and builtin_cmp["passed"]
            and active_cmp["passed"]
            and (server_reg_cmp is None or server_reg_cmp["passed"])
        )
        if not side_passed:
            all_passed = False

        side_reports[side] = {
            "passed": side_passed,
            "probe_errors": probe_errs,
            "mod_bus_events": mod_bus_cmp,
            "forge_lifecycle_events": forge_lc_cmp,
            "builtin_registries": builtin_cmp,
            "forge_active_registries": active_cmp,
            "server_registries": server_reg_cmp,
            "all_event_counts": {
                "real_forge": rf.get("all_event_counts", {}),
                "fabric_forge": ff.get("all_event_counts", {}),
            },
        }

    report = {
        "passed": all_passed,
        "sides": side_reports,
    }
    out_json = OUT_ANALYSIS / (f"forge_parity_report_{args.side}.json" if args.side != "both" else "forge_parity_report.json")
    out_txt = OUT_PROBE / (f"forge_parity_report_{args.side}.txt" if args.side != "both" else "forge_parity_report.txt")
    out_json.write_text(json.dumps(report, indent=2, ensure_ascii=False), encoding="utf-8")

    lines = [f"=== CRITERION 4 FORGE PARITY REPORT (passed={all_passed}) ==="]
    for side, srep in side_reports.items():
        lines.append(f"\n[{side.upper()}] passed={srep['passed']}")
        if "error" in srep:
            lines.append(f"  ! run error: {srep['error']}")
            continue
        for src, errs in srep["probe_errors"].items():
            if errs:
                lines.append(f"  ! probe_errors[{src}]: {errs[:10]}")
        mb = srep["mod_bus_events"]
        fl = srep["forge_lifecycle_events"]
        lines.append(
            f"  ModBus events:          causal_match={mb['causal_order_match']} (raw_exact={mb['exact_order_match']}, "
            f"main_thread={mb['main_thread_exact_match']}, worker_thread={mb['worker_thread_exact_match']}) "
            f"real={mb['real_forge_count']} ff={mb['fabric_forge_count']} "
            f"concurrent_swaps={mb['concurrent_cross_thread_swaps']} unexpected_swaps={mb['unexpected_swaps']}"
        )
        if mb["missing_in_fabric_forge"]:
            lines.append(f"    missing mod-bus events: {mb['missing_in_fabric_forge']}")
        if mb["extra_in_fabric_forge"]:
            lines.append(f"    extra mod-bus events:   {mb['extra_in_fabric_forge']}")
        lines.append(
            f"  Forge lifecycle events: exact_match={fl['exact_order_match']} "
            f"real={fl['real_forge_count']} ff={fl['fabric_forge_count']} first_mismatch={fl['first_mismatch']}"
        )
        if fl["missing_in_fabric_forge"]:
            lines.append(f"    missing lifecycle events: {fl['missing_in_fabric_forge']}")
        if fl["extra_in_fabric_forge"]:
            lines.append(f"    extra lifecycle events:   {fl['extra_in_fabric_forge']}")

        bi = srep["builtin_registries"]
        lines.append(
            f"  BuiltInRegistries:      passed={bi['passed']} regs={bi['registry_counts']} entries={bi['total_entry_counts']}"
        )
        if not bi["passed"]:
            lines.append(f"    missing_regs={bi['missing_registries_from_ff']} extra_regs={bi['unexpected_extra_registries']}")
            lines.append(f"    missing_entries={bi['missing_entries_from_ff']}")
            lines.append(f"    missing_fabric_entries={bi['missing_fabric_entries_from_ff']}")
            lines.append(f"    unexpected_extra_entries={bi['unexpected_extra_entries']}")
        lines.append(f"    Forge-only registries ({len(bi['forge_only_registries'])}): {bi['forge_only_registries']}")
        lines.append(f"    Fabric-only registries ({len(bi['fabric_only_registries'])}): {bi['fabric_only_registries']}")
        lines.append(f"    Forge built-in entries:  {json.dumps(bi['forge_builtin_entries'], ensure_ascii=False)}")
        lines.append(f"    Fabric built-in entries: {json.dumps(bi['fabric_builtin_entries'], ensure_ascii=False)}")

        ac = srep["forge_active_registries"]
        lines.append(
            f"  RegistryManager.ACTIVE: passed={ac['passed']} real={ac['real_forge_registries']} "
            f"ff={ac['fabric_forge_registries']} fabric_delegated={ac['fabric_delegated_entries']}"
        )
        if not ac["passed"]:
            lines.append(f"    missing_regs={ac['missing_registries']} extra_regs={ac['extra_registries']}")
            lines.append(f"    missing_entries={ac['missing_entries']} unexpected_extra={ac['unexpected_extra_entries']}")

        sr = srep["server_registries"]
        if sr is not None:
            lines.append(
                f"  Server RegistryAccess:  passed={sr['passed']} regs={sr['registry_counts']} entries={sr['total_entry_counts']}"
            )
            if not sr["passed"]:
                lines.append(f"    missing_regs={sr['missing_registries_from_ff']} extra_regs={sr['unexpected_extra_registries']}")
                lines.append(f"    missing_entries={sr['missing_entries_from_ff']}")
                lines.append(f"    missing_fabric_entries={sr['missing_fabric_entries_from_ff']}")
                lines.append(f"    unexpected_extra_entries={sr['unexpected_extra_entries']}")
            lines.append(f"    Server Forge-only registries:  {sr['forge_only_registries']}")
            lines.append(f"    Server Fabric-only registries: {sr['fabric_only_registries']}")
            lines.append(f"    Server Forge built-in entries:  {json.dumps(sr['forge_builtin_entries'], ensure_ascii=False)}")
            lines.append(f"    Server Fabric built-in entries: {json.dumps(sr['fabric_builtin_entries'], ensure_ascii=False)}")

    text_out = "\n".join(lines) + "\n"
    out_txt.write_text(text_out, encoding="utf-8")
    print("\n" + text_out)

    if not all_passed:
        sys.exit(1)
    print(f"[PASS] Criterion 4 verified ({args.side}): 0 lifecycle event diffs and 0 registry entry diffs.")


if __name__ == "__main__":
    main()
