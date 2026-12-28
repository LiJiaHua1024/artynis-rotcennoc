"""Fetch Modrinth Fabric 1.20.1 mods ranked 101..400 (strictly outside tools/top100_lock.json).

Collects ONLY project metadata, pinned version/file hashes (SHA-1 and SHA-256), required Fabric
1.20.1 dependencies, and fabric.mod.json dependency/environment declarations (ZERO mixin or class
inspection, keeping the exam half completely blind prior to rule freeze per D24).

Usage:
  uv run --project tools python tools/fetch_task10_mods.py --out .cache/task10/candidates.json
"""

from __future__ import annotations

import argparse
import hashlib
import io
import json
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
CACHE = ROOT / ".cache"
TOP100_LOCK = ROOT / "tools" / "top100_lock.json"
FABRIC_API_JAR = CACHE / "downloads" / "fabric-api-0.92.13+1.20.1.jar"
TASK10_MODS_DIR = CACHE / "task10-mods"
TASK10_DEPS_DIR = CACHE / "task10-deps"

USER_AGENT = "artynis-rotcennoc-tools/0.1 (Task10-D24-SampleFetch)"
MC_VERSION = "1.20.1"

# Well-known Fabric mod ID -> Modrinth slug overrides for deps often omitted from Modrinth metadata
KNOWN_MODID_TO_SLUG: dict[str, str] = {
    "cloth-config": "cloth-config",
    "cloth-config2": "cloth-config",
    "cloth-basic-math": "cloth-config",
    "architectury": "architectury-api",
    "fabric-language-kotlin": "fabric-language-kotlin",
    "geckolib": "geckolib",
    "yet_another_config_lib_v3": "yacl",
    "yet-another-config-lib": "yacl",
    "owo": "owo-lib",
    "owo-sentinel": "owo-lib",
    "forgeconfigapiport": "forge-config-api-port",
    "collective": "collective",
    "puzzleslib": "puzzles-lib",
    "moonlight": "moonlight",
    "balm-fabric": "balm",
    "balm": "balm",
    "patchouli": "patchouli",
    "trinkets": "trinkets",
    "cardinal-components": "cardinal-components-api",
    "cardinal-components-base": "cardinal-components-api",
    "cardinal-components-entity": "cardinal-components-api",
    "cardinal-components-world": "cardinal-components-api",
    "cardinal-components-chunk": "cardinal-components-api",
    "cardinal-components-level": "cardinal-components-api",
    "cardinal-components-item": "cardinal-components-api",
    "cardinal-components-block": "cardinal-components-api",
    "cardinal-components-scoreboard": "cardinal-components-api",
    "resourcefullib": "resourceful-lib",
    "resourcefulconfig": "resourceful-config",
    "bookshelf": "bookshelf-lib",
    "konkrete": "konkrete",
    "melody": "melody",
    "terrablender": "terrablender",
    "midnightlib": "midnightlib",
    "placeholder-api": "placeholder-api",
    "iceberg": "iceberg",
    "coroutil": "coroutil",
    "creativecore": "creativecore",
    "sodium": "sodium",
    "iris": "iris",
    "indium": "indium",
    "malilib": "malilib",
    "cicada": "cicada",
    "modmenu": "modmenu",
    "fzzy_config": "fzzy-config",
    "supermartijn642corelib": "supermartijn642s-core-lib",
    "supermartijn642configlib": "supermartijn642s-config-lib",
    "azurelib": "azurelib",
    "azurelibarmor": "azurelib-armor",
    "player-animator": "playeranimator",
    "playeranimator": "playeranimator",
    "smartbrainlib": "smartbrainlib",
    "pehkui": "pehkui",
    "jamlib": "jamlib",
    "cristellib": "cristel-lib",
    "cupboard": "cupboard",
    "glitchcore": "glitchcore",
    "silk-all": "silk",
    "silk-core": "silk",
    "silk-commands": "silk",
    "silk-igui": "silk",
    "silk-nbt": "silk",
    "silk-network": "silk",
    "silk-persistence": "silk",
    "completeconfig-base": "completeconfig",
    "completeconfig": "completeconfig",
    "libipn": "libipn",
    "ukulele": "ukulele",
    "ukus-armor-hud": "ukus-armor-hud",
    "ukus-lib": "ukulib",
    "ukulib": "ukulib",
    "polymer-core": "polymer",
    "polymer-bundled": "polymer",
    "polymer": "polymer",
    "sgui": "sgui",
    "botarium": "botarium",
    "athena": "athena-ctm",
    "prism": "prism-lib",
    "framework": "framework",
    "flywheel": "flywheel",
    "porting_lib": "porting_lib",
    "reach-entity-attributes": "reach-entity-attributes",
    "common-protection-api": "common-protection-api",
    "apoli": "apoli",
    "calio": "calio",
    "origins": "origins",
    "spell_power": "spell-power",
    "spell_engine": "spell-engine",
    "ranged_weapon_api": "ranged-weapon-api",
    "more_rpg_classes": "more-rpg-classes",
    "runes": "runes",
    "projectile_damage": "projectile-damage-attribute",
    "combatroll": "combat-roll",
    "bettercombat": "better-combat",
    "tinyconfig": "tiny-config",
    "structure_pool_api": "structure-pool-api",
    "biolith": "biolith",
    "lithostitched": "lithostitched",
    "yungsapi": "yungs-api",
    "bclib": "bclib",
    "wunderlib": "wunderlib",
    "ohthetreesyoullgrow": "oh-the-trees-youll-grow",
    "corgilib": "corgilib",
    "octolib": "shatterbyte-lib",
    "shatterlib": "shatterbyte-lib",
    "obsidianui": "obsidianui",
    "mru": "mru",
    "txni": "txnilib",
    "txnilib": "txnilib",
    "kuma_api": "kuma-api",
    "ftblibrary": "ftb-library",
    "ftbteams": "ftb-teams",
    "fwaystones": "fabric-waystones",
    "accessories": "accessories",
    "curios": "curios",
    "dataattributes": "data-attributes",
    "attributeslib": "apothic-attributes",
    "additionalentityattributes": "additionalentityattributes",
    "fabric-permissions-api-v0": "fabric-permissions-api",
    "server_translations_api": "server-translations-api",
    "packet_tweaker": "packet-tweaker",
    "satin": "satin-api",
    "canvas": "canvas",
    "continuity": "continuity",
    "entity_texture_features": "entitytexturefeatures",
    "entity_model_features": "entity-model-features",
    "immediatelyfast": "immediatelyfast",
    "distanthorizons": "distanthorizons",
    "lambdynlights": "lambdynamiclights",
    "spruceui": "spruceui",
    "puzzle": "puzzle",
    "puzzle-base": "puzzle",
    "libjf": "libjf",
    "libgui": "libgui",
    "jankson": "jankson",
    "tcdcommons": "tcdcommons",
    "architectury-api": "architectury-api",
    "ad_astra": "ad-astra",
    "create": "create-fabric",
    "cobblemon": "cobblemon",
    "rei": "rei",
    "roughlyenoughitems": "rei",
    "jei": "jei",
    "emi": "emi",
    "jade": "jade",
    "wthit": "wthit",
    "badpackets": "badpackets",
    "rei_plugin_compatibilities": "rei-plugin-compatibilities",
    "doapi": "lets-do-api",
    "meadow": "lets-do-meadow",
    "bakery": "lets-do-bakery",
    "vinery": "lets-do-vinery",
    "candlelight": "lets-do-candlelight",
    "beachparty": "lets-do-beachparty",
    "herbalbrews": "lets-do-herbalbrews",
    "brewery": "lets-do-brewery",
    "nethervinery": "lets-do-nethervinery",
    "bloomingnature": "lets-do-bloomingnature",
    "farm_and_charm": "lets-do-farm-and-charm",
    "furniture": "lets-do-furniture",
    "wilderwild": "wilder-wild",
    "frozenlib": "frozenlib",
    "polylib": "polylib",
    "almanac": "almanac",
    "commonnetworking": "common-network",
    "sound": "sound",
    "configurable": "configurable",
    "moogs_structures": "moogs-structure-lib",
    "villagerstradingplus": "villagerstradingplus",
    "toadlib": "toadlib",
    "bento_box": "bento-box",
    "modder_name_lib": "modder-name-lib",
    "rpl": "rpl",
    "cobblemontrainers": "cobblemontrainers",
    "simply_tooltips": "simply-tooltips",
    "obscure_api": "obscure-api",
    "platform": "platform",
    "unilib": "unilib",
    "fusion": "fusion-connected-textures",
    "nuit": "nuit",
    "pneumaticcraft": "pneumaticcraft-repressurized",
    "fabric-language-scala": "fabric-language-scala",
    "forgified-fabric-api": "forgified-fabric-api",
    "connector": "connector",
    "qsl": "qsl",
    "quilted_fabric_api": "qsl",
    "embeddium": "embeddium",
    "vulkanmod": "vulkanmod",
    "optifabric": "optifabric",
    "nvidium": "nvidium",
    "irisflw": "iris-flw-compat",
    "bobby": "bobby",
    "animatica": "animatica",
    "citresewn": "cit-resewn",
    "fabricskyboxes": "fabricskyboxes",
    "enhancedblockentities": "enhanced-block-entities",
    "exordium": "exordium",
    "dashloader": "dashloader",
    "cullleaves": "cull-leaves",
    "moreculling": "moreculling",
    "entityculling": "entityculling",
    "sodium-extra": "sodium-extra",
    "reeses-sodium-options": "reeses-sodium-options",
    "betterclouds": "better-clouds",
    "make_bubbles_pop": "make-bubbles-pop",
    "particular": "particular",
    "visuality": "visuality",
    "effective": "effective",
    "blur": "blur-fabric",
    "firstperson": "firstperson",
    "notenoughanimations": "not-enough-animations",
    "skinlayers3d": "3dskinlayers",
    "waveycapes": "waveycapes",
    "sound_physics_remastered": "sound-physics-remastered",
    "presencefootsteps": "presence-footsteps",
    "ambientsounds": "ambientsounds",
    "physicsmod": "physicsmod",
    "immersive_portals": "immersiveportals",
    "imm_ptl_core": "immersiveportals",
    "fabricshieldlib": "fabric-shield-lib",
    "reachentityattributes": "reach-entity-attributes",
    "step-height-entity-attribute": "step-height-entity-attribute",
    "pal": "playerabilitylib",
    "playerabilitylib": "playerabilitylib",
    "customportalapi": "custom-portal-api",
    "com_github_llamalad7_mixinextras": "mixinextras",
    "mixinextras": "mixinextras",
    "amecsapi": "amecs",
    "crowdin-translate": "crowdin-translate",
    "blue_endless_jankson": "jankson",
    "kyrptonaught-kyrptconfig": "kyrptconfig",
    "kyrptconfig": "kyrptconfig",
    "org_jetbrains_kotlin_kotlin-stdlib": "fabric-language-kotlin",
    "yet-another-config-lib-v3": "yacl",
    "team_reborn_energy": "techreborn",
    "reborncore": "reborncore",
    "techreborn": "techreborn",
    "botania": "botania",
    "ae2": "ae2",
    "modern_industrialization": "modern-industrialization",
    "indrev": "industrial-revolution",
    "mythicmetals": "mythicmetals",
    "alloy_forgery": "alloy-forgery",
    "bewitchment": "bewitchment",
    "impersonate": "impersonate",
    "terraform-wood-api-v1": "terraform",
    "biomesoplenty": "biomes-o-plenty",
    "sereneseasons": "serene-seasons",
    "toughasnails": "tough-as-nails",
    "farmersdelight": "farmers-delight-refabricated",
    "supplementaries": "supplementaries",
    "friendsandfoes": "friends-and-foes",
    "handcrafted": "handcrafted",
    "betterend": "betterend",
    "betternether": "betternether",
    "adorn": "adorn",
    "chipped": "chipped",
    "macawsbridges": "macaws-bridges",
    "macawsdoors": "macaws-doors",
    "macawsfences": "macaws-fences-and-walls",
    "macawsfurniture": "macaws-furniture",
    "macawslights": "macaws-lights-and-lamps",
    "macawspaintings": "macaws-paintings",
    "macawspaths": "macaws-paths-and-pavings",
    "macawsroofs": "macaws-roofs",
    "macawstrapdoors": "macaws-trapdoors",
    "macawswindows": "macaws-windows",
    "journeymap": "journeymap",
    "xaerominimap": "xaeros-minimap",
    "xaeroworldmap": "xaeros-world-map",
    "voicechat": "simple-voice-chat",
    "plasmovoice": "plasmo-voice",
    "figura": "figura",
    "replaymod": "replaymod",
    "litematica": "litematica",
    "minihud": "minihud",
    "tweakeroo": "tweakeroo",
    "itemscroller": "itemscroller",
    "worldedit": "worldedit",
    "axiom": "axiom",
    "essential": "essential",
    "lithium": "lithium",
    "ferritecore": "ferrite-core",
    "modernfix": "modernfix",
    "c2me": "c2me-fabric",
    "krypton": "krypton",
    "starlight": "starlight",
    "noisium": "noisium",
    "clumps": "clumps",
    "appleskin": "appleskin",
    "mousetweaks": "mouse-tweaks",
    "controlling": "controlling",
    "searchables": "searchables",
    "jadeaddons": "jade-addons-fabric",
    "jeed": "just-enough-effect-descriptions-jeed",
    "polymorph": "polymorph",
    "carryon": "carry-on",
    "corpse": "corpse",
    "gravestones": "gravestones",
    "waystones": "waystones",
    "travelersbackpack": "travelersbackpack",
    "sophisticatedcore": "sophisticated-core-(unofficial-fabric-port)",
    "sophisticatedbackpacks": "sophisticated-backpacks-(unofficial-fabric-port)",
    "toms_storage": "toms-storage",
    "storagedrawers": "extended-drawers",
    "artifacts": "artifacts",
    "curios_api": "curios",
    "gobber2": "gobber",
    "simplyswords": "simply-swords",
    "mcdw": "mcdw",
    "mcda": "mcda",
    "mca": "minecraft-comes-alive-reborn",
    "naturalist": "naturalist",
    "alexsmobs": "alexs-mobs",
    "twilightforest": "the-twilight-forest",
    "aether": "aether",
    "bumblezone": "the-bumblezone-fabric",
    "deeperdarker": "deeperdarker",
    "bosses_of_mass_destruction": "bosses-of-mass-destruction",
    "cataclysm": "l_enders-cataclysm",
    "irons_spellbooks": "irons-spells-n-spellbooks",
    "hexcasting": "hex-casting",
    "paucal": "paucal",
    "spectrum": "spectrum",
    "revelationary": "revelationary",
    "arrowhead": "arrowhead",
    "fractal": "fractal",
    "additionalstructures": "additional-structures",
    "towns_and_towers": "towns-and-towers",
    "dungeons_arise": "when-dungeons-arise",
    "ctov": "ctov",
    "mes": "moogs-end-structures",
    "mvs": "moogs-voyager-structures",
    "mns": "moogs-nether-structures",
    "mss": "moogs-soaring-structures",
    "structory": "structory",
    "tectonic": "tectonic",
    "terralith": "terralith",
    "incendium": "incendium",
    "nullscape": "nullscape",
    "amplified_nether": "amplified-nether",
    "explorify": "explorify",
    "dungeons_enhanced": "dungeons-enhanced",
    "immersive_aircraft": "immersive-aircraft",
    "smallships": "small-ships",
    "automobility": "automobility",
    "valkyrienskies": "valkyrien-skies",
    "eureka": "eureka",
    "clockwork": "create-clockwork",
    "computercraft": "cc-tweaked",
    "openpartiesandclaims": "open-parties-and-claims",
    "flan": "flan",
    "luckperms": "luckperms",
    "spark": "spark",
    "chunky": "chunky",
    "ledger": "ledger",
    "carpet": "carpet",
    "servux": "servux",
    "syncmatica": "syncmatica",
    "grieflogger": "grieflogger",
    "fabric-api": "fabric-api",
    "fabric": "fabric-api",
}

