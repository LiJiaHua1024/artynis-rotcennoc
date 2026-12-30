"""Task 05 Criterion 2 verifier:
Runs CrossClassReferenceVerifier inside real Fabric 0.20.1 (both client and dedicated server)
to check every cross-class type, method, field, and InvokeDynamic reference across all vanilla
classes (patched + unpatched + post-Mixin hand-written patch targets), all 8 Forge-added MC
classes, and all remapped Forge universal API classes.

Enforces a strict, exhaustive unreachability classifier on every single caller:
- Zero INACCESSIBLE_* or STATIC_MISMATCH errors allowed anywhere (client or server).
- Every remaining missing reference must match an explicitly justified, runtime-unreachable
  category (and server-side client-only missing classes are cross-checked against client scan).
- Any single unclassified reference fails verification (exit code 1).
"""

from __future__ import annotations

import argparse
import io
import json
import os
import shutil
import struct
import subprocess
import sys
import zipfile
from collections import Counter, deque
from pathlib import Path

from env_utils import (
    default_low_priority,
    default_max_threads,
    java17_exe,
    jvm_thread_limit_args,
    run_subprocess,
)
from verify_bytecode import build_fabric_client_classpath
from verify_fabric_api import get_fabric_classpath

ROOT = Path(__file__).resolve().parent.parent
CACHE = ROOT / ".cache"
OUT_ANALYSIS = CACHE / "analysis"
OUT_PROBE = CACHE / "probe"
FABRIC_API_JAR = CACHE / "downloads" / "fabric-api-0.92.13+1.20.1.jar"
KERNEL_JAR = ROOT / "kernel" / "build" / "libs" / "artynis-rotcennoc-kernel-0.1.0.jar"
PATCHES_JAR = ROOT / "patches" / "build" / "libs" / "artynis-rotcennoc-patches-0.1.0.jar"

MIXINEXTRAS_GEN_PREFIX = "com/llamalad7/mixinextras/sugar/impl/ref/generated/"
MIXINEXTRAS_REF_PREFIX = "com/llamalad7/mixinextras/sugar/ref/"

FORBIDDEN_KINDS = {
    "INACCESSIBLE_CLASS",
    "INACCESSIBLE_FIELD",
    "INACCESSIBLE_METHOD",
    "STATIC_MISMATCH",
}

CATEGORY_DESCRIPTIONS = {
    "client_macos_objc_bridge": (
        "Vanilla MacosUtil (class_6417) -> ca.weblite.objc.* (macOS-only library guarded by Minecraft.ON_OSX; "
        "absent on Linux/Windows per Mojang OS library rules)."
    ),
    "t25_mixinextras_generated_localref": (
        "Post-Mixin hand-written patch target -> MixinExtras @Share runtime-generated Local*RefImpl class "
        "(com/llamalad7/mixinextras/sugar/impl/ref/generated/Local*RefImpl, verified against bundled "
        "com/llamalad7/mixinextras/sugar/ref/Local*Ref interfaces on the Fabric classpath)."
    ),
    "t25_fabric_api_untransformed_iface_target": (
        "Post-Mixin hand-written patch target invoking a method injected by an active Fabric API module "
        "(verified against fabric-api loom:injected_interfaces and active @Mixin bytecode) onto a Minecraft "
        "target class outside post_mixin_patch_targets (loaded pre-Mixin by CrossClassReferenceVerifier)."
    ),
    "server_forge_client_pkg": (
        "Forge client-only classes (net/minecraftforge/client/**, ForgeSnapshotsModClient, "
        "ForgeSpawnEggItem$ColorRegisterHandler) referencing client-only Minecraft classes or members inherited "
        "from missing client superclasses; never loaded on dedicated server (identical on real Forge server)."
    ),
    "server_forge_client_fluid_ext": (
        "ForgeMod$2$1#getTintColor (IClientFluidTypeExtensions) -> BiomeColors (class_1163); only invoked by "
        "FluidType.initializeClient on physical client."
    ),
    "server_forge_datagen_only": (
        "Forge DataGen classes (ExistingFileHelper, ForgeSpriteSourceProvider, SpriteSourceProvider) -> client "
        "texture/resource classes; only executed under runData, never on dedicated server."
    ),
    "server_forge_client_network_overload": (
        "DualStackUtils#checkIPv6(String) -> ServerNameResolver/ServerAddress/ResolvedServerAddress; client-only "
        "overload used by ConnectScreen/ServerStatusPinger (server calls checkIPv6(InetAddress))."
    ),
    "server_forge_dist_guarded_gui": (
        "PlayMessages$OpenContainer#lambda$handle$* -> MenuScreens/MenuAccess/LocalPlayer/Minecraft; guarded by "
        "DistExecutor.unsafeRunWhenOn(Dist.CLIENT, ...), never executed on dedicated server."
    ),
    "server_forge_client_network_handlers": (
        "Client-only network send/receive paths (PlayMessages$SpawnEntity#lambda$handle$1, "
        "PacketDistributor#lambda$clientToServer$4, SimpleChannel#sendToServer, ConfigSync#receiveSyncedConfig) "
        "referencing Minecraft/ClientLevel/ClientPacketListener; never invoked on dedicated server."
    ),
    "server_forge_logical_sided_client": (
        "LogicalSidedProvider#lambda$static$0 (CLIENTWORLD provider) -> Minecraft (class_310); only invoked when "
        "LogicalSide == CLIENT."
    ),
    "server_forge_client_config_screen": (
        "MinecraftForge#lambda$registerConfigScreen$0 -> Screen (class_437); ModListScreen Config button factory, "
        "only invoked on physical client."
    ),
    "server_vanilla_client_recipe_book": (
        "RecipeBookMenu#getRecipeBookCategories (class_1729) -> RecipeBookCategories (class_314); client-only "
        "recipe book UI hook, never called on dedicated server."
    ),
    "server_vanilla_dedicated_lan_pinger": (
        "DedicatedServer (class_3176) -> LanServerPinger (class_1133); resolved on dedicated server by "
        "ForgeApiRemapper's server-extra MC jar mirroring Forge's merged server jar."
    ),
}


