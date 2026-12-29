"""Task 14 world-rendering experiment runner (Real Forge vs Fabric+Artynis vs Sodium/Indium/Iris vs Shaders vs Forge Embeddium+Oculus).

Runs under Xvfb + Mesa software renderer (llvmpipe, OpenGL 3.3 Core) on GitHub Actions.
Builds artynis-render-probe-0.1.0.jar, launches the selected scenario with deterministic 960x540
window and options, captures scene.png + telemetry.json + full client log into .cache/task14-runs/<scenario>/.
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
import urllib.error
import urllib.request
import zipfile
from pathlib import Path

from dump_real_forge_classes import FORGE_VERSION, MC_VERSION
from env_utils import (
    default_max_threads,
    gradlew_cmd,
    java17_exe,
    jdk17_env,
    jvm_thread_limit_args,
    run_subprocess,
)
from probe_task14 import ensure_forge_mod_from_modrinth, ensure_top100_mod, fetch_bytes
from verify_bytecode import build_fabric_client_classpath
from verify_fabric_api import CACHE, FABRIC_API_JAR, KERNEL_JAR, PATCHES_JAR, ROOT

RENDER_PROBE_JAR = ROOT / "testmods" / "modloading-test" / "build" / "libs" / "artynis-render-probe-0.1.0.jar"
OUT_BASE = CACHE / "task14-runs"
SHADERS_DIR = CACHE / "task14-shaders"


def ensure_render_probe_built() -> Path:
    env = jdk17_env()
    tw = gradlew_cmd(ROOT / "testmods")
    # Build parent testmods jar first because modloading-test main compiles against it
    run_subprocess(
        [*tw, "--no-daemon", "jar"],
        cwd=ROOT / "testmods",
        env=env,
        check=True,
    )
    run_subprocess(
        [*tw, "-p", str(ROOT / "testmods" / "modloading-test"), "--no-daemon", "assemble"],
        cwd=ROOT / "testmods" / "modloading-test",
        env=env,
        check=True,
    )
    if not RENDER_PROBE_JAR.is_file():
        raise FileNotFoundError(f"Missing built render probe jar: {RENDER_PROBE_JAR}")
    return RENDER_PROBE_JAR


def write_deterministic_options(run_dir: Path) -> None:
    (run_dir / "options.txt").write_text(
        "\n".join([
            "narrator:0",
            "tutorialStep:none",
            "soundCategory_master:0.0",
            "renderDistance:4",
            "simulationDistance:5",
            "maxFps:30",
            "graphicsMode:1",
            "ao:true",
            "fov:0.0",
            "gamma:0.5",
            "particles:2",
            'renderClouds:"false"',
            "pauseOnLostFocus:false",
            "onboardAccessibility:false",
            "skipMultiplayerWarning:true",
            "bobView:false",
        ]) + "\n",
        encoding="utf-8",
    )


def run_client_proc(cmd: list[str], cwd: Path, log_file: Path, timeout_s: int) -> tuple[int, bool, int, list[str]]:
    log_file.parent.mkdir(parents=True, exist_ok=True)
    lines: list[str] = []
    t0 = time.monotonic()
    proc = subprocess.Popen(
        cmd,
        cwd=cwd,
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
    return proc.returncode, timed_out, elapsed_ms, lines


def launch_real_forge_probe(
    run_dir: Path,
    probe_out: Path,
    forge_jars: list[Path],
    extra_jvm_args: list[str],
    log_file: Path,
    timeout_s: int,
) -> tuple[int, bool, int, list[str]]:
    if run_dir.exists():
        shutil.rmtree(run_dir)
    run_dir.mkdir(parents=True, exist_ok=True)
    mods_dir = run_dir / "mods"
    mods_dir.mkdir(exist_ok=True)
    for j in forge_jars:
        shutil.copy2(j, mods_dir / j.name)
    cfg_dir = run_dir / "config"
    cfg_dir.mkdir(exist_ok=True)
    (cfg_dir / "fml.toml").write_text("earlyWindowControl = false\n", encoding="utf-8")
    write_deterministic_options(run_dir)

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
    game_args = [item for item in fmeta.get("arguments", {}).get("game", []) if isinstance(item, str)]

    display = os.environ.get("DISPLAY", "")
    cmd = [
        java17_exe(),
        "-Xmx3G",
        *jvm_thread_limit_args(default_max_threads()),
        f"-Djava.awt.headless={'false' if display else 'true'}",
        f"-Djava.library.path={meta['natives_dir']}",
        f"-Dartynis.renderprobe.out={probe_out}",
        *extra_jvm_args,
        *jvm_args,
        "-cp", os.pathsep.join(cp_entries),
        fmeta["mainClass"],
        *game_args,
        "--username", "ArtynisT14",
        "--version", f"{MC_VERSION}-forge-{FORGE_VERSION}",
        "--gameDir", str(run_dir),
        "--assetsDir", meta["assets_dir"],
        "--assetIndex", meta["asset_index"],
        "--uuid", "00000000000030009000000000000014",
        "--accessToken", "0",
        "--userType", "legacy",
        "--versionType", "release",
        "--width", "960",
        "--height", "540",
    ]
    return run_client_proc(cmd, run_dir, log_file, timeout_s)


def launch_fabric_probe(
    run_dir: Path,
    probe_out: Path,
    fabric_jars: list[Path],
    forge_jars: list[Path],
    extra_jvm_args: list[str],
    log_file: Path,
    timeout_s: int,
    with_artynis: bool = True,
    shaderpack_file: Path | None = None,
    iris_enable_shaders: bool = False,
) -> tuple[int, bool, int, list[str]]:
    if run_dir.exists():
        shutil.rmtree(run_dir)
    run_dir.mkdir(parents=True, exist_ok=True)
    mods_dir = run_dir / "mods"
    mods_dir.mkdir(exist_ok=True)
    shutil.copy2(FABRIC_API_JAR, mods_dir / FABRIC_API_JAR.name)
    if with_artynis:
        shutil.copy2(KERNEL_JAR, mods_dir / KERNEL_JAR.name)
        shutil.copy2(PATCHES_JAR, mods_dir / PATCHES_JAR.name)
    for fj in fabric_jars:
        shutil.copy2(fj, mods_dir / fj.name)
    for mj in forge_jars:
        shutil.copy2(mj, mods_dir / mj.name)

    write_deterministic_options(run_dir)
    if shaderpack_file is not None:
        sp_dir = run_dir / "shaderpacks"
        sp_dir.mkdir(exist_ok=True)
        shutil.copy2(shaderpack_file, sp_dir / shaderpack_file.name)
    if iris_enable_shaders or shaderpack_file is not None:
        cfg_dir = run_dir / "config"
        cfg_dir.mkdir(exist_ok=True)
        sp_name = shaderpack_file.name if shaderpack_file is not None else ""
        (cfg_dir / "iris.properties").write_text(
            "\n".join([
                f"shaderPack={sp_name}",
                f"enableShaders={'true' if iris_enable_shaders else 'false'}",
                "disableUpdateMessage=true",
                "enableDebugOptions=false",
            ]) + "\n",
            encoding="utf-8",
        )
        # Also write oculus.properties for Forge Oculus tests
        (cfg_dir / "oculus.properties").write_text(
            "\n".join([
                f"shaderPack={sp_name}",
                f"enableShaders={'true' if iris_enable_shaders else 'false'}",
                "disableUpdateMessage=true",
            ]) + "\n",
            encoding="utf-8",
        )

    display = os.environ.get("DISPLAY", "")
    cp_entries, main_class, meta = build_fabric_client_classpath()
    adapt_report = probe_out / "adapt_report.json"
    cmd = [
        java17_exe(),
        "-Xmx3G",
        *jvm_thread_limit_args(default_max_threads()),
        f"-Djava.awt.headless={'false' if display else 'true'}",
        f"-Djava.library.path={meta['natives_dir']}",
        "-DFabricMcEmu= net.minecraft.client.main.Main ",
        f"-Dartynis.renderprobe.out={probe_out}",
    ]
    if with_artynis:
        cmd.extend([
            f"-Dartynis.cache.dir={CACHE}",
            f"-Dartynis.manifest.path={ROOT / 'patches' / 'manifest.json'}",
            f"-Dartynis.conflicts.path={ROOT / 'patches' / 'conflicts.json'}",
            f"-Dartynis.remapped.dir={run_dir / 'remapped'}",
            f"-Dartynis.adapt.reportOut={adapt_report}",
        ])
    cmd.extend(extra_jvm_args)
    cmd.extend([
        "-cp", os.pathsep.join(cp_entries),
        main_class,
        "--username", "ArtynisT14",
        "--version", "fabric-loader-0.20.1-1.20.1",
        "--gameDir", str(run_dir),
        "--assetsDir", meta["assets_dir"],
        "--assetIndex", meta["asset_index"],
        "--uuid", "00000000000030009000000000000014",
        "--accessToken", "0",
        "--userType", "legacy",
        "--versionType", "release",
        "--width", "960",
        "--height", "540",
    ])
    return run_client_proc(cmd, run_dir, log_file, timeout_s)


def extract_key_log_lines(lines: list[str]) -> list[str]:
    out = [
        ln for ln in lines
        if any(tok in ln for tok in (
            "[RENDERPROBE]", "[ArtynisAdapt]", "MIXIN_FAILURE", "ERROR", "FATAL",
            "Exception", "Caused by:", "Crash report", "shader", "Shader", "Iris", "Sodium", "Indium", "Embeddium", "Oculus"
        ))
    ]
    return out[-80:]


def download_shaderpack_from_modrinth(project_id_or_slug: str, label: str) -> tuple[dict, Path]:
    SHADERS_DIR.mkdir(parents=True, exist_ok=True)
    url = f"https://api.modrinth.com/v2/project/{project_id_or_slug}/version?game_versions=%5B%221.20.1%22%5D"
    versions = json.loads(fetch_bytes(url).decode("utf-8"))
    if not versions:
        # Fallback: some shaderpacks omit 1.20.1 tag or use wildcard; take latest version
        url_any = f"https://api.modrinth.com/v2/project/{project_id_or_slug}/version"
        versions = json.loads(fetch_bytes(url_any).decode("utf-8"))
    if not versions:
        raise RuntimeError(f"No shaderpack version for {project_id_or_slug} ({label})")
    chosen = next((v for v in versions if v.get("version_type") == "release"), versions[0])
    primary = next((f for f in chosen["files"] if f.get("primary")), chosen["files"][0])
    dest = SHADERS_DIR / primary["filename"]
    sha1 = primary.get("hashes", {}).get("sha1", "")
    if not (dest.is_file() and sha1 and hashlib.sha1(dest.read_bytes()).hexdigest() == sha1):
        data = fetch_bytes(primary["url"])
        dest.write_bytes(data)
    meta = {
        "project": project_id_or_slug,
        "label": label,
        "version_number": chosen["version_number"],
        "filename": primary["filename"],
        "sha1": sha1,
        "size": dest.stat().st_size,
    }
    return meta, dest


def build_probe_shaderpack_zip() -> tuple[dict, Path]:
    """Creates a minimal deterministic Iris/OptiFine GLSL 120 shaderpack with shadow pass + terrain + water + entities."""
    SHADERS_DIR.mkdir(parents=True, exist_ok=True)
    dest = SHADERS_DIR / "artynis_probe_shader.zip"
    files = {
        "shaders/shaders.properties": "\n".join([
            "shadowMapResolution=512",
            "shadowDistance=64.0",
            "sunPathRotation=-25.0",
        ]) + "\n",
        "shaders/shadow.vsh": "\n".join([
            "#version 120",
            "varying vec2 texcoord;",
            "void main() {",
            "    gl_Position = ftransform();",
            "    texcoord = (gl_TextureMatrix[0] * gl_MultiTexCoord0).xy;",
            "}",
        ]) + "\n",
        "shaders/shadow.fsh": "\n".join([
            "#version 120",
            "uniform sampler2D tex;",
            "varying vec2 texcoord;",
            "void main() {",
            "    vec4 c = texture2D(tex, texcoord);",
            "    if (c.a < 0.1) discard;",
            "    gl_FragData[0] = c;",
            "}",
        ]) + "\n",
        "shaders/gbuffers_terrain.vsh": "\n".join([
            "#version 120",
            "varying vec2 texcoord;",
            "varying vec2 lmcoord;",
            "varying vec4 glcolor;",
            "void main() {",
            "    gl_Position = ftransform();",
            "    texcoord = (gl_TextureMatrix[0] * gl_MultiTexCoord0).xy;",
            "    lmcoord = (gl_TextureMatrix[1] * gl_MultiTexCoord1).xy;",
            "    glcolor = gl_Color;",
            "}",
        ]) + "\n",
        "shaders/gbuffers_terrain.fsh": "\n".join([
            "#version 120",
            "uniform sampler2D texture;",
            "uniform sampler2D lightmap;",
            "varying vec2 texcoord;",
            "varying vec2 lmcoord;",
            "varying vec4 glcolor;",
            "void main() {",
            "    vec4 color = texture2D(texture, texcoord) * glcolor;",
            "    color *= texture2D(lightmap, lmcoord);",
            "    color.rgb *= vec3(1.12, 1.03, 0.86);",
            "    if (color.a < 0.1) discard;",
            "    /* DRAWBUFFERS:0 */",
            "    gl_FragData[0] = color;",
            "}",
        ]) + "\n",
        "shaders/gbuffers_water.vsh": "\n".join([
            "#version 120",
            "varying vec2 texcoord;",
            "varying vec2 lmcoord;",
            "varying vec4 glcolor;",
            "void main() {",
            "    gl_Position = ftransform();",
            "    texcoord = (gl_TextureMatrix[0] * gl_MultiTexCoord0).xy;",
            "    lmcoord = (gl_TextureMatrix[1] * gl_MultiTexCoord1).xy;",
            "    glcolor = gl_Color;",
            "}",
        ]) + "\n",
        "shaders/gbuffers_water.fsh": "\n".join([
            "#version 120",
            "uniform sampler2D texture;",
            "uniform sampler2D lightmap;",
            "varying vec2 texcoord;",
            "varying vec2 lmcoord;",
            "varying vec4 glcolor;",
            "void main() {",
            "    vec4 color = texture2D(texture, texcoord) * glcolor;",
            "    color *= texture2D(lightmap, lmcoord);",
            "    color.rgb *= vec3(0.95, 1.08, 1.15);",
            "    /* DRAWBUFFERS:0 */",
            "    gl_FragData[0] = color;",
            "}",
        ]) + "\n",
        "shaders/gbuffers_entities.vsh": "\n".join([
            "#version 120",
            "varying vec2 texcoord;",
            "varying vec2 lmcoord;",
            "varying vec4 glcolor;",
            "void main() {",
            "    gl_Position = ftransform();",
            "    texcoord = (gl_TextureMatrix[0] * gl_MultiTexCoord0).xy;",
            "    lmcoord = (gl_TextureMatrix[1] * gl_MultiTexCoord1).xy;",
            "    glcolor = gl_Color;",
            "}",
        ]) + "\n",
        "shaders/gbuffers_entities.fsh": "\n".join([
            "#version 120",
            "uniform sampler2D texture;",
            "uniform sampler2D lightmap;",
            "uniform vec4 entityColor;",
            "varying vec2 texcoord;",
            "varying vec2 lmcoord;",
            "varying vec4 glcolor;",
            "void main() {",
            "    vec4 color = texture2D(texture, texcoord) * glcolor;",
            "    color.rgb = mix(color.rgb, entityColor.rgb, entityColor.a);",
            "    color *= texture2D(lightmap, lmcoord);",
            "    color.rgb *= vec3(1.10, 1.02, 0.90);",
            "    if (color.a < 0.1) discard;",
            "    /* DRAWBUFFERS:0 */",
            "    gl_FragData[0] = color;",
            "}",
        ]) + "\n",
        "shaders/final.vsh": "\n".join([
            "#version 120",
            "varying vec2 texcoord;",
            "void main() {",
            "    gl_Position = ftransform();",
            "    texcoord = (gl_TextureMatrix[0] * gl_MultiTexCoord0).xy;",
            "}",
        ]) + "\n",
        "shaders/final.fsh": "\n".join([
            "#version 120",
            "uniform sampler2D colortex0;",
            "varying vec2 texcoord;",
            "void main() {",
            "    gl_FragColor = texture2D(colortex0, texcoord);",
            "}",
        ]) + "\n",
    }
    with zipfile.ZipFile(dest, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        for name, content in files.items():
            zf.writestr(name, content.encode("utf-8"))
    return {"label": "artynis_probe_shader", "filename": dest.name, "size": dest.stat().st_size}, dest


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument(
        "--scenario",
        required=True,
        choices=[
            "real_forge",
            "fabric_nosodium",
            "fabric_sodium_raw",
            "fabric_sodium_ctor_only",
            "fabric_sodium_frapi_bridge",
            "fabric_nosodium_frapi_bridge",
            "fabric_sodium_iris_makeup",
            "fabric_sodium_iris_complementary",
            "fabric_sodium_iris_custom_shader",
            "fabric_forge_embeddium",
            "fabric_forge_embeddium_oculus",
        ],
    )
    parser.add_argument("--wait-ticks", type=int, default=75)
    parser.add_argument("--timeout", type=int, default=300)
    parser.add_argument("--shader-project", default="IzsG9gM1", help="Modrinth shaderpack project ID (default: MakeUp Ultra Fast)")
    parser.add_argument("--extra-jvm-arg", action="append", default=[])
    args = parser.parse_args()

    probe_jar = ensure_render_probe_built()
    out_dir = OUT_BASE / args.scenario
    if out_dir.exists():
        shutil.rmtree(out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    run_dir = CACHE / "task14-workdirs" / args.scenario
    log_file = out_dir / "client.log"

    extra_jvm = [f"-Dartynis.renderprobe.waitTicks={args.wait_ticks}", *args.extra_jvm_arg]
    extra_meta: dict = {}

    if args.scenario == "real_forge":
        rc, to, ms, lines = launch_real_forge_probe(
            run_dir, out_dir, [probe_jar], extra_jvm, log_file, args.timeout
        )
    elif args.scenario == "fabric_nosodium":
        rc, to, ms, lines = launch_fabric_probe(
            run_dir, out_dir, [], [probe_jar], extra_jvm, log_file, args.timeout
        )
    elif args.scenario == "fabric_sodium_raw":
        _, sod = ensure_top100_mod("sodium")
        _, ind = ensure_top100_mod("indium")
        _, iri = ensure_top100_mod("iris")
        rc, to, ms, lines = launch_fabric_probe(
            run_dir, out_dir, [sod, ind, iri], [probe_jar], extra_jvm, log_file, args.timeout
        )
    elif args.scenario == "fabric_sodium_ctor_only":
        _, sod = ensure_top100_mod("sodium")
        _, ind = ensure_top100_mod("indium")
        _, iri = ensure_top100_mod("iris")
        rc, to, ms, lines = launch_fabric_probe(
            run_dir, out_dir, [sod, ind, iri], [probe_jar],
            [*extra_jvm, "-Dartynis.exp.r3ThinCtor=true"],
            log_file, args.timeout
        )
    elif args.scenario == "fabric_sodium_frapi_bridge":
        _, sod = ensure_top100_mod("sodium")
        _, ind = ensure_top100_mod("indium")
        _, iri = ensure_top100_mod("iris")
        rc, to, ms, lines = launch_fabric_probe(
            run_dir, out_dir, [sod, ind, iri], [probe_jar],
            [*extra_jvm, "-Dartynis.exp.r3ThinCtor=true", "-Dartynis.exp.frapiBridge=true", "-Dartynis.exp.forgeRenderHooks=true"],
            log_file, args.timeout
        )
    elif args.scenario == "fabric_nosodium_frapi_bridge":
        rc, to, ms, lines = launch_fabric_probe(
            run_dir, out_dir, [], [probe_jar],
            [*extra_jvm, "-Dartynis.exp.frapiBridge=true", "-Dartynis.exp.forgeRenderHooks=true"],
            log_file, args.timeout
        )
    elif args.scenario in ("fabric_sodium_iris_makeup", "fabric_sodium_iris_complementary", "fabric_sodium_iris_custom_shader"):
        _, sod = ensure_top100_mod("sodium")
        _, ind = ensure_top100_mod("indium")
        _, iri = ensure_top100_mod("iris")
        if args.scenario == "fabric_sodium_iris_makeup":
            sp_meta, sp_file = download_shaderpack_from_modrinth("makeup-ultra-fast-shaders", "makeup-ultra-fast")
        elif args.scenario == "fabric_sodium_iris_complementary":
            sp_meta, sp_file = download_shaderpack_from_modrinth("complementary-reimagined", "complementary-reimagined")
        else:
            sp_meta, sp_file = build_probe_shaderpack_zip()
        extra_meta["shaderpack"] = sp_meta
        rc, to, ms, lines = launch_fabric_probe(
            run_dir, out_dir, [sod, ind, iri], [probe_jar],
            [*extra_jvm, "-Dartynis.exp.r3ThinCtor=true", "-Dartynis.exp.frapiBridge=true", "-Dartynis.exp.forgeRenderHooks=true"],
            log_file, max(args.timeout, 420),
            shaderpack_file=sp_file, iris_enable_shaders=True,
        )
    elif args.scenario == "fabric_forge_embeddium":
        emb_meta, emb_jar = ensure_forge_mod_from_modrinth("sk9rgfiA", "embeddium-forge")
        extra_meta["embeddium_forge"] = emb_meta
        rc, to, ms, lines = launch_fabric_probe(
            run_dir, out_dir, [], [emb_jar, probe_jar],
            [*extra_jvm, "-Dartynis.exp.twoWayWindow=true", "-Dartynis.exp.forgeRenderHooks=true"],
            log_file, args.timeout
        )
    elif args.scenario == "fabric_forge_embeddium_oculus":
        emb_meta, emb_jar = ensure_forge_mod_from_modrinth("sk9rgfiA", "embeddium-forge")
        ocu_meta, ocu_jar = ensure_forge_mod_from_modrinth("GchcoXML", "oculus-forge")
        extra_meta["embeddium_forge"] = emb_meta
        extra_meta["oculus_forge"] = ocu_meta
        rc, to, ms, lines = launch_fabric_probe(
            run_dir, out_dir, [], [emb_jar, ocu_jar, probe_jar],
            [*extra_jvm, "-Dartynis.exp.twoWayWindow=true", "-Dartynis.exp.forgeRenderHooks=true"],
            log_file, args.timeout
        )
    else:
        raise ValueError(args.scenario)

    # Copy any crash-reports generated in run_dir
    crash_dir = run_dir / "crash-reports"
    crash_files: list[str] = []
    if crash_dir.is_dir():
        dst_crash = out_dir / "crash-reports"
        dst_crash.mkdir(exist_ok=True)
        for cf in sorted(crash_dir.glob("*.txt")):
            shutil.copy2(cf, dst_crash / cf.name)
            crash_files.append(cf.name)

    telemetry_path = out_dir / "telemetry.json"
    telemetry = json.loads(telemetry_path.read_text(encoding="utf-8")) if telemetry_path.is_file() else None
    summary = {
        "scenario": args.scenario,
        "exit_code": rc,
        "timed_out": to,
        "elapsed_ms": ms,
        "scene_png_exists": (out_dir / "scene.png").is_file(),
        "scene_png_bytes": (out_dir / "scene.png").stat().st_size if (out_dir / "scene.png").is_file() else 0,
        "crash_reports": crash_files,
        "extra": extra_meta,
        "telemetry": telemetry,
        "key_log_lines": extract_key_log_lines(lines),
    }
    (out_dir / "run_summary.json").write_text(json.dumps(summary, indent=2), encoding="utf-8")
    print(
        f"[t14-exp] {args.scenario}: exit={rc} timeout={to} elapsed={ms}ms "
        f"png={summary['scene_png_exists']} passed={(telemetry or {}).get('passed')} crashes={len(crash_files)}",
        flush=True,
    )
    # Clean heavy run_dir after copying crash reports
    shutil.rmtree(run_dir, ignore_errors=True)


if __name__ == "__main__":
    main()
