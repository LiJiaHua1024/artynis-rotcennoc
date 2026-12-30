"""Task 23 verifier: handwritten common/server conflicts with other Fabric mods.

Group looting (LootingEnchantFunction#m_7372_ / LootItemRandomChanceWithLootingCondition#test):
  --phase tests:
    1. Clean Real Forge baseline succeeds for s17_looting_modifier.
    2. Every looting Forge single-hunk revert is caught by fast-catalog patch-reverts.
    3. testmods/fabric-looting-test passes on Pure Fabric.
    4. Stripping each targeted injection from that test mod makes it fail.
  --phase impl:
    1. Fabric+Artynis matches the Real Forge scenario trace through CompareMain.
    2. fabric-looting-test on Fabric+Artynis exactly matches Pure Fabric with no extra ERRORs.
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
from verify_fabric_api import get_fabric_classpath
from verify_bytecode import build_fabric_client_classpath
from verify_task07_c1_c2_c4 import HARNESS_JAR, TESTMOD_JAR, launch_fabric_client, launch_fabric_server, run_proc, write_client_options
from verify_task07_c5_top100_worldrun import filter_extra_errors
from verify_task09_repros import FABRIC_API_JAR, KERNEL_JAR, PATCHES_JAR, build_fabric_repro
from verify_world_run import diff_records, extract_warn_error_records

ROOT = Path(__file__).resolve().parent.parent
CACHE = ROOT / ".cache"
OUT_ANALYSIS = CACHE / "analysis"
OUT_LOGS = CACHE / "logs" / "task23-conflicts"

RULES_JSON = ROOT / "verifier" / "rules.json"
CLIENT_RULES_JSON = ROOT / "verifier" / "client-rules.json"
MUTATIONS_JSON = ROOT / "verifier" / "mutations.json"
CLIENT_MUTATIONS_JSON = ROOT / "verifier" / "client-mutations.json"
CLIENT_SCENARIOS_TXT = ROOT / "verifier" / "client-scenarios.txt"
VERIFIER_JAR = ROOT / "verifier" / "build" / "libs" / "artynis-rotcennoc-verifier-0.1.0.jar"
FABRIC_LOOTING_DIR = ROOT / "testmods" / "fabric-looting-test"
FABRIC_LOOTING_JAR = FABRIC_LOOTING_DIR / "build" / "libs" / "fabric-looting-test-0.1.0.jar"
FABRIC_PROJECTILE_DIR = ROOT / "testmods" / "fabric-projectile-test"
FABRIC_PROJECTILE_JAR = FABRIC_PROJECTILE_DIR / "build" / "libs" / "fabric-projectile-test-0.1.0.jar"
FABRIC_ANIMAL_DIR = ROOT / "testmods" / "fabric-animal-test"
FABRIC_ANIMAL_JAR = FABRIC_ANIMAL_DIR / "build" / "libs" / "fabric-animal-test-0.1.0.jar"
FABRIC_PERSISTENT_DIR = ROOT / "testmods" / "fabric-persistent-test"
FABRIC_PERSISTENT_JAR = FABRIC_PERSISTENT_DIR / "build" / "libs" / "fabric-persistent-test-0.1.0.jar"
FABRIC_BREAKSPEED_DIR = ROOT / "testmods" / "fabric-breakspeed-test"
FABRIC_BREAKSPEED_JAR = FABRIC_BREAKSPEED_DIR / "build" / "libs" / "fabric-breakspeed-test-0.1.0.jar"
FABRIC_BOW_DIR = ROOT / "testmods" / "fabric-bow-test"
FABRIC_BOW_JAR = FABRIC_BOW_DIR / "build" / "libs" / "fabric-bow-test-0.1.0.jar"
FABRIC_PICKUP_DIR = ROOT / "testmods" / "fabric-pickup-test"
FABRIC_PICKUP_JAR = FABRIC_PICKUP_DIR / "build" / "libs" / "fabric-pickup-test-0.1.0.jar"
FABRIC_EXPLOSION_DIR = ROOT / "testmods" / "fabric-explosion-test"
FABRIC_EXPLOSION_JAR = FABRIC_EXPLOSION_DIR / "build" / "libs" / "fabric-explosion-test-0.1.0.jar"
FABRIC_CROP_DIR = ROOT / "testmods" / "fabric-crop-test"
FABRIC_CROP_JAR = FABRIC_CROP_DIR / "build" / "libs" / "fabric-crop-test-0.1.0.jar"
FABRIC_DIE_DIR = ROOT / "testmods" / "fabric-die-test"
FABRIC_DIE_JAR = FABRIC_DIE_DIR / "build" / "libs" / "fabric-die-test-0.1.0.jar"
FABRIC_LIVING2_DIR = ROOT / "testmods" / "fabric-living2-test"
FABRIC_LIVING2_JAR = FABRIC_LIVING2_DIR / "build" / "libs" / "fabric-living2-test-0.1.0.jar"
FABRIC_MISC2_DIR = ROOT / "testmods" / "fabric-misc2-test"
FABRIC_MISC2_JAR = FABRIC_MISC2_DIR / "build" / "libs" / "fabric-misc2-test-0.1.0.jar"
FABRIC_DISTTICKET_DIR = ROOT / "testmods" / "fabric-distticket-test"
FABRIC_DISTTICKET_JAR = FABRIC_DISTTICKET_DIR / "build" / "libs" / "fabric-distticket-test-0.1.0.jar"
FABRIC_CATSPAWN_DIR = ROOT / "testmods" / "fabric-catspawn-test"
FABRIC_CATSPAWN_JAR = FABRIC_CATSPAWN_DIR / "build" / "libs" / "fabric-catspawn-test-0.1.0.jar"
FABRIC_PHANTOM_DIR = ROOT / "testmods" / "fabric-phantom-test"
FABRIC_PHANTOM_JAR = FABRIC_PHANTOM_DIR / "build" / "libs" / "fabric-phantom-test-0.1.0.jar"
FABRIC_STARTATTACK_DIR = ROOT / "testmods" / "fabric-startattack-test"
FABRIC_STARTATTACK_JAR = FABRIC_STARTATTACK_DIR / "build" / "libs" / "fabric-startattack-test-0.1.0.jar"
FABRIC_CHUNKMAP_DIR = ROOT / "testmods" / "fabric-chunkmap-test"
FABRIC_CHUNKMAP_JAR = FABRIC_CHUNKMAP_DIR / "build" / "libs" / "fabric-chunkmap-test-0.1.0.jar"
FABRIC_PLAYERLIST_DIR = ROOT / "testmods" / "fabric-playerlist-test"
FABRIC_PLAYERLIST_JAR = FABRIC_PLAYERLIST_DIR / "build" / "libs" / "fabric-playerlist-test-0.1.0.jar"
FABRIC_BREATHE_DIR = ROOT / "testmods" / "fabric-breathe-test"
FABRIC_BREATHE_JAR = FABRIC_BREATHE_DIR / "build" / "libs" / "fabric-breathe-test-0.1.0.jar"
FABRIC_RANGEDBOW_DIR = ROOT / "testmods" / "fabric-rangedbow-test"
FABRIC_RANGEDBOW_JAR = FABRIC_RANGEDBOW_DIR / "build" / "libs" / "fabric-rangedbow-test-0.1.0.jar"
FABRIC_ENTITYFLUID_DIR = ROOT / "testmods" / "fabric-entityfluid-test"
FABRIC_ENTITYFLUID_JAR = FABRIC_ENTITYFLUID_DIR / "build" / "libs" / "fabric-entityfluid-test-0.1.0.jar"
FABRIC_CHEST_DIR = ROOT / "testmods" / "fabric-chest-test"
FABRIC_CHEST_JAR = FABRIC_CHEST_DIR / "build" / "libs" / "fabric-chest-test-0.1.0.jar"
FABRIC_POTION_DIR = ROOT / "testmods" / "fabric-potion-test"
FABRIC_POTION_JAR = FABRIC_POTION_DIR / "build" / "libs" / "fabric-potion-test-0.1.0.jar"
FABRIC_BLOCKS_DIR = ROOT / "testmods" / "fabric-blocks-test"
FABRIC_BLOCKS_JAR = FABRIC_BLOCKS_DIR / "build" / "libs" / "fabric-blocks-test-0.1.0.jar"
FABRIC_LEVELCHUNK_DIR = ROOT / "testmods" / "fabric-levelchunk-test"
FABRIC_LEVELCHUNK_JAR = FABRIC_LEVELCHUNK_DIR / "build" / "libs" / "fabric-levelchunk-test-0.1.0.jar"
FABRIC_BASESPAWNER_DIR = ROOT / "testmods" / "fabric-basespawner-test"
FABRIC_BASESPAWNER_JAR = FABRIC_BASESPAWNER_DIR / "build" / "libs" / "fabric-basespawner-test-0.1.0.jar"
FABRIC_LEVELSETBLOCK_DIR = ROOT / "testmods" / "fabric-levelsetblock-test"
FABRIC_LEVELSETBLOCK_JAR = FABRIC_LEVELSETBLOCK_DIR / "build" / "libs" / "fabric-levelsetblock-test-0.1.0.jar"
FABRIC_NATURAL_DIR = ROOT / "testmods" / "fabric-natural-test"
FABRIC_NATURAL_JAR = FABRIC_NATURAL_DIR / "build" / "libs" / "fabric-natural-test-0.1.0.jar"
FABRIC_STRUCTURE_DIR = ROOT / "testmods" / "fabric-structure-test"
FABRIC_STRUCTURE_JAR = FABRIC_STRUCTURE_DIR / "build" / "libs" / "fabric-structure-test-0.1.0.jar"
FABRIC_LOCALPLAYER_DIR = ROOT / "testmods" / "fabric-localplayer-test"
FABRIC_LOCALPLAYER_JAR = FABRIC_LOCALPLAYER_DIR / "build" / "libs" / "fabric-localplayer-test-0.1.0.jar"
FABRIC_LEVELRENDERER_DIR = ROOT / "testmods" / "fabric-levelrenderer-test"
FABRIC_LEVELRENDERER_JAR = FABRIC_LEVELRENDERER_DIR / "build" / "libs" / "fabric-levelrenderer-test-0.1.0.jar"
STRIPPER_BUILD = CACHE / "tools-build" / "fabric-mixin-stripper"
SEED = "20261226"

os.environ.setdefault("ALSOFT_DRIVERS", "null")

GROUPS: dict[str, dict] = {
    "looting": {
        "name": "Looting group: LootingEnchantFunction.run and LootItemRandomChanceWithLootingCondition.test",
        "runner": "server",
        "mod_dir": FABRIC_LOOTING_DIR,
        "mod_jar": FABRIC_LOOTING_JAR,
        "mutation_catalog": MUTATIONS_JSON,
        "scenarios": ["s17_looting_modifier"],
        "mutation_ids": [
            "P78_s17_looting_enchant_modifier",
            "P79_s17_random_chance_looting_modifier",
        ],
        "fabric_strips": [
            {
                "id": "looting_enchant_store",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/looting/mixin/LootingEnchantProbeMixin|artynis$probeLootingLevel",
                ],
            },
            {
                "id": "looting_chance_store",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/looting/mixin/LootingRandomChanceProbeMixin|artynis$probeLootingLevel",
                ],
            },
        ],
    },
    "projectile": {
        "name": "Projectile group: AbstractHurtingProjectile.tick and ThrowableProjectile.tick onProjectileImpact gate",
        "runner": "server",
        "mod_dir": FABRIC_PROJECTILE_DIR,
        "mod_jar": FABRIC_PROJECTILE_JAR,
        "mutation_catalog": MUTATIONS_JSON,
        "scenarios": ["s18_projectile_impact"],
        "mutation_ids": [
            "P80_s18_abstract_hurting_projectile_impact",
            "P81_s18_throwable_projectile_impact",
        ],
        "fabric_strips": [
            {
                "id": "projectile_hurting_load",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/projectile/mixin/AbstractHurtingProjectileProbeMixin|artynis$probeImpact",
                ],
            },
            {
                "id": "projectile_throwable_store",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/projectile/mixin/ThrowableProjectileProbeMixin|artynis$probeImpact",
                ],
            },
        ],
    },
    "animal": {
        "name": "Animal group: Animal.spawnChildFromBreeding BabyEntitySpawnEvent insertion",
        "runner": "server",
        "mod_dir": FABRIC_ANIMAL_DIR,
        "mod_jar": FABRIC_ANIMAL_JAR,
        "mutation_catalog": MUTATIONS_JSON,
        "scenarios": ["s19_animal_breeding"],
        "mutation_ids": [
            "P82_s19_animal_baby_entity_spawn",
        ],
        "fabric_strips": [
            {
                "id": "animal_baby_store",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/animal/mixin/AnimalProbeMixin|artynis$probeBabySpawn",
                ],
            },
        ],
    },
    "persistent": {
        "name": "Persistent entity group: PersistentEntitySectionManager.addEntity EntityJoinLevelEvent gate",
        "runner": "server",
        "mod_dir": FABRIC_PERSISTENT_DIR,
        "mod_jar": FABRIC_PERSISTENT_JAR,
        "mutation_catalog": MUTATIONS_JSON,
        "scenarios": ["s20_persistent_entity_add"],
        "mutation_ids": [
            "P83_s20_persistent_entity_join_event",
        ],
        "fabric_strips": [
            {
                "id": "persistent_add_anchors",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/persistent/mixin/PersistentEntityProbeMixin|artynis$probeSetLevelCallback",
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/persistent/mixin/PersistentEntityProbeMixin|artynis$probeAsLong",
                ],
            },
        ],
    },
    "breakspeed": {
        "name": "Break speed group: Player.getDestroySpeed BreakSpeed event",
        "runner": "server",
        "mod_dir": FABRIC_BREAKSPEED_DIR,
        "mod_jar": FABRIC_BREAKSPEED_JAR,
        "mutation_catalog": MUTATIONS_JSON,
        "scenarios": ["s21_player_break_speed"],
        "mutation_ids": [
            "P84_s21_player_break_speed",
        ],
        "fabric_strips": [
            {
                "id": "breakspeed_load",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/breakspeed/mixin/PlayerBreakSpeedProbeMixin|artynis$probeBreakSpeed",
                ],
            },
        ],
    },
    "bow": {
        "name": "Bow group: BowItem.releaseUsing ArrowLooseEvent and customArrow",
        "runner": "server",
        "mod_dir": FABRIC_BOW_DIR,
        "mod_jar": FABRIC_BOW_JAR,
        "mutation_catalog": MUTATIONS_JSON,
        "scenarios": ["s22_bow_release"],
        "mutation_ids": [
            "P85_s22_bow_release",
        ],
        "fabric_strips": [
            {
                "id": "bow_release",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/bow/mixin/BowProbeMixin|artynis$probeArrowLoose",
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/bow/mixin/BowProbeMixin|artynis$probeChargeStore",
                ],
            },
        ],
    },
    "pickup": {
        "name": "Pickup group: ItemEntity.playerTouch EntityItemPickupEvent and ItemPickupEvent",
        "runner": "server",
        "mod_dir": FABRIC_PICKUP_DIR,
        "mod_jar": FABRIC_PICKUP_JAR,
        "mutation_catalog": MUTATIONS_JSON,
        "scenarios": ["s23_item_pickup"],
        "mutation_ids": [
            "P86_s23_item_pickup",
        ],
        "fabric_strips": [
            {
                "id": "pickup_touch",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/pickup/mixin/PickupProbeMixin|artynis$prePickup",
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/pickup/mixin/PickupProbeMixin|artynis$pickup",
                ],
            },
        ],
    },
    "explosion": {
        "name": "Explosion group: Explosion.explode ExplosionEvent.Detonate",
        "runner": "server",
        "mod_dir": FABRIC_EXPLOSION_DIR,
        "mod_jar": FABRIC_EXPLOSION_JAR,
        "mutation_catalog": MUTATIONS_JSON,
        "scenarios": ["s24_explosion_detonate"],
        "mutation_ids": [
            "P87_s24_explosion_detonate",
        ],
        "fabric_strips": [
            {
                "id": "explosion_store",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/explosion/mixin/ExplosionProbeMixin|artynis$probeExplode",
                ],
            },
        ],
    },
    "crop": {
        "name": "Crop group: CropBlock.getGrowthSpeed canSustainPlant and isFertile",
        "runner": "server",
        "mod_dir": FABRIC_CROP_DIR,
        "mod_jar": FABRIC_CROP_JAR,
        "mutation_catalog": MUTATIONS_JSON,
        "scenarios": ["s25_crop_growth_speed"],
        "mutation_ids": [
            "P88_s25_crop_growth_speed",
        ],
        "fabric_strips": [
            {
                "id": "crop_growth",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/crop/mixin/CropProbeMixin|artynis$captureState",
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/crop/mixin/CropProbeMixin|artynis$modifyGrowth",
                ],
            },
        ],
    },
    "die": {
        "name": "Die group: LivingEntity.dropAllDeathLoot LootingLevelEvent, captureDrops and LivingDropsEvent",
        "runner": "server",
        "mod_dir": FABRIC_DIE_DIR,
        "mod_jar": FABRIC_DIE_JAR,
        "mutation_catalog": MUTATIONS_JSON,
        "scenarios": ["s26_living_drops"],
        "mutation_ids": [
            "P89_s26_living_drops_looting",
            "P90_s26_living_drops_event",
        ],
        "fabric_strips": [
            {
                "id": "die_looting",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/die/mixin/DieProbeMixin|artynis$probeLooting",
                ],
            },
        ],
    },
    "living2": {
        "name": "Living2 group: LivingEntity causeFallDamage, addEffect and completeUsingItem",
        "runner": "server",
        "mod_dir": FABRIC_LIVING2_DIR,
        "mod_jar": FABRIC_LIVING2_JAR,
        "mutation_catalog": MUTATIONS_JSON,
        "scenarios": ["s27_living_fall", "s28_mob_effect_added", "s29_item_use_finish"],
        "mutation_ids": [
            "P91_s27_living_fall",
            "P92_s28_mob_effect_added",
            "P93_s29_item_use_finish",
        ],
        "fabric_strips": [
            {
                "id": "living2_fall",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/living2/mixin/FallProbeMixin|artynis$head",
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/living2/mixin/FallProbeMixin|artynis$damageStore",
                ],
            },
            {
                "id": "living2_effect",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/living2/mixin/MobEffectProbeMixin|artynis$oldEffect",
                ],
            },
            {
                "id": "living2_complete",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/living2/mixin/CompleteUsingProbeMixin|artynis$beforeFinish",
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/living2/mixin/CompleteUsingProbeMixin|artynis$afterFinishCollective",
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/living2/mixin/CompleteUsingProbeMixin|artynis$afterFinishPuzzles",
                ],
            },
        ],
    },
    "misc2": {
        "name": "Misc2 group: Player.getProjectile and Level.explode",
        "runner": "server",
        "mod_dir": FABRIC_MISC2_DIR,
        "mod_jar": FABRIC_MISC2_JAR,
        "mutation_catalog": MUTATIONS_JSON,
        "scenarios": ["s30_player_projectile", "s31_level_explode"],
        "mutation_ids": [
            "P94_s30_player_projectile",
            "P95_s31_level_explode_grief",
            "P96_s31_level_explode_start",
        ],
        "fabric_strips": [
            {
                "id": "misc2_projectile",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/misc2/mixin/GetProjectileProbeMixin|artynis$probeProjectile",
                ],
            },
            {
                "id": "misc2_explode",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/misc2/mixin/LevelExplodeProbeMixin|artynis$captureExplosion",
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/misc2/mixin/LevelExplodeProbeMixin|artynis$startEvent",
                ],
            },
        ],
    },
    "distticket": {
        "name": "Distticket group: DistanceManager.addTicket forced tickets",
        "runner": "server",
        "mod_dir": FABRIC_DISTTICKET_DIR,
        "mod_jar": FABRIC_DISTTICKET_JAR,
        "mutation_catalog": MUTATIONS_JSON,
        "scenarios": ["s32_distance_forced_ticket"],
        "mutation_ids": [
            "P97_s32_distance_forced_ticket",
        ],
        "fabric_strips": [
            {
                "id": "distticket_add",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/distticket/mixin/TicketProbeMixin|artynis$probeAddTicket",
                ],
            },
        ],
    },
    "catspawn": {
        "name": "Catspawn group: CatSpawner.spawnCat finalizeSpawn and moveTo order",
        "runner": "server",
        "mod_dir": FABRIC_CATSPAWN_DIR,
        "mod_jar": FABRIC_CATSPAWN_JAR,
        "mutation_catalog": MUTATIONS_JSON,
        "scenarios": ["s33_cat_spawner"],
        "mutation_ids": [
            "P98_s33_cat_spawner",
        ],
        "fabric_strips": [
            {
                "id": "catspawn_finalize",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/catspawn/mixin/CatSpawnProbeMixin|artynis$probeCatSpawn",
                ],
            },
        ],
    },
    "phantom": {
        "name": "Phantom group: PhantomSpawner.tick PlayerSpawnPhantomsEvent and finalizeSpawn redirect",
        "runner": "server",
        "mod_dir": FABRIC_PHANTOM_DIR,
        "mod_jar": FABRIC_PHANTOM_JAR,
        "mutation_catalog": MUTATIONS_JSON,
        "scenarios": ["s34_phantom_spawner"],
        "mutation_ids": [
            "P99_s34_phantom_spawner",
        ],
        "fabric_strips": [
            {
                "id": "phantom_finalize",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/phantom/mixin/PhantomSpawnProbeMixin|artynis$probePhantomSpawn",
                ],
            },
        ],
    },
    "startattack": {
        "name": "Startattack group: StartAttacking.lambda$create$1 LivingChangeTargetEvent",
        "runner": "server",
        "mod_dir": FABRIC_STARTATTACK_DIR,
        "mod_jar": FABRIC_STARTATTACK_JAR,
        "mutation_catalog": MUTATIONS_JSON,
        "scenarios": ["s35_start_attacking"],
        "mutation_ids": [
            "P100_s35_start_attacking",
        ],
        "fabric_strips": [
            {
                "id": "startattack_change",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/startattack/mixin/StartAttackProbeMixin|artynis$modifyTarget",
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/startattack/mixin/StartAttackProbeMixin|artynis$afterSet",
                ],
            },
        ],
    },
    "chunkmap": {
        "name": "Chunkmap group: ChunkMap.save ChunkDataEvent.Save",
        "runner": "server",
        "mod_dir": FABRIC_CHUNKMAP_DIR,
        "mod_jar": FABRIC_CHUNKMAP_JAR,
        "mutation_catalog": MUTATIONS_JSON,
        "scenarios": ["s36_chunk_save_event"],
        "mutation_ids": [
            "P101_s36_chunk_save_event",
        ],
        "fabric_strips": [
            {
                "id": "chunkmap_save",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/chunkmap/mixin/ChunkMapProbeMixin|*REMOVE_MIXIN*",
                ],
            },
        ],
    },
    "playerlist": {
        "name": "Playerlist group: PlayerList.placeNewPlayer registry sync and events",
        "runner": "server",
        "mod_dir": FABRIC_PLAYERLIST_DIR,
        "mod_jar": FABRIC_PLAYERLIST_JAR,
        "mutation_catalog": MUTATIONS_JSON,
        "scenarios": ["s37_player_login"],
        "mutation_ids": [
            "P102_s37_player_login_registry",
            "P103_s37_player_login_datapack_sync",
            "P104_s37_player_login_event",
        ],
        "fabric_strips": [
            {
                "id": "playerlist_fzzy",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/playerlist/mixin/PlayerListProbeMixin|artynis$fzzySync",
                ],
            },
        ],
    },
    "breathe": {
        "name": "Breathe group: LivingEntity.baseTick LivingBreatheEvent and LivingDrownEvent",
        "runner": "server",
        "mod_dir": FABRIC_BREATHE_DIR,
        "mod_jar": FABRIC_BREATHE_JAR,
        "mutation_catalog": MUTATIONS_JSON,
        "scenarios": ["s38_living_breathe"],
        "mutation_ids": [
            "P105_s38_living_breathe",
            "P106_s38_living_extinguish_fluid",
        ],
        "fabric_strips": [
            {
                "id": "breathe_particle_y",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/breathe/mixin/BreatheProbeMixin|artynis$modifyY",
                ],
            },
        ],
    },
    "rangedbow": {
        "name": "Rangedbow group: RangedBowAttackGoal BowItem predicate and debugify anchor",
        "runner": "server",
        "mod_dir": FABRIC_RANGEDBOW_DIR,
        "mod_jar": FABRIC_RANGEDBOW_JAR,
        "mutation_catalog": MUTATIONS_JSON,
        "scenarios": ["s39_ranged_bow"],
        "mutation_ids": [
            "P107_s39_ranged_bow_holding",
            "P108_s39_ranged_bow_hand",
            "P109_s39_ranged_bow_constructor",
        ],
        "fabric_strips": [
            {
                "id": "rangedbow_lookat",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/rangedbow/mixin/RangedBowProbeMixin|artynis$lookAtTarget",
                ],
            },
        ],
    },
    "entityfluid": {
        "name": "Entityfluid group: Entity.updateFluidHeightAndDoFluidPushing lithium anchor",
        "runner": "server",
        "mod_dir": FABRIC_ENTITYFLUID_DIR,
        "mod_jar": FABRIC_ENTITYFLUID_JAR,
        "mutation_catalog": MUTATIONS_JSON,
        "scenarios": ["s40_entity_fluid"],
        "mutation_ids": [
            "P110_s40_entity_fluid_return",
            "P111_s40_entity_fluid_update",
        ],
        "fabric_strips": [
            {
                "id": "entityfluid_shortcut",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/entityfluid/mixin/EntityFluidProbeMixin|artynis$probeFluid",
                ],
            },
        ],
    },
    "chest": {
        "name": "Chest group: ChestBlockEntity.setBlockState capability invalidation lithium anchor",
        "runner": "server",
        "mod_dir": FABRIC_CHEST_DIR,
        "mod_jar": FABRIC_CHEST_JAR,
        "mutation_catalog": MUTATIONS_JSON,
        "scenarios": ["s41_chest_set_state"],
        "mutation_ids": [
            "P112_s41_chest_set_state",
        ],
        "fabric_strips": [
            {
                "id": "chest_intrinsic",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/chest/mixin/ChestProbeMixin|artynis$afterSet",
                ],
            },
        ],
    },
    "potion": {
        "name": "Potion group: PotionBrewing Mix Holder fields and mix methods EMI accessor",
        "runner": "server",
        "mod_dir": FABRIC_POTION_DIR,
        "mod_jar": FABRIC_POTION_JAR,
        "mutation_catalog": MUTATIONS_JSON,
        "scenarios": ["s42_potion_brewing"],
        "mutation_ids": [
            "P113_s42_potion_is_brewable",
            "P114_s42_potion_has_container_mix",
            "P115_s42_potion_has_potion_mix",
            "P116_s42_potion_mix_container",
            "P117_s42_potion_mix_potion",
            "P118_s42_potion_add_container_mix",
            "P119_s42_potion_add_potion_mix",
        ],
        "fabric_strips": [
            {
                "id": "potion_accessor",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/potion/mixin/MixAccessor|*REMOVE_MIXIN*",
                ],
            },
        ],
    },
    "blocks": {
        "name": "Blocks group: Blocks.clinit modernfix cache init redirect and powered rail flag",
        "runner": "server",
        "mod_dir": FABRIC_BLOCKS_DIR,
        "mod_jar": FABRIC_BLOCKS_JAR,
        "mutation_catalog": MUTATIONS_JSON,
        "scenarios": ["s43_blocks_rails"],
        "mutation_ids": [
            "P120_s43_blocks_powered_rail",
            "P121_s43_blocks_static_cache",
        ],
        "fabric_strips": [
            {
                "id": "blocks_cache_redirect",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/blocks/mixin/BlocksProbeMixin|artynis$skipCacheInit",
                ],
            },
        ],
    },
    "basespawner": {
        "name": "Basespawner group: BaseSpawner.serverTick PositionCheck and FinalizeSpawn events",
        "runner": "server",
        "mod_dir": FABRIC_BASESPAWNER_DIR,
        "mod_jar": FABRIC_BASESPAWNER_JAR,
        "mutation_catalog": MUTATIONS_JSON,
        "scenarios": ["s45_base_spawner"],
        "mutation_ids": [
            "P122_s45_base_spawner_position",
            "P123_s45_base_spawner_finalize",
        ],
        "fabric_strips": [
            {
                "id": "basespawner_arch_rules",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/basespawner/mixin/BaseSpawnerArchProbeMixin|artynis$archRules",
                ],
            },
            {
                "id": "basespawner_collective",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/basespawner/mixin/BaseSpawnerCollectiveProbeMixin|artynis$collective",
                ],
            },
        ],
    },
    "levelsetblock": {
        "name": "Levelsetblock group: Level.setBlock captureBlockSnapshots, immutable pos and onBlockStateChange",
        "runner": "server",
        "mod_dir": FABRIC_LEVELSETBLOCK_DIR,
        "mod_jar": FABRIC_LEVELSETBLOCK_JAR,
        "mutation_catalog": MUTATIONS_JSON,
        "scenarios": ["s46_level_set_block"],
        "mutation_ids": [
            "P124_s46_level_set_block_capture",
            "P125_s46_level_set_block_state_change",
            "P126_s46_level_set_block_immutable_pos",
        ],
        "fabric_strips": [
            {
                "id": "levelsetblock_lithium",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/levelsetblock/mixin/LevelLithiumProbeMixin|artynis$probeBlockChanged",
                ],
            },
            {
                "id": "levelsetblock_c2me",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/levelsetblock/mixin/LevelC2meProbeMixin|artynis$modifyLeastStatus",
                ],
            },
        ],
    },
    "levelchunk": {
        "name": "Levelchunk group: Level.getChunk lithium @Overwrite anchor",
        "runner": "server",
        "mod_dir": FABRIC_LEVELCHUNK_DIR,
        "mod_jar": FABRIC_LEVELCHUNK_JAR,
        "mutation_catalog": MUTATIONS_JSON,
        "scenarios": ["s44_level_get_chunk"],
        "mutation_ids": [],
        "fabric_strips": [
            {
                "id": "levelchunk_overwrite",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/levelchunk/mixin/LevelChunkProbeMixin|*REMOVE_MIXIN*",
                ],
            },
        ],
    },
    "natural": {
        "name": "Natural group: NaturalSpawner.spawnMobsForChunkGeneration architectury redirect",
        "runner": "server",
        "mod_dir": FABRIC_NATURAL_DIR,
        "mod_jar": FABRIC_NATURAL_JAR,
        "mutation_catalog": MUTATIONS_JSON,
        "scenarios": ["s47_natural_spawner"],
        "mutation_ids": [
            "P127_s47_natural_spawner_position",
        ],
        "fabric_strips": [
            {
                "id": "natural_redirect",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/natural/mixin/NaturalProbeMixin|artynis$archChunkGen",
                ],
            },
        ],
    },
    "structure": {
        "name": "Structure group: StructureTemplate.placeInWorld yungs-api inject",
        "runner": "server",
        "mod_dir": FABRIC_STRUCTURE_DIR,
        "mod_jar": FABRIC_STRUCTURE_JAR,
        "mutation_catalog": MUTATIONS_JSON,
        "scenarios": ["s48_structure_template"],
        "mutation_ids": [
            "P128_s48_structure_block_processors",
            "P129_s48_structure_entity_processors",
        ],
        "fabric_strips": [
            {
                "id": "structure_entities",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/structure/mixin/StructureProbeMixin|artynis$afterPlaceEntities",
                ],
            },
        ],
    },
    "localplayer": {
        "name": "Localplayer group: LocalPlayer.aiStep movement input event and sprint conditions",
        "runner": "client",
        "mod_dir": FABRIC_LOCALPLAYER_DIR,
        "mod_jar": FABRIC_LOCALPLAYER_JAR,
        "mutation_catalog": CLIENT_MUTATIONS_JSON,
        "scenarios": ["c17_localplayer_ai_step"],
        "mutation_ids": [
            "CP74_c17_localplayer_movement_input_event",
            "CP75_c17_localplayer_can_start_swimming_trigger",
            "CP76_c17_localplayer_sprint_start_condition",
            "CP77_c17_localplayer_fluid_swim_flags",
        ],
        "fabric_strips": [
            {
                "id": "localplayer_using_item",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/localplayer/mixin/LocalPlayerProbeMixin|artynis$usingItem",
                ],
            },
        ],
    },
    "levelrenderer": {
        "name": "Levelrenderer group: LevelRenderer.getLightColor Forge getLightEmission hook",
        "runner": "client",
        "mod_dir": FABRIC_LEVELRENDERER_DIR,
        "mod_jar": FABRIC_LEVELRENDERER_JAR,
        "mutation_catalog": CLIENT_MUTATIONS_JSON,
        "scenarios": ["c18_level_renderer_light"],
        "mutation_ids": [
            "CP78_c18_level_renderer_light_emission",
        ],
        "fabric_strips": [
            {
                "id": "levelrenderer_light_emission",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/levelrenderer/mixin/LevelRendererProbeMixin|artynis$lightEmission",
                ],
            },
        ],
    },
}


def build_all_artifacts(low_priority: bool, selected_keys: list[str]) -> str:
    env = jdk17_env()
    rw = gradlew_cmd(ROOT)
    tw = gradlew_cmd(ROOT / "testmods")

    run_subprocess(
        [*rw, "--no-daemon", ":kernel:build", ":patches:build", ":verifier:jar"],
        cwd=ROOT,
        env=env,
        check=True,
        low_priority=low_priority,
    )
    run_subprocess(
        [*tw, "--no-daemon", "assemble"],
        cwd=ROOT / "testmods",
        env=env,
        check=True,
        low_priority=low_priority,
    )
    run_subprocess(
        [*tw, "-p", str(ROOT / "verifier" / "harness"), "--no-daemon", "assemble"],
        cwd=ROOT / "verifier" / "harness",
        env=env,
        check=True,
        low_priority=low_priority,
    )
    seen_dirs = set()
    for k in selected_keys:
        d = GROUPS[k]["mod_dir"]
        j = GROUPS[k]["mod_jar"]
        if d in seen_dirs:
            continue
        seen_dirs.add(d)
        build_fabric_repro(d, j, low_priority)

    STRIPPER_BUILD.mkdir(parents=True, exist_ok=True)
    forge_libs = CACHE / "forge-client" / "libraries"
    asm_jar = find_jar(forge_libs, "asm-9.*.jar")
    asm_tree_jar = find_jar(forge_libs, "asm-tree-9.*.jar")
    stripper_cp = os.pathsep.join([str(asm_jar), str(asm_tree_jar)])
    run_subprocess(
        [
            javac17_exe(), "-encoding", "UTF-8", "-cp", stripper_cp,
            "-d", str(STRIPPER_BUILD),
            str(ROOT / "tools" / "java" / "FabricMixinStripper.java"),
        ],
        check=True,
    )
    return stripper_cp + os.pathsep + str(STRIPPER_BUILD)


def strip_fabric_mod(stripper_cp: str, src_jar: Path, strip_id: str, specs: list[str]) -> Path:
    dst = CACHE / "t23-stripped-mods" / f"{src_jar.stem}-stripped-{strip_id}.jar"
    if dst.exists():
        dst.unlink()
    run_subprocess(
        [java17_exe(), "-cp", stripper_cp, "FabricMixinStripper", str(src_jar), str(dst), *specs],
        check=True,
    )
    return dst


def run_fabric_probe_server(
    *,
    tag: str,
    run_dir: Path,
    groups_csv: str,
    with_engine: bool,
    mod_jar: Path,
    mod_override: Path | None,
    max_threads: int,
    timeout_s: int = 180,
) -> dict:
    out_file = OUT_ANALYSIS / f"t23_looting_fabric_{tag}.json"
    if out_file.exists():
        out_file.unlink()
    if run_dir.exists():
        shutil.rmtree(run_dir)
    run_dir.mkdir(parents=True, exist_ok=True)

    mods_dir = run_dir / "mods"
    mods_dir.mkdir(exist_ok=True)
    shutil.copy2(FABRIC_API_JAR, mods_dir / FABRIC_API_JAR.name)
    if with_engine:
        shutil.copy2(KERNEL_JAR, mods_dir / KERNEL_JAR.name)
        shutil.copy2(PATCHES_JAR, mods_dir / PATCHES_JAR.name)
    probe_jar = mod_override or mod_jar
    shutil.copy2(probe_jar, mods_dir / mod_jar.name)

    (run_dir / "eula.txt").write_text("eula=true\n", encoding="utf-8")
    (run_dir / "server.properties").write_text(
        "\n".join([
            "online-mode=false",
            "server-port=0",
            "level-name=world",
            "level-type=minecraft\\:flat",
            "level-seed=20261229",
            "difficulty=peaceful",
            "spawn-protection=0",
            "max-tick-time=-1",
            "enable-status=false",
            "view-distance=4",
            "simulation-distance=4",
        ]) + "\n",
        encoding="utf-8",
    )

    cp_entries, _ = get_fabric_classpath("server")
    cmd = [
        java17_exe(),
        "-Xmx2G",
        *jvm_thread_limit_args(max_threads),
        f"-Dartynis.t23.out={out_file}",
        "-Dartynis.t23.halt=true",
    ]
    if with_engine:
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

    OUT_LOGS.mkdir(parents=True, exist_ok=True)
    log_file = OUT_LOGS / f"fabric_{tag}.log"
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

    record = json.loads(out_file.read_text(encoding="utf-8")) if out_file.exists() else None
    _, errors = extract_warn_error_records(lines, run_dir)
    print(
        f"[t23-conflicts] fabric/{tag:34s} exit={proc.returncode} timeout={timed_out} "
        f"elapsed={elapsed_ms}ms errors={len(errors)} has_rec={record is not None}",
        flush=True,
    )
    return {
        "tag": tag,
        "exit_code": proc.returncode,
        "timed_out": timed_out,
        "elapsed_ms": elapsed_ms,
        "record": record,
        "error_count": len(errors),
        "errors": errors,
        "log": str(log_file),
    }


def run_compare_subset(scenarios: list[str], forge_dir: Path, actual_dir: Path, report_out: Path, rules_json: Path = RULES_JSON) -> tuple[int, list[dict]]:
    scen_file = CACHE / "t23-conflicts-scenarios-subset.txt"
    scen_file.write_text("\n".join(scenarios) + "\n", encoding="utf-8")
    subset_forge_dir = CACHE / "t23-conflicts-forge-baseline-subset"
    if subset_forge_dir.exists():
        shutil.rmtree(subset_forge_dir)
    subset_forge_dir.mkdir(parents=True, exist_ok=True)
    for s in scenarios:
        src = forge_dir / f"{s}.jsonl"
        if src.is_file():
            shutil.copy2(src, subset_forge_dir / f"{s}.jsonl")
    try:
        gson_jar = find_jar(CACHE / "forge-server" / "libraries", "gson-*.jar")
    except FileNotFoundError:
        gson_jar = find_jar(CACHE / "mc-client-libs", "gson-*.jar")
    cp = os.pathsep.join([str(VERIFIER_JAR), str(gson_jar)])
    report_out.parent.mkdir(parents=True, exist_ok=True)
    proc = run_subprocess(
        [
            java17_exe(), "-cp", cp,
            "io.github.lijiahua1024.rotcennoc.verifier.CompareMain",
            str(scen_file), str(subset_forge_dir), str(actual_dir), str(rules_json), str(report_out),
        ],
        cwd=ROOT,
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
    )
    print(proc.stdout.decode("utf-8", errors="replace"), flush=True)
    verdicts = json.loads(report_out.read_text(encoding="utf-8")) if report_out.exists() else []
    return proc.returncode, verdicts


def verify_trace_completed(trace_file: Path) -> tuple[bool, str]:
    if not trace_file.is_file():
        return False, f"missing trace {trace_file}"
    lines = [ln for ln in trace_file.read_text(encoding="utf-8").splitlines() if ln.strip()]
    if len(lines) < 2:
        return False, f"incomplete trace ({len(lines)} lines): {trace_file}"
    footer = json.loads(lines[-1])
    if footer.get("end") is not True:
        return False, f"trace missing end footer: {trace_file}"
    status = footer.get("status")
    if status != "COMPLETED":
        return False, f"trace status={status} error={footer.get('error')}: {trace_file}"
    entries = footer.get("entries", 0)
    return True, f"ok ({entries} entries)"


def run_forge_baseline(baseline_dir: Path, low_priority: bool) -> None:
    env = jdk17_env()
    rw = gradlew_cmd(ROOT)
    run_subprocess([*rw, "--no-daemon", ":verifier:verifierSetup"], cwd=ROOT, env=env, check=True, low_priority=low_priority)
    if baseline_dir.exists():
        shutil.rmtree(baseline_dir)
    run_subprocess(
        [*rw, "--no-daemon", ":verifier:verifierRun", f"-PverifierArgs=baseline --out {baseline_dir}"],
        cwd=ROOT,
        env=env,
        check=True,
        low_priority=low_priority,
    )


def run_fabric_probe_client(
    *,
    tag: str,
    run_dir: Path,
    groups_csv: str,
    with_engine: bool,
    mod_jar: Path,
    mod_override: Path | None,
    max_threads: int,
    timeout_s: int = 300,
) -> dict:
    out_file = OUT_ANALYSIS / f"t23_looting_fabric_{tag}.json"
    if out_file.exists():
        out_file.unlink()
    if run_dir.exists():
        shutil.rmtree(run_dir)
    run_dir.mkdir(parents=True, exist_ok=True)
    mods_dir = run_dir / "mods"
    mods_dir.mkdir(exist_ok=True)
    shutil.copy2(FABRIC_API_JAR, mods_dir / FABRIC_API_JAR.name)
    if with_engine:
        shutil.copy2(KERNEL_JAR, mods_dir / KERNEL_JAR.name)
        shutil.copy2(PATCHES_JAR, mods_dir / PATCHES_JAR.name)
    probe_jar = mod_override or mod_jar
    shutil.copy2(probe_jar, mods_dir / mod_jar.name)
    write_client_options(run_dir, 0.5)

    display = os.environ.get("DISPLAY", "")
    cp_entries, main_class, meta = build_fabric_client_classpath()
    cmd = [
        java17_exe(),
        "-Xmx3G",
        *jvm_thread_limit_args(max_threads),
        f"-Djava.awt.headless={'true' if not display else 'false'}",
        f"-Djava.library.path={meta['natives_dir']}",
        "-DFabricMcEmu= net.minecraft.client.main.Main ",
        f"-Dartynis.t23.out={out_file}",
        f"-Dartynis.t23.groups={groups_csv}",
        "-Dartynis.t23.halt=true",
    ]
    if with_engine:
        cmd.extend([
            f"-Dartynis.cache.dir={CACHE}",
            f"-Dartynis.manifest.path={ROOT / 'patches' / 'manifest.json'}",
            f"-Dartynis.conflicts.path={ROOT / 'patches' / 'conflicts.json'}",
        ])
    cmd.extend([
        "-cp", os.pathsep.join(cp_entries),
        main_class,
        "--username", "ArtynisT23",
        "--version", "fabric-loader-0.20.1-1.20.1",
        "--gameDir", str(run_dir),
        "--assetsDir", meta["assets_dir"],
        "--assetIndex", meta["asset_index"],
        "--uuid", "00000000000030009000000000002317",
        "--accessToken", "0",
        "--userType", "legacy",
        "--versionType", "release",
        "--width", "640",
        "--height", "360",
    ])

    OUT_LOGS.mkdir(parents=True, exist_ok=True)
    log_file = OUT_LOGS / f"fabric_client_{tag}.log"
    rc, timed_out, elapsed_ms, lines = run_proc(
        f"t23-{tag}", cmd, run_dir, log_file, timeout_s, stop_on_done=False
    )
    record = json.loads(out_file.read_text(encoding="utf-8")) if out_file.exists() else None
    _, errors = extract_warn_error_records(lines, run_dir)
    print(
        f"[t23-conflicts] fabric-client/{tag:28s} exit={rc} timeout={timed_out} "
        f"elapsed={elapsed_ms}ms errors={len(errors)} has_rec={record is not None}",
        flush=True,
    )
    return {
        "tag": tag,
        "exit_code": rc,
        "timed_out": timed_out,
        "elapsed_ms": elapsed_ms,
        "record": record,
        "error_count": len(errors),
        "errors": errors,
        "log": str(log_file),
    }


def run_client_forge_baseline(baseline_dir: Path, low_priority: bool) -> None:
    env = jdk17_env()
    rw = gradlew_cmd(ROOT)
    run_subprocess(
        [*rw, "--no-daemon", ":verifier:verifierRun", "-PverifierArgs=client-setup"],
        cwd=ROOT, env=env, check=True, low_priority=low_priority,
    )
    if baseline_dir.exists():
        shutil.rmtree(baseline_dir)
    run_subprocess(
        [*rw, "--no-daemon", ":verifier:verifierRun", f"-PverifierArgs=client-baseline --out {baseline_dir}"],
        cwd=ROOT, env=env, check=True, low_priority=low_priority,
    )
    src_assets = ROOT / "verifier" / ".cache" / "mc-assets"
    dst_assets = CACHE / "mc-assets"
    if src_assets.is_dir():
        shutil.copytree(src_assets, dst_assets, dirs_exist_ok=True)


def run_forge_reverts_subset(
    mutation_ids: list[str],
    mutation_catalog: Path,
    baseline_dir: Path,
    report_out: Path,
    low_priority: bool,
    client_side: bool = False,
) -> tuple[bool, dict]:
    all_specs = json.loads(mutation_catalog.read_text(encoding="utf-8"))
    by_id = {s["id"]: s for s in all_specs}
    missing = [mid for mid in mutation_ids if mid not in by_id]
    if missing:
        raise ValueError(f"Mutation IDs missing from verifier/mutations.json: {missing}")
    subset = [by_id[mid] for mid in mutation_ids]
    subset_file = CACHE / "t23-conflicts-mutations-subset.json"
    subset_file.parent.mkdir(parents=True, exist_ok=True)
    subset_file.write_text(json.dumps(subset, indent=2), encoding="utf-8")

    env = jdk17_env()
    rw = gradlew_cmd(ROOT)
    proc = run_subprocess(
        [
            *rw, "--no-daemon", ":verifier:verifierRun",
            f"-PverifierArgs={'client-fast-catalog client-patch-reverts' if client_side else 'fast-catalog patch-reverts'} --catalog {subset_file} --mode {'restart' if client_side else 'auto'} --baseline-dir {baseline_dir} --out {report_out}",
        ],
        cwd=ROOT,
        env=env,
        check=False,
        low_priority=low_priority,
    )
    rep = json.loads(report_out.read_text(encoding="utf-8")) if report_out.exists() else {}
    return proc.returncode == 0 and rep.get("passed") is True, rep


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--group", required=True, help="Group key (looting or all)")
    parser.add_argument("--phase", required=True, choices=["tests", "impl"])
    parser.add_argument("--out", default="")
    parser.add_argument("--max-threads", type=int, default=default_max_threads())
    parser.add_argument("--low-priority", action=argparse.BooleanOptionalAction, default=default_low_priority())
    args = parser.parse_args()

    selected_keys = list(GROUPS.keys()) if args.group == "all" else [g.strip() for g in args.group.split(",") if g.strip()]
    for k in selected_keys:
        if k not in GROUPS:
            raise SystemExit(f"Unknown group: {k}")

    stripper_cp = build_all_artifacts(args.low_priority, selected_keys)

    scenarios: list[str] = []
    mutation_ids: list[str] = []
    fabric_strips: list[dict] = []
    for k in selected_keys:
        for s in GROUPS[k]["scenarios"]:
            if s not in scenarios:
                scenarios.append(s)
        for m in GROUPS[k]["mutation_ids"]:
            if m not in mutation_ids:
                mutation_ids.append(m)
        fabric_strips.extend(GROUPS[k]["fabric_strips"])

    mod_jars = {str(GROUPS[k]["mod_jar"]) for k in selected_keys}
    if len(mod_jars) != 1:
        raise SystemExit("Selected Task 23 groups use different Fabric test mods; run one group at a time")
    mod_jar = GROUPS[selected_keys[0]]["mod_jar"]
    runner_kinds = {GROUPS[k].get("runner", "server") for k in selected_keys}
    if len(runner_kinds) != 1:
        raise SystemExit("Selected Task 23 groups mix client and server runners; run one group at a time")
    runner_kind = next(iter(runner_kinds))
    client_side = runner_kind == "client"
    mutation_catalogs = {GROUPS[k]["mutation_catalog"] for k in selected_keys}
    if len(mutation_catalogs) != 1:
        raise SystemExit("Selected Task 23 groups use different mutation catalogs")
    mutation_catalog = next(iter(mutation_catalogs))

    groups_csv = ",".join(selected_keys)
    baseline_dir = CACHE / ("t23-conflicts-client-forge-baseline" if client_side else "t23-conflicts-forge-baseline")
    if client_side:
        run_client_forge_baseline(baseline_dir, args.low_priority)
    else:
        run_forge_baseline(baseline_dir, args.low_priority)
    baseline_checks = {}
    baseline_ok = True
    for s in scenarios:
        ok_s, msg_s = verify_trace_completed(baseline_dir / f"{s}.jsonl")
        baseline_checks[s] = {"ok": ok_s, "detail": msg_s}
        if not ok_s:
            baseline_ok = False

    probe_fn = run_fabric_probe_client if client_side else run_fabric_probe_server
    pure_fab = probe_fn(
        tag=f"pure_{'_'.join(selected_keys)}",
        run_dir=CACHE / f"t23-conflicts-fabric-pure-{'_'.join(selected_keys)}",
        groups_csv=groups_csv,
        with_engine=False,
        mod_jar=mod_jar,
        mod_override=None,
        max_threads=args.max_threads,
    )
    pure_rec = pure_fab["record"] or {}
    pure_fab_ok = (
        not pure_fab["timed_out"]
        and pure_fab["exit_code"] == 0
        and pure_rec.get("ok") is True
    )

    result: dict = {
        "group": args.group,
        "phase": args.phase,
        "scenarios": scenarios,
        "baseline_ok": baseline_ok,
        "baseline_checks": baseline_checks,
        "pure_fabric_ok": pure_fab_ok,
        "pure_fabric_error_count": pure_fab["error_count"],
        "pure_fabric_record": pure_rec,
    }
    if client_side and args.phase == "tests":
        result["baseline_traces"] = {
            s: (baseline_dir / f"{s}.jsonl").read_text(encoding="utf-8", errors="replace")
            for s in scenarios if (baseline_dir / f"{s}.jsonl").is_file()
        }

    if args.phase == "tests":
        reverts_ok = True
        reverts_report: dict = {}
        if mutation_ids:
            reverts_ok, reverts_report = run_forge_reverts_subset(
                mutation_ids,
                mutation_catalog,
                baseline_dir,
                OUT_ANALYSIS / f"t23_conflicts_reverts_{'_'.join(selected_keys)}.json",
                args.low_priority,
                client_side=client_side,
            )
        result["forge_reverts_ok"] = reverts_ok
        result["forge_reverts_total"] = len(mutation_ids)
        result["forge_reverts_caught"] = reverts_report.get("caughtCount", 0)
        result["forge_reverts_expected_catchable"] = reverts_report.get("expectedCatchableCount", 0)

        strip_results = []
        strips_all_caught = True
        for st in fabric_strips:
            sid = st["id"]
            stripped_jar = strip_fabric_mod(stripper_cp, mod_jar, sid, st["specs"])
            sres = probe_fn(
                tag=f"strip_{sid}",
                run_dir=CACHE / f"t23-conflicts-strip-{sid}",
                groups_csv=groups_csv,
                with_engine=False,
                mod_jar=mod_jar,
                mod_override=stripped_jar,
                max_threads=args.max_threads,
            )
            srec = sres["record"]
            log_text = Path(sres["log"]).read_text(encoding="utf-8", errors="replace") if Path(sres["log"]).is_file() else ""
            invalid_reason = ""
            for bad_marker in (
                "SHA-256 digest error",
                "java.lang.SecurityException",
                "Error parsing or using Mixin config",
                "InvalidMixinException",
            ):
                if bad_marker in log_text:
                    invalid_reason = f"invalid strip boot failure ({bad_marker})"
                    break

            if invalid_reason:
                failed_as_expected = False
                failure_kind = invalid_reason
            elif srec is not None and srec != pure_rec:
                failed_as_expected = True
                failure_kind = "record_mismatch"
            elif sres["exit_code"] != 0 and not sres["timed_out"]:
                failed_as_expected = True
                failure_kind = "runtime_failure"
            elif srec is None and not sres["timed_out"]:
                failed_as_expected = True
                failure_kind = "no_record_aborted"
            elif sres["timed_out"]:
                failed_as_expected = False
                failure_kind = "timeout"
            else:
                failed_as_expected = False
                failure_kind = "strip_not_caught"

            if not failed_as_expected:
                strips_all_caught = False
            strip_results.append({
                "id": sid,
                "specs": st["specs"],
                "exit_code": sres["exit_code"],
                "timed_out": sres["timed_out"],
                "failed_as_expected": failed_as_expected,
                "failure_kind": failure_kind,
                "record": srec,
                "log": sres["log"],
            })
        result["fabric_strips_ok"] = strips_all_caught
        result["fabric_strips"] = strip_results
        passed = baseline_ok and pure_fab_ok and reverts_ok and strips_all_caught
    else:
        actual_traces = CACHE / f"t23-conflicts-actual-traces-{'_'.join(selected_keys)}"
        if actual_traces.exists():
            shutil.rmtree(actual_traces)
        actual_traces.mkdir(parents=True, exist_ok=True)
        if client_side:
            rc_eng, to_eng, _ms_eng, lines_eng, log_eng = launch_fabric_client(
                f"t23_conflicts_client_forge_{'_'.join(selected_keys)}",
                CACHE / f"t23-conflicts-client-forge-run-{'_'.join(selected_keys)}",
                [TESTMOD_JAR, HARNESS_JAR],
                extra_jvm_args=[
                    f"-Drotcennoc.verifier.client.out={actual_traces}",
                    "-Drotcennoc.verifier.client.side=actual-client",
                    f"-Drotcennoc.verifier.client.seed={SEED}",
                    "-Drotcennoc.verifier.client.phase=main",
                    f"-Drotcennoc.verifier.client.scenarios={','.join(scenarios)}",
                ],
                max_threads=args.max_threads,
                timeout_s=300,
                clean_dir=True,
                sound_master=0.5,
            )
        else:
            rc_eng, to_eng, _ms_eng, lines_eng, log_eng = launch_fabric_server(
                f"t23_conflicts_forge_{'_'.join(selected_keys)}",
                CACHE / f"t23-conflicts-forge-run-{'_'.join(selected_keys)}",
                [TESTMOD_JAR, HARNESS_JAR],
                extra_jvm_args=[
                    f"-Drotcennoc.verifier.out={actual_traces}",
                    "-Drotcennoc.verifier.side=actual-server",
                    f"-Drotcennoc.verifier.seed={SEED}",
                    "-Drotcennoc.verifier.phase=main",
                    f"-Drotcennoc.verifier.scenarios={','.join(scenarios)}",
                ],
                max_threads=args.max_threads,
                timeout_s=240,
                clean_dir=True,
            )
        cmp_out = OUT_ANALYSIS / f"t23_conflicts_compare_{'_'.join(selected_keys)}.json"
        cmp_rc, cmp_verdicts = run_compare_subset(scenarios, baseline_dir, actual_traces, cmp_out, CLIENT_RULES_JSON if client_side else RULES_JSON)
        forge_parity_ok = (
            not to_eng
            and rc_eng == 0
            and len(cmp_verdicts) == len(scenarios)
            and all(v.get("outcome") == "PASS" for v in cmp_verdicts)
        )
        if not forge_parity_ok:
            print(f"[FAIL] Forge scenario parity failed (rc={rc_eng}, to={to_eng}, cmp_rc={cmp_rc})", flush=True)
            for ln in lines_eng[-40:]:
                print("  [FORGE_ENG] " + ln, flush=True)

        eng_fab = probe_fn(
            tag=f"engine_{'_'.join(selected_keys)}",
            run_dir=CACHE / f"t23-conflicts-fabric-engine-{'_'.join(selected_keys)}",
            groups_csv=groups_csv,
            with_engine=True,
            mod_jar=mod_jar,
            mod_override=None,
            max_threads=args.max_threads,
        )
        eng_rec = eng_fab["record"]
        extra_errs, _ = filter_extra_errors(diff_records(pure_fab["errors"], eng_fab["errors"]))
        fabric_parity_ok = (
            not eng_fab["timed_out"]
            and eng_fab["exit_code"] == 0
            and eng_rec == pure_rec
            and len(extra_errs) == 0
        )

        result["forge_parity_ok"] = forge_parity_ok
        result["forge_compare_verdicts"] = cmp_verdicts
        result["fabric_parity_ok"] = fabric_parity_ok
        result["engine_fabric_record"] = eng_rec
        result["fabric_extra_errors"] = extra_errs
        passed = baseline_ok and pure_fab_ok and forge_parity_ok and fabric_parity_ok

    result["passed"] = passed
    out_path = Path(args.out) if args.out else (OUT_ANALYSIS / f"task23_conflicts_{args.group}_{args.phase}.json")
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(json.dumps(result, indent=2, ensure_ascii=False), encoding="utf-8")
    print(f"[t23-conflicts] DONE group={args.group} phase={args.phase} passed={passed} -> {out_path}", flush=True)
    sys.exit(0 if passed else 1)


if __name__ == "__main__":
    main()