SKIP_DEP_SLUGS = {"fabric-api", "qsl", "quilted-fabric-api", "forge", "minecraft", "fabric-loader"}

RENDER_PIPELINE_DEP_IDS = {
    "sodium",
    "iris",
    "embeddium",
    "indium",
    "canvas",
    "vulkanmod",
    "distanthorizons",
    "entity_texture_features",
    "entity_model_features",
    "continuity",
    "immediatelyfast",
    "optifabric",
    "lambdynlights",
    "nvidium",
    "irisflw",
}

# Pre-run locked D3 rendering-pipeline classification for ranks 101..400, strictly aligned with
# Task 01 / Task 07's D3 scope (Sodium/Iris/shader addons, rendering-engine/culling/baked-BER
# pipeline optimizers, OptiFine/MCPatcher texture/model/skybox/CTM pipeline reimplementations,
# and low-level 3D graphics engine replacements). Determined solely from Modrinth metadata prior
# to running any audit on either split.
RENDER_MOD_REASONS_TASK10: dict[str, str] = {
    "sodium-shadowy-path-blocks": "D3 Sodium lighting/rendering addon",
    "cit-resewn": "D3 OptiFine/MCPatcher CIT texture/model rendering pipeline",
    "ebe": "D3 Block entity rendering pipeline replacement (baked models)",
    "athena-ctm": "D3 Connected block textures (CTM) rendering pipeline",
    "modern-ui": "D3 Low-level OpenGL/3D graphics & text rendering engine",
    "sodium-options-api": "D3 Sodium addon (depends on sodium)",
    "animatica": "D3 OptiFine/MCPatcher animated texture rendering pipeline",
    "sodium-dynamic-lights": "D3 Sodium dynamic lighting addon (depends on sodium, port of lambdynamiclights)",
    "polytone": "D3 OptiFine colormap/biome-color/dynamic-colored-light rendering pipeline",
    "particle-core": "D3 Particle culling & rendering pipeline optimizer",
    "bettergrassify": "D3 OptiFine Better Grass baked block model/rendering pipeline",
    "fusion-connected-textures": "D3 Connected textures & custom model types rendering pipeline",
    "nuit": "D3 Custom skybox rendering pipeline (formerly FabricSkyboxes)",
    "sodium-extras": "D3 Sodium addon (depends on sodium)",
    "cull-leaves": "D3 Leaf face culling rendering optimizer",
    "nuit-interop": "D3 OptiFine/MCPatcher skybox rendering pipeline interop (depends on nuit)",
    "fast-paintings": "D3 Painting rendering pipeline replacement (baked models)",
    "asyncparticles": "D3 GPU-accelerated particle rendering pipeline",
    "better-beds": "D3 Bed block entity rendering pipeline replacement (baked JSON models)",
    "gputape": "D3 Low-level GPU/render-system DSA pipeline optimizer (Sodium/Iris/shader)",
    "geckoanimfix": "D3 Iris/Oculus shader entity-shadow rendering compatibility",
}