def _skip_annotation_element_value(
    data: bytes,
    pos: int,
    cp_utf8: dict[int, str],
    collect_targets: list[str] | None = None,
) -> int:
    tag = chr(data[pos])
    pos += 1
    if tag in "BCDFIJSZs":
        val_idx = struct.unpack_from(">H", data, pos)[0]
        pos += 2
        if tag == "s" and collect_targets is not None and val_idx in cp_utf8:
            raw = cp_utf8[val_idx].strip().replace(".", "/")
            if raw:
                collect_targets.append(raw)
        return pos
    if tag == "e":
        return pos + 4
    if tag == "c":
        desc_idx = struct.unpack_from(">H", data, pos)[0]
        pos += 2
        if collect_targets is not None and desc_idx in cp_utf8:
            desc = cp_utf8[desc_idx]
            if desc.startswith("L") and desc.endswith(";"):
                collect_targets.append(desc[1:-1])
        return pos
    if tag == "@":
        pos, _ = _parse_single_annotation(data, pos, cp_utf8)
        return pos
    if tag == "[":
        count = struct.unpack_from(">H", data, pos)[0]
        pos += 2
        for _ in range(count):
            pos = _skip_annotation_element_value(data, pos, cp_utf8, collect_targets)
        return pos
    raise ValueError(f"Unknown JVM annotation element tag {tag!r} at offset {pos - 1}")


def _parse_single_annotation(
    data: bytes,
    pos: int,
    cp_utf8: dict[int, str],
) -> tuple[int, list[str]]:
    type_idx, num_pairs = struct.unpack_from(">HH", data, pos)
    pos += 4
    is_mixin = cp_utf8.get(type_idx) == "Lorg/spongepowered/asm/mixin/Mixin;"
    targets: list[str] = []
    for _ in range(num_pairs):
        name_idx = struct.unpack_from(">H", data, pos)[0]
        pos += 2
        pair_name = cp_utf8.get(name_idx, "")
        if is_mixin and pair_name in ("value", "targets"):
            pos = _skip_annotation_element_value(data, pos, cp_utf8, targets)
        else:
            pos = _skip_annotation_element_value(data, pos, cp_utf8, None)
    return pos, targets