BUILTIN_DEP_IDS = {
    "fabricloader",
    "fabric-loader",
    "minecraft",
    "java",
    "fabric",
    "fabric-api",
    "mixinextras",
    "com_github_llamalad7_mixinextras",
}


class RateLimiter:
    def __init__(self, rate_per_sec: float = 4.0) -> None:
        self._interval = 1.0 / rate_per_sec
        self._lock = threading.Lock()
        self._next_time = 0.0

    def wait(self) -> None:
        with self._lock:
            now = time.monotonic()
            if now < self._next_time:
                time.sleep(self._next_time - now)
                now = time.monotonic()
            self._next_time = now + self._interval


API_LIMITER = RateLimiter(rate_per_sec=4.2)


def api_get_json(url: str, retries: int = 6) -> object:
    for attempt in range(retries):
        API_LIMITER.wait()
        req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
        try:
            with urllib.request.urlopen(req, timeout=30) as resp:
                return json.loads(resp.read().decode("utf-8"))
        except urllib.error.HTTPError as exc:
            if exc.code == 404:
                raise
            if exc.code == 429:
                reset = exc.headers.get("X-Ratelimit-Reset") or exc.headers.get("Retry-After")
                delay = float(reset) + 1.0 if reset and reset.replace(".", "", 1).isdigit() else (4.0 * (attempt + 1))
                delay = min(max(delay, 2.0), 65.0)
                print(f"[rate-limit] 429 on {url}, sleeping {delay:.1f}s", flush=True)
                time.sleep(delay)
                continue
            if exc.code >= 500 and attempt < retries - 1:
                time.sleep(2.0 * (attempt + 1))
                continue
            raise
        except (urllib.error.URLError, TimeoutError):
            if attempt == retries - 1:
                raise
            time.sleep(2.0 * (attempt + 1))
    raise RuntimeError(f"Failed GET {url}")