def _parse_mixin_annotation_targets(
    data: bytes,
    start: int,
    end: int,
    cp_utf8: dict[int, str],
) -> list[str]:
    pos = start
    num_ann = struct.unpack_from(">H", data, pos)[0]
    pos += 2
    targets: list[str] = []
    for _ in range(num_ann):
        pos, item_targets = _parse_single_annotation(data, pos, cp_utf8)
        targets.extend(item_targets)
    if pos != end:
        raise ValueError(f"Annotation attribute length mismatch: parsed={pos} expected={end}")
    return targets


def _parse_classfile_info(
    data: bytes,
) -> tuple[str, str | None, list[str], list[tuple[int, str]], list[str]]:
    magic, _minor, _major, cp_count = struct.unpack_from(">IHHH", data, 0)
    if magic != 0xCAFEBABE:
        raise ValueError(f"Invalid classfile magic: {magic:#x}")
    off = 10
    cp_utf8: dict[int, str] = {}
    cp_class_name_idx: dict[int, int] = {}
    idx = 1
    while idx < cp_count:
        tag = data[off]
        off += 1
        if tag == 1:
            ln = struct.unpack_from(">H", data, off)[0]
            off += 2
            cp_utf8[idx] = data[off:off + ln].decode("utf-8", errors="replace")
            off += ln
        elif tag in (3, 4):
            off += 4
        elif tag in (5, 6):
            off += 8
            idx += 2
            continue
        elif tag == 7:
            cp_class_name_idx[idx] = struct.unpack_from(">H", data, off)[0]
            off += 2
        elif tag in (8, 16, 19, 20):
            off += 2
        elif tag in (9, 10, 11, 12, 17, 18):
            off += 4
        elif tag == 15:
            off += 3
        else:
            raise ValueError(f"Unknown constant-pool tag {tag} at index {idx}")
        idx += 1

    _access, this_idx, super_idx, if_count = struct.unpack_from(">HHHH", data, off)
    off += 8
    this_name = cp_utf8[cp_class_name_idx[this_idx]]
    super_name = cp_utf8[cp_class_name_idx[super_idx]] if super_idx != 0 else None
    ifaces: list[str] = []
    for _ in range(if_count):
        i_idx = struct.unpack_from(">H", data, off)[0]
        off += 2
        ifaces.append(cp_utf8[cp_class_name_idx[i_idx]])

    fields_count = struct.unpack_from(">H", data, off)[0]
    off += 2
    for _ in range(fields_count):
        _f_acc, _f_name, _f_desc, f_attrs = struct.unpack_from(">HHHH", data, off)
        off += 8
        for _ in range(f_attrs):
            _a_name, a_len = struct.unpack_from(">HI", data, off)
            off += 6 + a_len

    methods_count = struct.unpack_from(">H", data, off)[0]
    off += 2
    methods: list[tuple[int, str]] = []
    for _ in range(methods_count):
        m_acc, m_name, m_desc, m_attrs = struct.unpack_from(">HHHH", data, off)
        off += 8
        methods.append((m_acc, cp_utf8[m_name] + cp_utf8[m_desc]))
        for _ in range(m_attrs):
            _a_name, a_len = struct.unpack_from(">HI", data, off)
            off += 6 + a_len

    cls_attrs = struct.unpack_from(">H", data, off)[0]
    off += 2
    mixin_targets: list[str] = []
    for _ in range(cls_attrs):
        a_name_idx, a_len = struct.unpack_from(">HI", data, off)
        off += 6
        a_name = cp_utf8.get(a_name_idx, "")
        if a_name in ("RuntimeInvisibleAnnotations", "RuntimeVisibleAnnotations"):
            mixin_targets.extend(_parse_mixin_annotation_targets(data, off, off + a_len, cp_utf8))
        off += a_len

    return this_name, super_name, ifaces, methods, mixin_targets


def _iter_jar_and_nested_zips(jar_path: Path):
    if not jar_path.is_file():
        return
    with zipfile.ZipFile(jar_path) as outer:
        yield outer
        for zi in outer.infolist():
            if zi.filename.startswith("META-INF/jars/") and zi.filename.endswith(".jar"):
                nested_bytes = outer.read(zi)
                with zipfile.ZipFile(io.BytesIO(nested_bytes)) as inner:
                    yield inner


def _env_matches_side(env_val: str | None, side: str) -> bool:
    env = (env_val or "*").strip().lower()
    if env in ("", "*"):
        return True
    return env == side