def download_file(url: str, dest: Path, expected_sha1: str | None = None, retries: int = 5) -> tuple[Path, str, str, int]:
    dest.parent.mkdir(parents=True, exist_ok=True)
    if dest.is_file() and dest.stat().st_size > 0:
        data = dest.read_bytes()
        h1 = hashlib.sha1(data).hexdigest()
        if expected_sha1 is None or h1 == expected_sha1:
            return dest, h1, hashlib.sha256(data).hexdigest(), len(data)
    for attempt in range(retries):
        req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
        try:
            with urllib.request.urlopen(req, timeout=90) as resp:
                data = resp.read()
            h1 = hashlib.sha1(data).hexdigest()
            if expected_sha1 is not None and h1 != expected_sha1:
                raise RuntimeError(f"SHA1 mismatch for {url}: expected {expected_sha1}, got {h1}")
            tmp = dest.with_suffix(dest.suffix + ".part")
            tmp.write_bytes(data)
            tmp.replace(dest)
            return dest, h1, hashlib.sha256(data).hexdigest(), len(data)
        except (urllib.error.URLError, TimeoutError):
            if attempt == retries - 1:
                raise
            time.sleep(2.0 * (attempt + 1))
    raise RuntimeError(f"Failed download {url}")


def read_fabric_mod_metadata_only(jar_path: Path | None, raw_bytes: bytes | None = None) -> dict:
    """Reads ONLY fabric.mod.json dependency/environment/id metadata (recursive for JiJ jars).
    Never reads mixin configs, refmaps, or .class files so exam-half code stays uninspected.
    """
    all_ids: set[str] = set()
    top_id = ""
    environment = "*"
    depends: dict[str, object] = {}
    breaks: dict[str, object] = {}
    conflicts: dict[str, object] = {}
    has_fmj = False
    jij_count = 0

    zf = zipfile.ZipFile(io.BytesIO(raw_bytes)) if raw_bytes is not None else zipfile.ZipFile(jar_path)
    with zf:
        names = zf.namelist()
        if "fabric.mod.json" in names:
            has_fmj = True
            try:
                fmj = json.loads(zf.read("fabric.mod.json").decode("utf-8", errors="replace"), strict=False)
                if isinstance(fmj, dict):
                    top_id = str(fmj.get("id", ""))
                    if top_id:
                        all_ids.add(top_id)
                    for p in fmj.get("provides", []) or []:
                        if isinstance(p, str):
                            all_ids.add(p)
                    env_v = fmj.get("environment", "*")
                    if isinstance(env_v, str):
                        environment = env_v
                    if isinstance(fmj.get("depends"), dict):
                        depends = dict(fmj["depends"])
                    if isinstance(fmj.get("breaks"), dict):
                        breaks = dict(fmj["breaks"])
                    if isinstance(fmj.get("conflicts"), dict):
                        conflicts = dict(fmj["conflicts"])
            except Exception:
                pass
        for n in names:
            if n.startswith("META-INF/jars/") and n.endswith(".jar"):
                jij_count += 1
                try:
                    sub = read_fabric_mod_metadata_only(None, zf.read(n))
                    all_ids |= set(sub["all_ids"])
                except Exception:
                    pass

    return {
        "has_fabric_mod_json": has_fmj,
        "mod_id": top_id,
        "all_ids": sorted(all_ids),
        "environment": environment,
        "depends": depends,
        "breaks": breaks,
        "conflicts": conflicts,
        "jij_count": jij_count,
    }