def load_verified_mixinextras_localrefs(side: str, cp_entries: list[str] | None = None) -> set[str]:
    if cp_entries is None:
        try:
            if side == "client":
                cp_entries, _, _ = build_fabric_client_classpath()
            else:
                cp_entries, _ = get_fabric_classpath("server")
        except Exception:
            return set()

    generated_targets: set[str] = set()
    for entry in cp_entries:
        p = Path(entry)
        if not p.is_file() or p.suffix.lower() != ".jar":
            continue
        for zf in _iter_jar_and_nested_zips(p):
            for name in zf.namelist():
                if not name.startswith(MIXINEXTRAS_REF_PREFIX) or not name.endswith("Ref.class"):
                    continue
                base = name[len(MIXINEXTRAS_REF_PREFIX):-6]
                if "/" not in base and base.startswith("Local"):
                    generated_targets.add(f"{MIXINEXTRAS_GEN_PREFIX}{base}Impl")
    return generated_targets


def load_verified_fabric_api_injected_methods(
    side: str,
    fabric_api_jar: Path = FABRIC_API_JAR,
) -> dict[str, set[str]]:
    if not fabric_api_jar.is_file():
        return {}

    all_classes: dict[str, tuple[str | None, list[str], list[tuple[int, str]], list[str]]] = {}
    for zf in _iter_jar_and_nested_zips(fabric_api_jar):
        for zi in zf.infolist():
            fn = zi.filename
            if (
                zi.is_dir()
                or not fn.endswith(".class")
                or fn == "module-info.class"
                or fn.startswith("META-INF/versions/")
            ):
                continue
            cls_info = _parse_classfile_info(zf.read(zi))
            all_classes[cls_info[0]] = (cls_info[1], cls_info[2], cls_info[3], cls_info[4])

    injected_ifaces_by_owner: dict[str, set[str]] = {}
    injected_methods_by_owner: dict[str, set[str]] = {}

    for zf in _iter_jar_and_nested_zips(fabric_api_jar):
        if "fabric.mod.json" not in zf.namelist():
            continue
        mod_json = json.loads(zf.read("fabric.mod.json").decode("utf-8"))
        if not _env_matches_side(mod_json.get("environment"), side):
            continue

        custom = mod_json.get("custom")
        if isinstance(custom, dict):
            loom_ifaces = custom.get("loom:injected_interfaces")
            if isinstance(loom_ifaces, dict):
                for mc_cls, iface_list in loom_ifaces.items():
                    if not isinstance(iface_list, list):
                        continue
                    owner = str(mc_cls).replace(".", "/")
                    for iface in iface_list:
                        injected_ifaces_by_owner.setdefault(owner, set()).add(
                            str(iface).replace(".", "/")
                        )

        mixins_decl = mod_json.get("mixins")
        if isinstance(mixins_decl, list):
            for m_item in mixins_decl:
                if isinstance(m_item, str):
                    cfg_name = m_item
                    cfg_env = "*"
                elif isinstance(m_item, dict):
                    cfg_name = str(m_item.get("config", ""))
                    cfg_env = str(m_item.get("environment", "*"))
                else:
                    continue
                if not cfg_name or not _env_matches_side(cfg_env, side) or cfg_name not in zf.namelist():
                    continue
                cfg = json.loads(zf.read(cfg_name).decode("utf-8"))
                pkg = str(cfg.get("package", "")).replace(".", "/").strip("/")
                entries: list[str] = []
                for key in ("mixins", "client" if side == "client" else "server"):
                    arr = cfg.get(key)
                    if isinstance(arr, list):
                        entries.extend(str(x) for x in arr if isinstance(x, str))
                for rel_cls in entries:
                    rel_internal = rel_cls.replace(".", "/")
                    full_internal = f"{pkg}/{rel_internal}" if pkg else rel_internal
                    info = all_classes.get(full_internal)
                    if info is None:
                        continue
                    _sup, m_ifaces, m_methods, m_targets = info
                    for tgt in m_targets:
                        for ifc in m_ifaces:
                            injected_ifaces_by_owner.setdefault(tgt, set()).add(ifc)
                        for m_acc, m_sig in m_methods:
                            if (m_acc & 0x0001) != 0 and not m_sig.startswith("<"):
                                injected_methods_by_owner.setdefault(tgt, set()).add(m_sig)

    for owner, root_ifaces in injected_ifaces_by_owner.items():
        queue = deque(root_ifaces)
        seen: set[str] = set()
        dest = injected_methods_by_owner.setdefault(owner, set())
        while queue:
            cur = queue.popleft()
            if cur in seen:
                continue
            seen.add(cur)
            info = all_classes.get(cur)
            if info is None:
                continue
            sup, ifaces, methods, _ = info
            if sup and sup != "java/lang/Object":
                queue.append(sup)
            queue.extend(ifaces)
            for _m_acc, m_sig in methods:
                if not m_sig.startswith("<"):
                    dest.add(m_sig)

    return injected_methods_by_owner