def pick_fabric_1201_version(project_id: str, version_id: str | None = None) -> dict | None:
    if version_id:
        try:
            ver = api_get_json(f"https://api.modrinth.com/v2/version/{version_id}")
            if isinstance(ver, dict) and "fabric" in ver.get("loaders", []) and MC_VERSION in ver.get("game_versions", []):
                return ver
        except Exception:
            pass
    params = urllib.parse.urlencode({
        "loaders": json.dumps(["fabric"]),
        "game_versions": json.dumps([MC_VERSION]),
    })
    versions = api_get_json(f"https://api.modrinth.com/v2/project/{project_id}/version?{params}")
    if not isinstance(versions, list) or not versions:
        return None
    for vtype in ("release", "beta", "alpha"):
        for v in versions:
            if v.get("version_type") == vtype:
                return v
    return versions[0]


def pick_primary_jar(version_obj: dict) -> dict | None:
    files = version_obj.get("files", [])
    for f in files:
        if f.get("primary") and str(f.get("filename", "")).endswith(".jar"):
            return f
    for f in files:
        if str(f.get("filename", "")).endswith(".jar"):
            return f
    return None


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--count", type=int, default=300, help="Number of mods to select (default: 300 for ranks 101..400)")
    parser.add_argument("--out", default=str(CACHE / "task10" / "candidates.json"))
    args = parser.parse_args()

    TASK10_MODS_DIR.mkdir(parents=True, exist_ok=True)
    TASK10_DEPS_DIR.mkdir(parents=True, exist_ok=True)

    fapi_ids: set[str] = set()
    if FABRIC_API_JAR.is_file():
        fapi_meta = read_fabric_mod_metadata_only(FABRIC_API_JAR)
        fapi_ids = set(fapi_meta["all_ids"])
    builtin_ids = BUILTIN_DEP_IDS | fapi_ids

    top100_pids: set[str] = set()
    top100_by_slug: dict[str, dict] = {}
    top100_by_pid: dict[str, dict] = {}
    if TOP100_LOCK.is_file():
        lock = json.loads(TOP100_LOCK.read_text(encoding="utf-8"))
        for m in lock.get("top_mods", []):
            top100_pids.add(m["project_id"])
            top100_by_slug[m["slug"]] = m
            top100_by_pid[m["project_id"]] = m
        for dep in lock.get("external_deps", {}).values():
            top100_by_pid[dep["project_id"]] = dep

    # 1. Paginate Modrinth Fabric 1.20.1 mods sorted by downloads
    facets = json.dumps([["project_type:mod"], ["categories:fabric"], [f"versions:{MC_VERSION}"]])
    raw_hits: list[dict] = []
    seen_pids: set[str] = set()
    offset = 0
    raw_rank = 0
    while len(raw_hits) < args.count + 40 and offset < 700:
        params = urllib.parse.urlencode({
            "facets": facets,
            "index": "downloads",
            "limit": 100,
            "offset": offset,
        })
        data = api_get_json(f"https://api.modrinth.com/v2/search?{params}")
        hits = data.get("hits", [])
        if not hits:
            break
        for hit in hits:
            slug = hit["slug"]
            pid = hit["project_id"]
            if slug == "fabric-api" or pid in seen_pids:
                continue
            seen_pids.add(pid)
            raw_rank += 1
            if pid in top100_pids:
                continue
            raw_hits.append({
                "raw_modrinth_rank": raw_rank,
                "project_id": pid,
                "slug": slug,
                "title": hit.get("title", slug),
                "description": hit.get("description", ""),
                "downloads": hit.get("downloads", 0),
                "categories": hit.get("categories", []),
                "client_side": hit.get("client_side"),
                "server_side": hit.get("server_side"),
            })
        offset += len(hits)

    print(f"[fetch] Collected {len(raw_hits)} out-of-top100 candidates (scanned up to raw rank {raw_rank})", flush=True)

    # 2. Resolve Fabric 1.20.1 jar + download + hash + fabric.mod.json metadata ONLY for first `args.count`
    selected: list[dict] = []
    skipped_no_jar: list[dict] = []
    project_cache: dict[str, dict] = {}
    dep_catalog: dict[str, dict] = {}  # project_id -> dep entry
    dep_modid_to_pid: dict[str, str] = {}

    for cand in raw_hits:
        if len(selected) >= args.count:
            break
        pid = cand["project_id"]
        slug = cand["slug"]
        ver = pick_fabric_1201_version(pid)
        if ver is None:
            skipped_no_jar.append({"slug": slug, "project_id": pid, "reason": "no_fabric_1.20.1_version"})
            continue
        jar_file = pick_primary_jar(ver)
        if jar_file is None:
            skipped_no_jar.append({"slug": slug, "project_id": pid, "reason": "no_jar_file"})
            continue

        rank = 101 + len(selected)
        local_name = f"{rank:03d}_{slug}.jar"
        expected_sha1 = (jar_file.get("hashes") or {}).get("sha1")
        dest, h1, h256, sz = download_file(jar_file["url"], TASK10_MODS_DIR / local_name, expected_sha1=expected_sha1)
        fmj_meta = read_fabric_mod_metadata_only(dest)

        pid_hash = hashlib.sha256(pid.encode("utf-8")).hexdigest()
        split = "dev" if pid_hash[0] in "01234567" else "exam"

        mr_req_deps = [
            {"project_id": d.get("project_id"), "version_id": d.get("version_id")}
            for d in ver.get("dependencies", [])
            if d.get("dependency_type") == "required"
        ]

        entry = {
            "rank": rank,
            "raw_modrinth_rank": cand["raw_modrinth_rank"],
            "project_id": pid,
            "d24_sha256_prefix": pid_hash[:8],
            "split": split,
            "slug": slug,
            "title": cand["title"],
            "description": cand["description"],
            "downloads": cand["downloads"],
            "categories": cand["categories"],
            "client_side": cand["client_side"],
            "server_side": cand["server_side"],
            "version_id": ver["id"],
            "version_number": ver.get("version_number", ""),
            "filename": jar_file["filename"],
            "local_filename": local_name,
            "download_url": jar_file["url"],
            "size": sz,
            "sha1": h1,
            "sha256": h256,
            "fmj_mod_id": fmj_meta["mod_id"],
            "fmj_all_ids": fmj_meta["all_ids"],
            "fmj_environment": fmj_meta["environment"],
            "fmj_depends": sorted(fmj_meta["depends"].keys()),
            "fmj_breaks": sorted(fmj_meta["breaks"].keys()),
            "fmj_conflicts": sorted(fmj_meta["conflicts"].keys()),
            "fmj_has_fabric_mod_json": fmj_meta["has_fabric_mod_json"],
            "modrinth_required_deps_raw": mr_req_deps,
        }
        selected.append(entry)
        if len(selected) % 25 == 0 or len(selected) == args.count:
            print(f"[fetch] Resolved {len(selected)}/{args.count} mods (last={rank}:{slug})", flush=True)

    # Index ONLY top-level fmj_mod_id of selected mods (never JiJ sub-jar IDs!) so a mod that
    # bundles cloth-config/midnightlib/prism in META-INF/jars never shadows the real library mod.
    selected_by_pid = {m["project_id"]: m for m in selected}
    jij_fallback_modid_to_pid: dict[str, str] = {}
    for m in selected:
        top_id = m["fmj_mod_id"]
        if top_id:
            dep_modid_to_pid.setdefault(top_id, m["project_id"])
        for mid in m["fmj_all_ids"]:
            if mid != top_id:
                jij_fallback_modid_to_pid.setdefault(mid, m["project_id"])

    # Helper to register a dependency project (by Modrinth project_id or slug)
    def ensure_dep_by_pid_or_slug(pid: str | None, slug_hint: str | None, ver_id: str | None = None) -> str | None:
        if pid and pid in dep_catalog:
            return pid
        if pid and pid in top100_by_pid:
            t = top100_by_pid[pid]
            local_name = f"dep_{pid}_{t['filename']}"
            dest, h1, h256, sz = download_file(t["download_url"], TASK10_DEPS_DIR / local_name, expected_sha1=t.get("sha1"))
            fmj_meta = read_fabric_mod_metadata_only(dest)
            dep_catalog[pid] = {
                "project_id": pid,
                "slug": t.get("slug", t.get("label", pid)),
                "version_id": t["version_id"],
                "version_number": t.get("version_number", ""),
                "filename": t["filename"],
                "local_filename": local_name,
                "download_url": t["download_url"],
                "size": sz,
                "sha1": h1,
                "sha256": h256,
                "fmj_mod_id": fmj_meta["mod_id"],
                "fmj_all_ids": fmj_meta["all_ids"],
                "fmj_depends": sorted(fmj_meta["depends"].keys()),
                "fmj_environment": fmj_meta["environment"],
                "modrinth_required_deps_raw": [],
            }
            if fmj_meta["mod_id"]:
                dep_modid_to_pid[fmj_meta["mod_id"]] = pid
            for mid in fmj_meta["all_ids"]:
                if mid != fmj_meta["mod_id"]:
                    jij_fallback_modid_to_pid.setdefault(mid, pid)
            return pid

        if not pid and slug_hint and slug_hint in top100_by_slug:
            return ensure_dep_by_pid_or_slug(top100_by_slug[slug_hint]["project_id"], slug_hint, ver_id)

        lookup = pid or slug_hint
        if not lookup:
            return None
        proj = project_cache.get(lookup)
        if proj is None:
            try:
                proj = api_get_json(f"https://api.modrinth.com/v2/project/{urllib.parse.quote(lookup)}")
                project_cache[lookup] = proj
                project_cache[proj["id"]] = proj
                project_cache[proj["slug"]] = proj
            except Exception:
                return None

        resolved_pid = proj["id"]
        resolved_slug = proj["slug"]
        if resolved_slug in SKIP_DEP_SLUGS:
            return None
        if resolved_pid in dep_catalog:
            return resolved_pid

        ver = pick_fabric_1201_version(resolved_pid, ver_id)
        if ver is None:
            return None
        jar_file = pick_primary_jar(ver)
        if jar_file is None:
            return None

        local_name = f"dep_{resolved_pid}_{jar_file['filename']}"
        expected_sha1 = (jar_file.get("hashes") or {}).get("sha1")
        dest, h1, h256, sz = download_file(jar_file["url"], TASK10_DEPS_DIR / local_name, expected_sha1=expected_sha1)
        fmj_meta = read_fabric_mod_metadata_only(dest)
        mr_req = [
            {"project_id": d.get("project_id"), "version_id": d.get("version_id")}
            for d in ver.get("dependencies", [])
            if d.get("dependency_type") == "required"
        ]
        dep_catalog[resolved_pid] = {
            "project_id": resolved_pid,
            "slug": resolved_slug,
            "version_id": ver["id"],
            "version_number": ver.get("version_number", ""),
            "filename": jar_file["filename"],
            "local_filename": local_name,
            "download_url": jar_file["url"],
            "size": sz,
            "sha1": h1,
            "sha256": h256,
            "fmj_mod_id": fmj_meta["mod_id"],
            "fmj_all_ids": fmj_meta["all_ids"],
            "fmj_depends": sorted(fmj_meta["depends"].keys()),
            "fmj_environment": fmj_meta["environment"],
            "modrinth_required_deps_raw": mr_req,
        }
        if fmj_meta["mod_id"]:
            dep_modid_to_pid[fmj_meta["mod_id"]] = resolved_pid
        for mid in fmj_meta["all_ids"]:
            if mid != fmj_meta["mod_id"]:
                jij_fallback_modid_to_pid.setdefault(mid, resolved_pid)
        return resolved_pid

    search_dep_cache: dict[str, str | None] = {}

    def resolve_modid_to_dep_pid(dep_id: str) -> str | None:
        if dep_id in builtin_ids:
            return None
        if dep_id in KNOWN_MODID_TO_SLUG:
            slug = KNOWN_MODID_TO_SLUG[dep_id]
            if slug in SKIP_DEP_SLUGS:
                return None
            pid = ensure_dep_by_pid_or_slug(None, slug)
            if pid is not None:
                return pid
        if dep_id in dep_modid_to_pid:
            return dep_modid_to_pid[dep_id]
        if dep_id in search_dep_cache:
            return search_dep_cache[dep_id]
        # Try direct slug lookup first
        pid = ensure_dep_by_pid_or_slug(None, dep_id)
        if pid is not None and (dep_catalog[pid]["fmj_mod_id"] == dep_id or dep_id in dep_catalog[pid]["fmj_all_ids"]):
            search_dep_cache[dep_id] = pid
            return pid
        # Fallback: Modrinth search by dep_id (prefer top-level mod_id match first)
        try:
            params = urllib.parse.urlencode({
                "query": dep_id,
                "facets": facets,
                "limit": 8,
            })
            data = api_get_json(f"https://api.modrinth.com/v2/search?{params}")
            jij_hit = None
            for hit in data.get("hits", []):
                h_slug = hit.get("slug", "")
                if h_slug in SKIP_DEP_SLUGS:
                    continue
                cand_pid = ensure_dep_by_pid_or_slug(hit["project_id"], h_slug)
                if not cand_pid:
                    continue
                if dep_catalog[cand_pid]["fmj_mod_id"] == dep_id:
                    search_dep_cache[dep_id] = cand_pid
                    return cand_pid
                if jij_hit is None and dep_id in dep_catalog[cand_pid]["fmj_all_ids"]:
                    jij_hit = cand_pid
            if jij_hit is not None:
                search_dep_cache[dep_id] = jij_hit
                return jij_hit
        except Exception:
            pass
        if dep_id in jij_fallback_modid_to_pid:
            fb = jij_fallback_modid_to_pid[dep_id]
            search_dep_cache[dep_id] = fb
            return fb
        search_dep_cache[dep_id] = None
        return None

    # 3. Recursively resolve required deps for all 300 selected mods
    print("[fetch] Resolving required Fabric 1.20.1 dependencies for all 300 mods...", flush=True)
    for idx, mod in enumerate(selected, start=1):
        self_ids = set(mod["fmj_all_ids"])
        dep_pids: list[str] = []
        seen_dep_pids: set[str] = {mod["project_id"]}
        unresolved_deps: list[str] = []

        # Queue items: ("mr", pid, vid) or ("fmj", dep_id, None)
        queue: list[tuple[str, str | None, str | None]] = []
        for d in mod["modrinth_required_deps_raw"]:
            queue.append(("mr", d.get("project_id"), d.get("version_id")))
        for dep_id in mod["fmj_depends"]:
            if dep_id not in builtin_ids and dep_id not in self_ids:
                queue.append(("fmj", dep_id, None))

        covered_ids = set(builtin_ids) | set(self_ids)
        while queue:
            kind, key, vid = queue.pop(0)
            resolved_pid = None
            if kind == "mr":
                dpid = key
                if not dpid and vid:
                    try:
                        vobj = api_get_json(f"https://api.modrinth.com/v2/version/{vid}")
                        dpid = vobj.get("project_id")
                    except Exception:
                        dpid = None
                if not dpid:
                    continue
                if dpid in selected_by_pid:
                    # Dependency is itself in the 101..400 sample; register in dep_catalog too for standalone lookup
                    sm = selected_by_pid[dpid]
                    if dpid not in dep_catalog:
                        dep_catalog[dpid] = {
                            "project_id": dpid,
                            "slug": sm["slug"],
                            "version_id": sm["version_id"],
                            "version_number": sm["version_number"],
                            "filename": sm["filename"],
                            "local_filename": sm["local_filename"],
                            "download_url": sm["download_url"],
                            "size": sm["size"],
                            "sha1": sm["sha1"],
                            "sha256": sm["sha256"],
                            "fmj_mod_id": sm["fmj_mod_id"],
                            "fmj_all_ids": sm["fmj_all_ids"],
                            "fmj_depends": sm["fmj_depends"],
                            "fmj_environment": sm["fmj_environment"],
                            "modrinth_required_deps_raw": sm["modrinth_required_deps_raw"],
                        }
                    resolved_pid = dpid
                else:
                    resolved_pid = ensure_dep_by_pid_or_slug(dpid, None, vid)
                if resolved_pid is None:
                    # Skip fabric-api / builtin
                    pinfo = project_cache.get(dpid, {})
                    if pinfo.get("slug") not in SKIP_DEP_SLUGS:
                        unresolved_deps.append(f"mr:{dpid}")
                    continue
            else:
                assert key is not None
                if key in covered_ids:
                    continue
                resolved_pid = resolve_modid_to_dep_pid(key)
                if resolved_pid is None:
                    unresolved_deps.append(f"fmj:{key}")
                    continue

            if resolved_pid in seen_dep_pids:
                continue
            seen_dep_pids.add(resolved_pid)
            dep_pids.append(resolved_pid)
            d_entry = dep_catalog.get(resolved_pid)
            if d_entry is None and resolved_pid in selected_by_pid:
                sm = selected_by_pid[resolved_pid]
                d_entry = {
                    "project_id": resolved_pid,
                    "slug": sm["slug"],
                    "version_id": sm["version_id"],
                    "version_number": sm["version_number"],
                    "filename": sm["filename"],
                    "local_filename": sm["local_filename"],
                    "download_url": sm["download_url"],
                    "size": sm["size"],
                    "sha1": sm["sha1"],
                    "sha256": sm["sha256"],
                    "fmj_mod_id": sm["fmj_mod_id"],
                    "fmj_all_ids": sm["fmj_all_ids"],
                    "fmj_depends": sm["fmj_depends"],
                    "fmj_environment": sm["fmj_environment"],
                    "modrinth_required_deps_raw": sm["modrinth_required_deps_raw"],
                }
                dep_catalog[resolved_pid] = d_entry
            if d_entry:
                covered_ids |= set(d_entry["fmj_all_ids"])
                for sub_mr in d_entry.get("modrinth_required_deps_raw", []):
                    queue.append(("mr", sub_mr.get("project_id"), sub_mr.get("version_id")))
                for sub_id in d_entry.get("fmj_depends", []):
                    if sub_id not in covered_ids:
                        queue.append(("fmj", sub_id, None))

        mod["resolved_dep_pids"] = dep_pids
        mod["resolved_dep_slugs"] = [dep_catalog[p]["slug"] for p in dep_pids if p in dep_catalog]
        mod["unresolved_deps"] = sorted(set(unresolved_deps))
        all_dep_ids = set(mod["fmj_depends"]) | set(mod["resolved_dep_slugs"])
        mod["depends_on_render_mod"] = bool(all_dep_ids & RENDER_PIPELINE_DEP_IDS)
        render_reason = RENDER_MOD_REASONS_TASK10.get(mod["slug"], "")
        if not render_reason and mod["depends_on_render_mod"]:
            render_reason = "D3 depends on rendering-pipeline mod"
        mod["is_render_mod"] = bool(render_reason)
        mod["render_reason"] = render_reason
        if idx % 50 == 0 or idx == len(selected):
            print(f"[fetch] Resolved deps for {idx}/{len(selected)} mods (dep_catalog={len(dep_catalog)})", flush=True)

    dev_cnt = sum(1 for m in selected if m["split"] == "dev")
    exam_cnt = sum(1 for m in selected if m["split"] == "exam")
    render_cnt = sum(1 for m in selected if m["is_render_mod"])
    render_dev_cnt = sum(1 for m in selected if m["is_render_mod"] and m["split"] == "dev")
    render_exam_cnt = sum(1 for m in selected if m["is_render_mod"] and m["split"] == "exam")
    render_dep_cnt = sum(1 for m in selected if m["depends_on_render_mod"])
    unres_cnt = sum(1 for m in selected if m["unresolved_deps"])

    # Clean internal helper field from dep_catalog before saving
    # Keep only deps actually referenced by at least one selected mod
    used_dep_pids = {p for m in selected for p in m["resolved_dep_pids"]}
    clean_deps = {}
    for pid, d in sorted(dep_catalog.items(), key=lambda kv: kv[1]["slug"]):
        if pid not in used_dep_pids:
            continue
        cd = dict(d)
        cd.pop("modrinth_required_deps_raw", None)
        clean_deps[pid] = cd
    for m in selected:
        m.pop("modrinth_required_deps_raw", None)

    out_payload = {
        "schema_version": 1,
        "mc_version": MC_VERSION,
        "fabric_api_version": "0.92.13+1.20.1",
        "fetched_at_utc": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()),
        "summary": {
            "total_mods": len(selected),
            "dev_count": dev_cnt,
            "exam_count": exam_cnt,
            "render_mod_count": render_cnt,
            "render_dev_count": render_dev_cnt,
            "render_exam_count": render_exam_cnt,
            "non_render_dev_count": dev_cnt - render_dev_cnt,
            "non_render_exam_count": exam_cnt - render_exam_cnt,
            "depends_on_render_mod_count": render_dep_cnt,
            "with_unresolved_deps": unres_cnt,
            "dep_catalog_count": len(clean_deps),
            "skipped_no_jar": len(skipped_no_jar),
        },
        "skipped_no_jar": skipped_no_jar,
        "deps": clean_deps,
        "mods": selected,
    }
    out_path = Path(args.out)
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(json.dumps(out_payload, indent=2, ensure_ascii=False), encoding="utf-8")
    print(
        f"[fetch] Done -> {out_path} | total={len(selected)} dev={dev_cnt} exam={exam_cnt} "
        f"render_dep={render_dep_cnt} unresolved={unres_cnt} deps={len(clean_deps)}",
        flush=True,
    )


if __name__ == "__main__":
    main()