def stage_mods(run_dir: Path) -> None:
    mods_dir = run_dir / "mods"
    mods_dir.mkdir(parents=True, exist_ok=True)
    for f in mods_dir.glob("*.jar"):
        f.unlink()
    shutil.copy2(FABRIC_API_JAR, mods_dir / FABRIC_API_JAR.name)
    shutil.copy2(KERNEL_JAR, mods_dir / KERNEL_JAR.name)
    shutil.copy2(PATCHES_JAR, mods_dir / PATCHES_JAR.name)


def run_side(side: str, max_threads: int, low_priority: bool) -> dict:
    run_dir = CACHE / f"crossref-verify-{side}"
    stage_mods(run_dir)
    if side == "server":
        (run_dir / "eula.txt").write_text("eula=true\n", encoding="utf-8")

    out_json = OUT_ANALYSIS / f"crossref_verify_{side}.json"
    out_txt = OUT_ANALYSIS / f"crossref_verify_{side}.txt"
    probe_txt = OUT_PROBE / f"crossref_verify_{side}.txt"
    log_file = CACHE / "logs" / f"crossref_verify_{side}.log"
    out_json.parent.mkdir(parents=True, exist_ok=True)
    probe_txt.parent.mkdir(parents=True, exist_ok=True)
    log_file.parent.mkdir(parents=True, exist_ok=True)
    if out_json.exists():
        out_json.unlink()

    if side == "client":
        cp_entries, main_class, meta = build_fabric_client_classpath()
        cmd = [
            java17_exe(),
            "-Xmx3G",
            *jvm_thread_limit_args(max_threads),
            "-Djava.awt.headless=true",
            f"-Djava.library.path={meta['natives_dir']}",
            "-DFabricMcEmu= net.minecraft.client.main.Main ",
            f"-Dartynis.cache.dir={CACHE}",
            f"-Dartynis.manifest.path={ROOT / 'patches' / 'manifest.json'}",
            f"-Dartynis.conflicts.path={ROOT / 'patches' / 'conflicts.json'}",
            f"-Dartynis.verify.crossref.out={out_json}",
            "-Dartynis.verify.crossref.exit=true",
            "-cp", os.pathsep.join(cp_entries),
            main_class,
            "--username", "ArtynisCrossRef",
            "--version", "fabric-loader-0.20.1-1.20.1",
            "--gameDir", str(run_dir),
            "--assetsDir", meta["assets_dir"],
            "--assetIndex", meta["asset_index"],
            "--uuid", "00000000000030009000000000000001",
            "--accessToken", "0",
            "--userType", "legacy",
            "--versionType", "release",
        ]
    else:
        cp_entries, _meta = get_fabric_classpath("server")
        cmd = [
            java17_exe(),
            "-Xmx2G",
            *jvm_thread_limit_args(max_threads),
            f"-Dartynis.cache.dir={CACHE}",
            f"-Dartynis.manifest.path={ROOT / 'patches' / 'manifest.json'}",
            f"-Dartynis.conflicts.path={ROOT / 'patches' / 'conflicts.json'}",
            f"-Dartynis.verify.crossref.out={out_json}",
            "-Dartynis.verify.crossref.exit=true",
            "-cp", os.pathsep.join(cp_entries),
            "net.fabricmc.loader.impl.launch.knot.KnotServer",
            "nogui",
        ]

    with log_file.open("w", encoding="utf-8", errors="replace") as lf:
        proc = run_subprocess(cmd, cwd=run_dir, stdout=lf, stderr=subprocess.STDOUT, timeout=240, low_priority=low_priority)

    if proc.returncode != 0 or not out_json.exists():
        tail = log_file.read_text(encoding="utf-8", errors="replace")[-3000:]
        raise RuntimeError(f"CrossClassReferenceVerifier ({side}) failed (exit={proc.returncode}):\n{tail}")

    if out_txt.exists():
        shutil.copy2(out_txt, probe_txt)

    res = json.loads(out_json.read_text(encoding="utf-8"))
    print(f"=== CROSS-CLASS REFERENCE CHECK ({side.upper()}) ===")
    print(f"  Scanned: patched={res['patched_vanilla_scanned']}, unpatched={res['unpatched_vanilla_scanned']}, "
          f"added_mc={res['added_mc_scanned']}, forge_universal={res['forge_universal_scanned']}, "
          f"post_mixin_patch_targets={res.get('post_mixin_patch_targets', [])}")
    print(f"  Refs checked:    {res['total_refs_checked']}")
    print(f"  Total issues:    {res['total_issues']} (unique targets: {res['unique_issue_targets']})")
    print(f"  By kind:         {res['issues_by_kind']}")
    print(f"  By source group: {res['issues_by_source_group']}")
    print(f"  Elapsed:         {res['elapsed_ms']} ms")
    return res


def classify_caller(
    side: str,
    source_group: str,
    kind: str,
    target: str,
    caller: str,
    client_missing_classes: set[str],
    post_mixin_targets: set[str] | None = None,
    verified_mixinextras_refs: set[str] | None = None,
    verified_fabric_api_methods: dict[str, set[str]] | None = None,
) -> str | None:
    if kind in FORBIDDEN_KINDS:
        return None
    caller_class, _, caller_method = caller.partition("#")

    if source_group == "patched_vanilla" and post_mixin_targets and caller_class in post_mixin_targets:
        if (
            kind == "MISSING_CLASS"
            and verified_mixinextras_refs
            and target in verified_mixinextras_refs
        ):
            return "t25_mixinextras_generated_localref"
        if kind == "MISSING_METHOD" and verified_fabric_api_methods:
            target_owner, _, target_sig = target.partition("#")
            if (
                target_owner
                and target_sig
                and target_owner not in post_mixin_targets
                and target_sig in verified_fabric_api_methods.get(target_owner, ())
            ):
                return "t25_fabric_api_untransformed_iface_target"

    if side == "client":
        if (
            source_group == "unpatched_vanilla"
            and kind == "MISSING_CLASS"
            and caller_class == "net/minecraft/class_6417"
            and target.startswith("ca/weblite/objc/")
        ):
            return "client_macos_objc_bridge"
        return None

    # Dedicated server side: every missing reference must be provably client-only or DataGen-only
    # and for MISSING_CLASS, the target must NOT be missing on client.
    if kind == "MISSING_CLASS" and target in client_missing_classes:
        return None

    if source_group == "forge_universal":
        if caller_class.startswith("net/minecraftforge/client/") or caller_class in {
            "net/minecraftforge/forge/snapshots/ForgeSnapshotsModClient",
            "net/minecraftforge/common/ForgeSpawnEggItem$ColorRegisterHandler",
        }:
            if kind == "MISSING_CLASS":
                return "server_forge_client_pkg"
            if kind in ("MISSING_FIELD", "MISSING_METHOD"):
                owner = target.split("#", 1)[0].split(".", 1)[0]
                if owner.startswith("net/minecraftforge/client/") or owner.startswith("net/minecraft/") or owner.startswith("com/mojang/"):
                    return "server_forge_client_pkg"
            return None

        if (
            kind == "MISSING_CLASS"
            and caller_class == "net/minecraftforge/common/ForgeMod$2$1"
            and caller_method.startswith("getTintColor(")
            and target == "net/minecraft/class_1163"
        ):
            return "server_forge_client_fluid_ext"

        if (
            kind == "MISSING_CLASS"
            and caller_class in {
                "net/minecraftforge/common/data/ExistingFileHelper",
                "net/minecraftforge/common/data/ForgeSpriteSourceProvider",
                "net/minecraftforge/common/data/SpriteSourceProvider",
            }
            and target in {
                "net/minecraft/class_1064",
                "net/minecraft/class_1065",
                "net/minecraft/class_7955",
                "net/minecraft/class_7952",
            }
        ):
            return "server_forge_datagen_only"

        if (
            kind == "MISSING_CLASS"
            and caller == "net/minecraftforge/network/DualStackUtils#checkIPv6(Ljava/lang/String;)Z"
            and target in {
                "net/minecraft/class_6370",
                "net/minecraft/class_639",
                "net/minecraft/class_6368",
            }
        ):
            return "server_forge_client_network_overload"

        if (
            kind == "MISSING_CLASS"
            and caller_class == "net/minecraftforge/network/PlayMessages$OpenContainer"
            and caller_method.startswith("lambda$handle$")
            and target in {
                "net/minecraft/class_3929",
                "net/minecraft/class_3929$class_3930",
                "net/minecraft/class_3936",
                "net/minecraft/class_746",
                "net/minecraft/class_310",
            }
        ):
            return "server_forge_dist_guarded_gui"

        if kind == "MISSING_CLASS" and (
            (caller_class == "net/minecraftforge/network/PlayMessages$SpawnEntity"
             and caller_method.startswith("lambda$handle$")
             and target == "net/minecraft/class_638")
            or (caller == "net/minecraftforge/network/PacketDistributor#lambda$clientToServer$4(Lnet/minecraft/class_2596;)V"
                and target in {"net/minecraft/class_634", "net/minecraft/class_310"})
            or (caller == "net/minecraftforge/network/simple/SimpleChannel#sendToServer(Ljava/lang/Object;)V"
                and target in {"net/minecraft/class_634", "net/minecraft/class_310"})
            or (caller == "net/minecraftforge/network/ConfigSync#receiveSyncedConfig(Lnet/minecraftforge/network/HandshakeMessages$S2CConfigData;Ljava/util/function/Supplier;)V"
                and target == "net/minecraft/class_310")
        ):
            return "server_forge_client_network_handlers"

        if (
            kind == "MISSING_CLASS"
            and caller == "net/minecraftforge/common/util/LogicalSidedProvider#lambda$static$0(Ljava/util/function/Supplier;)Ljava/util/Optional;"
            and target == "net/minecraft/class_310"
        ):
            return "server_forge_logical_sided_client"

        if (
            kind == "MISSING_CLASS"
            and caller == "net/minecraftforge/common/MinecraftForge#lambda$registerConfigScreen$0(Ljava/util/function/Function;Lnet/minecraft/class_310;Lnet/minecraft/class_437;)Lnet/minecraft/class_437;"
            and target == "net/minecraft/class_437"
        ):
            return "server_forge_client_config_screen"

        return None

    if source_group == "patched_vanilla":
        if (
            kind == "MISSING_CLASS"
            and caller == "net/minecraft/class_1729#getRecipeBookCategories()Ljava/util/List;"
            and target == "net/minecraft/class_314"
        ):
            return "server_vanilla_client_recipe_book"
        if (
            kind == "MISSING_CLASS"
            and caller_class == "net/minecraft/class_3176"
            and target == "net/minecraft/class_1133"
        ):
            return "server_vanilla_dedicated_lan_pinger"
        return None

    return None


def classify_side(
    side: str,
    report: dict,
    client_missing_classes: set[str],
    verified_mixinextras_refs: set[str] | None = None,
    verified_fabric_api_methods: dict[str, set[str]] | None = None,
) -> dict:
    category_ref_counts: Counter[str] = Counter()
    category_target_sets: dict[str, set[str]] = {}
    unclassified: list[dict] = []
    post_mixin_targets = set(report.get("post_mixin_patch_targets", []))
    if verified_mixinextras_refs is None:
        verified_mixinextras_refs = load_verified_mixinextras_localrefs(side)
    if verified_fabric_api_methods is None:
        verified_fabric_api_methods = load_verified_fabric_api_injected_methods(side)

    for item in report.get("grouped_issues", []):
        source_group = item["source_group"]
        kind = item["kind"]
        target = item["target"]
        count = item["count"]
        callers = item.get("callers") or item.get("sample_callers") or []
        if not callers:
            unclassified.append({**item, "reason": "empty_callers"})
            continue

        caller_counts: dict[str, int] = item.get("caller_counts") or {}
        bad_callers: list[str] = []
        matched_by_cat: Counter[str] = Counter()
        for caller in callers:
            cat = classify_caller(
                side,
                source_group,
                kind,
                target,
                caller,
                client_missing_classes,
                post_mixin_targets=post_mixin_targets,
                verified_mixinextras_refs=verified_mixinextras_refs,
                verified_fabric_api_methods=verified_fabric_api_methods,
            )
            if cat is None:
                bad_callers.append(caller)
            else:
                matched_by_cat[cat] += caller_counts.get(caller, 1)

        if bad_callers:
            unclassified.append({
                "source_group": source_group,
                "kind": kind,
                "target": target,
                "count": count,
                "detail": item.get("detail", ""),
                "unclassified_callers": bad_callers[:20],
            })
        else:
            for cat, c_refs in matched_by_cat.items():
                category_ref_counts[cat] += c_refs
                category_target_sets.setdefault(cat, set()).add(target)

    return {
        "side": side,
        "total_refs_checked": report["total_refs_checked"],
        "total_issues": report["total_issues"],
        "unique_issue_targets": report["unique_issue_targets"],
        "post_mixin_patch_targets": report.get("post_mixin_patch_targets", []),
        "classified_categories": {
            cat: {
                "ref_count": category_ref_counts[cat],
                "unique_targets": len(category_target_sets[cat]),
                "reason": CATEGORY_DESCRIPTIONS[cat],
            }
            for cat in sorted(category_ref_counts)
        },
        "unclassified_count": len(unclassified),
        "unclassified": unclassified,
    }


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--report-only", action="store_true", default=False,
                        help="Emit full categorized reports without failing exit code.")
    parser.add_argument("--max-threads", type=int, default=default_max_threads())
    parser.add_argument("--low-priority", action=argparse.BooleanOptionalAction, default=default_low_priority())
    args = parser.parse_args()

    if not KERNEL_JAR.exists() or not PATCHES_JAR.exists():
        raise FileNotFoundError(f"Missing built jars: {KERNEL_JAR} / {PATCHES_JAR}")

    cli = run_side("client", args.max_threads, args.low_priority)
    srv = run_side("server", args.max_threads, args.low_priority)

    verified_cli_localrefs = load_verified_mixinextras_localrefs("client")
    client_missing_classes = {
        item["target"]
        for item in cli.get("grouped_issues", [])
        if item["kind"] == "MISSING_CLASS" and item["target"] not in verified_cli_localrefs
    }

    cli_cls = classify_side("client", cli, client_missing_classes, verified_mixinextras_refs=verified_cli_localrefs)
    srv_cls = classify_side("server", srv, client_missing_classes)

    summary = {
        "passed": cli_cls["unclassified_count"] == 0 and srv_cls["unclassified_count"] == 0,
        "client": cli_cls,
        "server": srv_cls,
    }
    OUT_ANALYSIS.mkdir(parents=True, exist_ok=True)
    OUT_PROBE.mkdir(parents=True, exist_ok=True)
    (OUT_ANALYSIS / "crossref_classification.json").write_text(
        json.dumps(summary, indent=2, ensure_ascii=False), encoding="utf-8"
    )

    lines = ["=== CRITERION 2 STRICT CLASSIFICATION SUMMARY ==="]
    for side_res in (cli_cls, srv_cls):
        lines.append(
            f"\n[{side_res['side'].upper()}] refs={side_res['total_refs_checked']}, "
            f"total_issues={side_res['total_issues']}, unclassified={side_res['unclassified_count']}, "
            f"post_mixin_patch_targets={side_res['post_mixin_patch_targets']}"
        )
        for cat, info in side_res["classified_categories"].items():
            lines.append(
                f"  - {cat}: {info['ref_count']} refs ({info['unique_targets']} unique targets) :: {info['reason']}"
            )
        for u in side_res["unclassified"][:30]:
            lines.append(
                f"  ! UNCLASSIFIED [{u['source_group']}] {u['kind']} {u['target']} (x{u['count']}) "
                f"callers={u.get('unclassified_callers', [])[:5]}"
            )
    text_summary = "\n".join(lines) + "\n"
    (OUT_PROBE / "crossref_classification.txt").write_text(text_summary, encoding="utf-8")
    print(text_summary)

    if not args.report_only and not summary["passed"]:
        print("[FAIL] Unclassified cross-class reference issues remain.")
        sys.exit(1)
    if summary["passed"]:
        print("[PASS] Criterion 2 verified: 0 unclassified missing/inaccessible cross-class references on client and server.")


if __name__ == "__main__":
    main()
