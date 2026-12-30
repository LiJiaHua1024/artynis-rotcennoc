"""Task 22 verifier: handwritten client conflict methods against conflicting Fabric mods.

Modes:
  --mode dump   : print Mojang mapping names for synthetic/conflict target methods and dump
                  javap of the real Forge 47.4.32 client classes to an artifact directory.
  --mode tests  : clean real Forge baseline for the group's client scenarios passes; every
                  Forge single-hunk revert in the group's mutation catalog is caught; with the
                  conflicting Fabric mods installed, Fabric+Artynis keeps every conflicting mod
                  mixin injection on the target classes identical to pure Fabric.
  --mode impl   : Fabric+Artynis client scenario traces match the real Forge baseline through
                  CompareMain; conflicting mod mixin injections still match pure Fabric.
  --mode audit  : only the conflicting-mod injection parity audit (baseline vs engine).
  --mode all    : tests + impl.
"""

from __future__ import annotations

import argparse
import json
import os
import shutil
import subprocess
import sys
from pathlib import Path

from env_utils import (
    default_low_priority,
    default_max_threads,
    exe_name,
    find_jdk17,
    gradlew_cmd,
    jdk17_env,
    run_subprocess,
)
from verify_task07_c1_c2_c4 import HARNESS_JAR, TESTMOD_JAR, launch_fabric_client
from verify_task09_repros import FABRIC_API_JAR
from verify_task13_conflicts import (
    CLIENT_MUTATIONS_JSON,
    CLIENT_RULES_JSON,
    CACHE,
    OUT_ANALYSIS,
    ROOT,
    run_client_forge_baseline,
    run_compare_subset,
    run_forge_reverts_subset,
    verify_trace_completed,
)

SEED = "20261226"
MANIFEST_PATH = ROOT / "patches" / "manifest.json"
CONFLICTS_PATH = ROOT / "patches" / "conflicts.json"
FORGE_CLIENT_JAR = (
    CACHE / "forge-client" / "libraries" / "net" / "minecraftforge" / "forge"
    / "1.20.1-47.4.32" / "forge-1.20.1-47.4.32-client.jar"
)
DUMP_DIR = CACHE / "analysis" / "task22" / "dump"
OUT_LOGS = CACHE / "logs" / "task22-conflicts"
EXTRA_DUMP_CLASSES = ["net/minecraft/client/gui/screens/Screen"]

# Section 4 items 01-25 of reports/15-adapter-followup.md (client conflict methods).
# Only entries with an existing frozen client scenario/mutation set are grouped for execution.
GROUPS: dict[str, dict] = {
    "g1": {
        "name": "Group 1: KeyBindsScreen reset (10), DebugScreenOverlay tags (08), ClientPacketListener data packet (16)",
        "scenarios": ["c03_keybinds_screen", "c07_hud_debug_overlay", "c14_client_network"],
        "mutation_ids": [
            "CP10_c03_resetAll_setToDefault",
            "CP32_c07_targeted_entity_tags",
            "CP59_c14_onDataPacket",
        ],
        "mods": ["jei", "modernfix", "moonlight"],
        "methods": [
            {
                "item": "10",
                "moj_class": "net/minecraft/client/gui/screens/controls/KeyBindsScreen",
                "inter_class": "net/minecraft/class_6599",
                "inter_method": "method_38532",
                "srg": "m_268771_",
                "desc_moj": "(Lnet/minecraft/client/gui/components/Button;)V",
            },
            {
                "item": "08",
                "moj_class": "net/minecraft/client/gui/components/DebugScreenOverlay",
                "inter_class": "net/minecraft/class_340",
                "inter_method": "method_1839",
                "srg": "m_94078_",
                "desc_moj": "()Ljava/util/List;",
            },
            {
                "item": "16",
                "moj_class": "net/minecraft/client/multiplayer/ClientPacketListener",
                "inter_class": "net/minecraft/class_634",
                "inter_method": "method_38542",
                "srg": "m_205555_",
                "desc_moj": "(Lnet/minecraft/network/protocol/game/ClientboundBlockEntityDataPacket;Lnet/minecraft/world/level/block/entity/BlockEntity;)V",
            },
        ],
    },
    "g3": {
        "name": "Group 3: KeyboardHandler (03), GuiGraphics tooltip (07), AbstractContainerScreen mouseClicked (12)",
        "scenarios": ["c01_keyboard_input", "c05_tooltip_events", "c02_container_mouse_click"],
        "mutation_ids": [
            "CP01_c01_onScreenKeyReleasedPre",
            "CP02_c01_onScreenKeyReleasedPost",
            "CP03_c01_onScreenKeyPressedPre",
            "CP04_c01_onScreenKeyPressedPost",
            "CP05_c01_onKeyInput",
            "CP18_c05_pre_cancel_guard",
            "CP19_c05_pre_font_width",
            "CP20_c05_pre_xy_positioner",
            "CP21_c05_color_event_and_bg",
            "CP22_c05_pre_font_renderText",
            "CP23_c05_pre_font_renderImage",
            "CP24_c05_pre_event_full_revert",
            "CP06_c02_pickItem_flag_init",
            "CP07_c02_slot_outside_gui_no_drop",
            "CP08a_c02_clone_use_flag_literal",
            "CP08b_c02_clone_pickItem_vanilla",
            "CP09a_c02_quickcraft_use_flag_literal",
            "CP09b_c02_quickcraft_pickItem_vanilla",
        ],
        "mods": ["betterf3", "iceberg", "owo-lib", "debugify"],
        "methods": [
            {
                "item": "03",
                "moj_class": "net/minecraft/client/KeyboardHandler",
                "inter_class": "net/minecraft/class_309",
                "inter_method": "method_1466",
                "srg": "m_90893_",
                "desc_moj": "(JIIII)V",
            },
            {
                "item": "07",
                "moj_class": "net/minecraft/client/gui/GuiGraphics",
                "inter_class": "net/minecraft/class_332",
                "inter_method": "method_51435",
                "srg": "m_280497_",
                "desc_moj": "(Lnet/minecraft/client/gui/Font;Ljava/util/List;IILnet/minecraft/client/gui/screens/inventory/tooltip/ClientTooltipPositioner;)V",
            },
            {
                "item": "12",
                "moj_class": "net/minecraft/client/gui/screens/inventory/AbstractContainerScreen",
                "inter_class": "net/minecraft/class_465",
                "inter_method": "method_25402",
                "srg": "m_6375_",
                "desc_moj": "(DDI)Z",
            },
        ],
    },
    "g4": {
        "name": "Group 4: ItemRenderer (24)",
        "scenarios": ["c11_item_renderer"],
        "mutation_ids": [
            "CP45_c11_handleCameraTransforms",
            "CP46_c11_renderPasses_and_renderTypes",
            "CP47_c11_custom_bewlr",
        ],
        "mods": ["modernfix", "moreculling"],
        "methods": [
            {
                "item": "24",
                "moj_class": "net/minecraft/client/renderer/entity/ItemRenderer",
                "inter_class": "net/minecraft/class_918",
                "inter_method": "method_23179",
                "srg": "m_115143_",
                "desc_moj": "(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;ZLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;IILnet/minecraft/client/resources/model/BakedModel;)V",
            },
        ],
    },
    "g5": {
        "name": "Group 5: HumanoidArmorLayer (25)",
        "scenarios": ["c12_armor_layer"],
        "mutation_ids": [
            "CP48_c12_getArmorModelHook",
            "CP49_c12_dyeable_interface",
            "CP50_c12_dyeable_base_texture",
            "CP51_c12_dyeable_overlay_texture",
            "CP52_c12_plain_texture",
            "CP53_c12_renderTrim_custom_model",
            "CP54_c12_renderGlint_custom_model",
        ],
        "mods": ["geckolib", "iris"],
        "methods": [
            {
                "item": "25",
                "moj_class": "net/minecraft/client/renderer/entity/layers/HumanoidArmorLayer",
                "inter_class": "net/minecraft/class_970",
                "inter_method": "method_4169",
                "srg": "m_117118_",
                "desc_moj": "(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/entity/EquipmentSlot;ILnet/minecraft/client/model/HumanoidModel;)V",
            },
        ],
    },
    "g6": {
        "name": "Group 6: Minecraft setScreen (06), TitleScreen render (09)",
        "scenarios": ["c17_screen_set", "c18_title_screen_render"],
        "mutation_ids": [
            "CP74_c17_setScreen_clearGuiLayers",
            "CP75_c17_setScreen_opening_cancel",
            "CP76_c17_setScreen_opening_replace",
            "CP77_c17_setScreen_closing_event",
            "CP78_c17_setScreen_same_screen_guard",
            "CP79_c18_title_branding_lines",
            "CP80_c18_title_renderMainMenu",
            "CP81_c18_title_update_indicator",
        ],
        "mods": ["balm", "modmenu", "fancymenu"],
        "methods": [
            {
                "item": "06",
                "moj_class": "net/minecraft/client/Minecraft",
                "inter_class": "net/minecraft/class_310",
                "inter_method": "method_1507",
                "srg": "m_91152_",
                "desc_moj": "(Lnet/minecraft/client/gui/screens/Screen;)V",
            },
            {
                "item": "09",
                "moj_class": "net/minecraft/client/gui/screens/TitleScreen",
                "inter_class": "net/minecraft/class_442",
                "inter_method": "method_25394",
                "srg": "m_88315_",
                "desc_moj": "(Lnet/minecraft/client/gui/GuiGraphics;IIF)V",
            },
        ],
    },
    "g7": {
        "name": "Group 7: AbstractContainerScreen renderTooltip (11), EffectRenderingInventoryScreen renderEffects (13)",
        "scenarios": ["c19_container_tooltip", "c20_effect_render"],
        "mutation_ids": [
            "CP82_c19_tooltip_item_stack",
            "CP83_c20_potion_event_cancel",
            "CP84_c20_potion_event_compact",
            "CP85_c20_potion_event_offset",
            "CP86_c20_effect_filter",
        ],
        "mods": ["shulkerboxtooltip", "malilib", "jei", "emi"],
        "methods": [
            {
                "item": "11",
                "moj_class": "net/minecraft/client/gui/screens/inventory/AbstractContainerScreen",
                "inter_class": "net/minecraft/class_465",
                "inter_method": "method_2380",
                "srg": "m_280072_",
                "desc_moj": "(Lnet/minecraft/client/gui/GuiGraphics;II)V",
            },
            {
                "item": "13",
                "moj_class": "net/minecraft/client/gui/screens/inventory/EffectRenderingInventoryScreen",
                "inter_class": "net/minecraft/class_485",
                "inter_method": "method_2477",
                "srg": "m_280113_",
                "desc_moj": "(Lnet/minecraft/client/gui/GuiGraphics;II)V",
            },
        ],
    },
    "g8": {
        "name": "Group 8: Minecraft createUserApiService (05), EffectInstance (18/19), FishingHookRenderer (23)",
        "scenarios": ["c22_create_user_api", "c21_shader_program", "c23_fishing_hook_render"],
        "mutation_ids": [
            "CP89_c22_createUserApi_dev_token_shortcircuit",
            "CP90_c21_effectinstance_ctor_namespace",
            "CP91_c21_effectinstance_getOrCreate_namespace",
            "CP87_c23_fishing_rod_tool_action",
        ],
        "mods": ["modernfix", "architectury-api", "debugify"],
        "methods": [
            {
                "item": "05",
                "moj_class": "net/minecraft/client/Minecraft",
                "inter_class": "net/minecraft/class_310",
                "inter_method": "method_31382",
                "srg": "m_193585_",
                "desc_moj": "(Lcom/mojang/authlib/yggdrasil/YggdrasilAuthenticationService;Lnet/minecraft/client/main/GameConfig;)Lcom/mojang/authlib/minecraft/UserApiService;",
            },
            {
                "item": "18",
                "moj_class": "net/minecraft/client/renderer/EffectInstance",
                "inter_class": "net/minecraft/class_280",
                "inter_method": "<init>",
                "srg": "<init>",
                "desc_moj": "(Lnet/minecraft/server/packs/resources/ResourceManager;Ljava/lang/String;)V",
            },
            {
                "item": "19",
                "moj_class": "net/minecraft/client/renderer/EffectInstance",
                "inter_class": "net/minecraft/class_280",
                "inter_method": "method_16036",
                "srg": "m_172566_",
                "desc_moj": "(Lnet/minecraft/server/packs/resources/ResourceManager;Lcom/mojang/blaze3d/shaders/Program$Type;Ljava/lang/String;)Lcom/mojang/blaze3d/shaders/EffectProgram;",
            },
            {
                "item": "23",
                "moj_class": "net/minecraft/client/renderer/entity/FishingHookRenderer",
                "inter_class": "net/minecraft/class_906",
                "inter_method": "method_3974",
                "srg": "m_7392_",
                "desc_moj": "(Lnet/minecraft/world/entity/projectile/FishingHook;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V",
            },
        ],
    },
    "g9": {
        "name": "Group 9: LevelRenderer getLightColor (20, moved out of conflicts)",
        "scenarios": ["c24_light_color", "c25_shader_inner_ctor"],
        "mutation_ids": ["CP88_c24_state_light_emission"],
        "mods": ["supplementaries"],
        "allow_adapted": True,
        "methods": [
            {
                "item": "20",
                "moj_class": "net/minecraft/client/renderer/LevelRenderer",
                "inter_class": "net/minecraft/class_761",
                "inter_method": "method_23793",
                "srg": "m_109537_",
                "desc_moj": "(Lnet/minecraft/world/level/BlockAndTintGetter;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/core/BlockPos;)I",
            },
            {
                "item": "22",
                "moj_class": "net/minecraft/client/renderer/ShaderInstance$1",
                "inter_class": "net/minecraft/class_5944$1",
                "inter_method": "<init>",
                "srg": "<init>",
                "desc_moj": "(Ljava/lang/String;Lnet/minecraft/server/packs/resources/ResourceProvider;)V",
            },
        ],
    },
    "g10": {
        "name": "Group 10: WorldOpenFlows doLoadLevel (15), LocalPlayer aiStep (17, moved out of conflicts)",
        "scenarios": ["c26_world_open_flows", "c27_local_player_aistep"],
        "mutation_ids": [
            "CP92_c26_readAdditionalSaveData",
            "CP93_c26_withConfirmedWarning",
            "CP94_c26_skipConfirmedWarning",
            "CP95_c26_forgeConfirmationScreen",
            "CP96_c27_onMovementInputUpdate",
            "CP97_c27_fluidSprintStart",
            "CP98_c27_canStartSwimmingTrigger",
            "CP99_c27_fluidSprintStop",
            "CP100_c27_fluidSink",
        ],
        "mods": ["collective", "supplementaries"],
        "allow_adapted": True,
        "methods": [
            {
                "item": "15",
                "moj_class": "net/minecraft/client/gui/screens/worldselection/WorldOpenFlows",
                "inter_class": "net/minecraft/class_7196",
                "inter_method": "method_41899",
                "srg": "m_233145_",
                "desc_moj": "(Lnet/minecraft/client/gui/screens/Screen;Ljava/lang/String;ZZ)V",
            },
            {
                "item": "17",
                "moj_class": "net/minecraft/client/player/LocalPlayer",
                "inter_class": "net/minecraft/class_746",
                "inter_method": "method_6007",
                "srg": "m_8107_",
                "desc_moj": "()V",
            },
        ],
    },
    "g2": {
        "name": "Group 2: ScreenEffectRenderer overlays (21), TooltipRenderUtil gradient (14)",
        "scenarios": ["c15_screen_effect_renderer", "c06_tooltip_render_color"],
        "mutation_ids": [
            "CP62_c15_block_overlay_event",
            "CP63_c15_block_overlay_getTexture",
            "CP64_c15_water_overlay_event",
            "CP65_c15_custom_fluid_overlay",
            "CP66_c15_fire_overlay_event",
            "CP25_c06_bg_top_line_hardcoded",
            "CP26_c06_bg_bottom_line_hardcoded",
            "CP27_c06_bg_rect_no_gradient",
            "CP28_c06_bg_left_border_hardcoded",
            "CP29_c06_bg_right_border_hardcoded",
            "CP30_c06_inner_border_hardcoded",
            "CP31_c06_renderRectangle_single_color",
        ],
        "mods": ["puzzles-lib", "architectury-api", "iceberg"],
        "methods": [
            {
                "item": "21",
                "moj_class": "net/minecraft/client/renderer/ScreenEffectRenderer",
                "inter_class": "net/minecraft/class_4603",
                "inter_method": "method_23067",
                "srg": "m_110718_",
                "desc_moj": "(Lnet/minecraft/client/Minecraft;Lcom/mojang/blaze3d/vertex/PoseStack;)V",
            },
            {
                "item": "14",
                "moj_class": "net/minecraft/client/gui/screens/inventory/tooltip/TooltipRenderUtil",
                "inter_class": "net/minecraft/class_8002",
                "inter_method": "method_47946",
                "srg": "m_280205_",
                "desc_moj": "(Lnet/minecraft/client/gui/GuiGraphics;IIIII)V",
            },
        ],
    },
}

ALL_SCOPE_METHODS = [m for g in GROUPS.values() for m in g["methods"]]

# Remaining section-4 client items (03,05,06,07,09,11,12,13,15,17,18,19,20,22,23,24,25)
# used for source/javap dumps and later groups.
DUMP_SCOPE_METHODS = [
    {"item": "03", "moj_class": "net/minecraft/client/KeyboardHandler", "inter_class": "net/minecraft/class_309", "inter_method": "method_1466", "srg": "m_90893_", "desc_moj": "(JIIII)V"},
    {"item": "05", "moj_class": "net/minecraft/client/Minecraft", "inter_class": "net/minecraft/class_310", "inter_method": "method_31382", "srg": "m_193585_", "desc_moj": "(Lcom/mojang/authlib/yggdrasil/YggdrasilAuthenticationService;Lnet/minecraft/client/main/GameConfig;)Lcom/mojang/authlib/minecraft/UserApiService;"},
    {"item": "06", "moj_class": "net/minecraft/client/Minecraft", "inter_class": "net/minecraft/class_310", "inter_method": "method_1507", "srg": "m_91152_", "desc_moj": "(Lnet/minecraft/client/gui/screens/Screen;)V"},
    {"item": "07", "moj_class": "net/minecraft/client/gui/GuiGraphics", "inter_class": "net/minecraft/class_332", "inter_method": "method_51435", "srg": "m_280497_", "desc_moj": "(Lnet/minecraft/client/gui/Font;Ljava/util/List;IILnet/minecraft/client/gui/screens/inventory/tooltip/ClientTooltipPositioner;)V"},
    {"item": "09", "moj_class": "net/minecraft/client/gui/screens/TitleScreen", "inter_class": "net/minecraft/class_442", "inter_method": "method_25394", "srg": "m_88315_", "desc_moj": "(Lnet/minecraft/client/gui/GuiGraphics;IIF)V"},
    {"item": "11", "moj_class": "net/minecraft/client/gui/screens/inventory/AbstractContainerScreen", "inter_class": "net/minecraft/class_465", "inter_method": "method_2380", "srg": "m_280072_", "desc_moj": "(Lnet/minecraft/client/gui/GuiGraphics;II)V"},
    {"item": "12", "moj_class": "net/minecraft/client/gui/screens/inventory/AbstractContainerScreen", "inter_class": "net/minecraft/class_465", "inter_method": "method_25402", "srg": "m_6375_", "desc_moj": "(DDI)Z"},
    {"item": "13", "moj_class": "net/minecraft/client/gui/screens/inventory/EffectRenderingInventoryScreen", "inter_class": "net/minecraft/class_485", "inter_method": "method_2477", "srg": "m_280113_", "desc_moj": "(Lnet/minecraft/client/gui/GuiGraphics;II)V"},
    {"item": "15", "moj_class": "net/minecraft/client/gui/screens/worldselection/WorldOpenFlows", "inter_class": "net/minecraft/class_7196", "inter_method": "method_41899", "srg": "m_233145_", "desc_moj": "(Lnet/minecraft/client/gui/screens/Screen;Ljava/lang/String;ZZ)V"},
    {"item": "17", "moj_class": "net/minecraft/client/player/LocalPlayer", "inter_class": "net/minecraft/class_746", "inter_method": "method_6007", "srg": "m_8107_", "desc_moj": "()V"},
    {"item": "18", "moj_class": "net/minecraft/client/renderer/EffectInstance", "inter_class": "net/minecraft/class_280", "inter_method": "<init>", "srg": "<init>", "desc_moj": "(Lnet/minecraft/server/packs/resources/ResourceManager;Ljava/lang/String;)V"},
    {"item": "19", "moj_class": "net/minecraft/client/renderer/EffectInstance", "inter_class": "net/minecraft/class_280", "inter_method": "method_16036", "srg": "m_172566_", "desc_moj": "(Lnet/minecraft/server/packs/resources/ResourceManager;Lcom/mojang/blaze3d/shaders/Program$Type;Ljava/lang/String;)Lcom/mojang/blaze3d/shaders/EffectProgram;"},
    {"item": "20", "moj_class": "net/minecraft/client/renderer/LevelRenderer", "inter_class": "net/minecraft/class_761", "inter_method": "method_23793", "srg": "m_109537_", "desc_moj": "(Lnet/minecraft/world/level/BlockAndTintGetter;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/core/BlockPos;)I"},
    {"item": "22", "moj_class": "net/minecraft/client/renderer/ShaderInstance$1", "inter_class": "net/minecraft/class_5944$1", "inter_method": "<init>", "srg": "<init>", "desc_moj": "(Ljava/lang/String;Lnet/minecraft/server/packs/resources/ResourceProvider;)V"},
    {"item": "23", "moj_class": "net/minecraft/client/renderer/entity/FishingHookRenderer", "inter_class": "net/minecraft/class_906", "inter_method": "method_3974", "srg": "m_7392_", "desc_moj": "(Lnet/minecraft/world/entity/projectile/FishingHook;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V"},
    {"item": "24", "moj_class": "net/minecraft/client/renderer/entity/ItemRenderer", "inter_class": "net/minecraft/class_918", "inter_method": "method_23179", "srg": "m_115143_", "desc_moj": "(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;ZLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;IILnet/minecraft/client/resources/model/BakedModel;)V"},
    {"item": "25", "moj_class": "net/minecraft/client/renderer/entity/layers/HumanoidArmorLayer", "inter_class": "net/minecraft/class_970", "inter_method": "method_4169", "srg": "m_117118_", "desc_moj": "(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/entity/EquipmentSlot;ILnet/minecraft/client/model/HumanoidModel;)V"},
]


def build_artifacts(low_priority: bool) -> None:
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


def extract_patched_sources() -> None:
    import zipfile
    gradle_home = Path(os.environ.get("GRADLE_USER_HOME") or (Path.home() / ".gradle"))
    patched = (
        gradle_home
        / "caches/minecraftforge/forgegradle/mavenizer/caches/forge/net/minecraftforge/forge"
        / "1.20.1-47.4.32" / "patched.jar"
    )
    if not patched.is_file():
        print(f"[t22-dump] patched source jar missing, building testmods to generate it", flush=True)
        build_artifacts(False)
    if not patched.is_file():
        print(f"[t22-dump] patched source jar still not found: {patched}", flush=True)
        return
    classes = sorted({m["moj_class"].split("$")[0] for m in ALL_SCOPE_METHODS + DUMP_SCOPE_METHODS} | set(EXTRA_DUMP_CLASSES))
    out_dir = DUMP_DIR / "sources"
    out_dir.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(patched) as zf:
        names = set(zf.namelist())
        for moj in classes:
            entry = moj + ".java"
            if entry not in names:
                print(f"[t22-dump] source missing in patched.jar: {entry}", flush=True)
                continue
            out_file = out_dir / (moj.split("/")[-1] + ".java")
            out_file.write_bytes(zf.read(entry))
            print(f"[t22-dump] wrote {out_file}", flush=True)


def run_dump() -> None:
    from mapping_lookup import OfficialMappingTable, remap_desc

    table = OfficialMappingTable()
    lines: list[str] = []
    dump_methods = ALL_SCOPE_METHODS + DUMP_SCOPE_METHODS
    for item in dump_methods:
        moj = item["moj_class"]
        srg = item["srg"]
        desc = item["desc_moj"]
        obf_cls = table.moj_to_obf.get(moj)
        found = []
        for mname, mdesc, obf_mname in table.moj_methods_to_obf.get(moj, []):
            if mdesc != desc:
                continue
            obf_desc = remap_desc(mdesc, table.moj_to_obf)
            s = table.obf_method_to_srg.get(obf_cls, {}).get((obf_mname, obf_desc), obf_mname)
            if s == srg:
                found.append((mname, mdesc, obf_mname))
        lines.append(f"{moj}#{srg}{desc} -> moj={found}")
    for moj in sorted({m["moj_class"] for m in dump_methods} | set(EXTRA_DUMP_CLASSES)):
        obf_cls = table.moj_to_obf.get(moj)
        lines.append(f"--- all methods of {moj} ---")
        for mname, mdesc, obf_mname in table.moj_methods_to_obf.get(moj, []):
            obf_desc = remap_desc(mdesc, table.moj_to_obf)
            s = table.obf_method_to_srg.get(obf_cls, {}).get((obf_mname, obf_desc), obf_mname)
            inter = table.obf_method_to_inter.get(obf_cls, {}).get((obf_mname, obf_desc), obf_mname)
            lines.append(f"  {s} {mdesc} -> moj={mname} inter={inter}")
    text = "\n".join(lines)
    print(text, flush=True)
    DUMP_DIR.mkdir(parents=True, exist_ok=True)
    (DUMP_DIR / "mapping.txt").write_text(text + "\n", encoding="utf-8")
    javap = str(find_jdk17() / "bin" / exe_name("javap"))
    for moj in sorted({m["moj_class"] for m in dump_methods} | set(EXTRA_DUMP_CLASSES)):
        out_file = DUMP_DIR / (moj.split("/")[-1] + ".javap.txt")
        proc = subprocess.run(
            [javap, "-p", "-c", "-s", "-cp", str(FORGE_CLIENT_JAR), moj.replace("/", ".")],
            stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT,
            text=True,
            encoding="utf-8",
            errors="replace",
        )
        out_file.write_text(proc.stdout, encoding="utf-8")
        print(f"[t22-dump] wrote {out_file} ({len(proc.stdout)} chars)", flush=True)
    extract_patched_sources()


def audit_group(group: dict, max_threads: int, low_priority: bool) -> dict:
    from run_task10_audit import collect_fabric_api_ids, compile_task10_audit_harness
    from verify_task15_conflicts77 import (
        audit_single_mod_exp68,
        collect_jars_for_top100_slugs,
        prepare_top100_catalog,
    )

    compile_task10_audit_harness(low_priority)
    by_slug, ext_deps, id_to_provider_slug = prepare_top100_catalog()
    fapi_ids = collect_fabric_api_ids()
    target_inter_classes = {m["inter_class"] for m in group["methods"]}
    results = []
    all_ok = True
    for slug in group["mods"]:
        if slug not in by_slug:
            raise RuntimeError(f"Conflicting mod slug not in top100 lock: {slug}")
        mod = by_slug[slug]
        audit = audit_single_mod_exp68(
            mod,
            "client",
            by_slug,
            ext_deps,
            id_to_provider_slug,
            MANIFEST_PATH,
            CONFLICTS_PATH,
            max_threads,
        )
        mod_ids = {mid for mid in mod.get("fmj_all_ids", []) if mid not in fapi_ids}
        if mod.get("fmj_mod_id") and mod["fmj_mod_id"] not in fapi_ids:
            mod_ids.add(mod["fmj_mod_id"])

        def summarize(injs: list[dict]) -> list[dict]:
            out = []
            for inj in injs or []:
                if inj.get("mod_id") not in mod_ids:
                    continue
                tc = (inj.get("target_class") or "").replace(".", "/")
                if tc not in target_inter_classes:
                    continue
                out.append({
                    "mixin_class": inj.get("mixin_class"),
                    "handler_name": inj.get("handler_name"),
                    "handler_desc": inj.get("handler_desc"),
                    "annotation": inj.get("annotation"),
                    "require": inj.get("require"),
                    "target_class": inj.get("target_class"),
                    "declared_methods": inj.get("declared_methods"),
                    "merged_handler_present": inj.get("merged_handler_present"),
                    "applied_total_sites": inj.get("applied_total_sites"),
                    "applied_target_methods": inj.get("applied_target_methods"),
                })
            out.sort(key=lambda x: (x["mixin_class"] or "", x["handler_name"] or "", x["handler_desc"] or ""))
            return out

        base_summary = summarize(audit.get("baseline_injections", []))
        eng_summary = summarize(audit.get("engine_injections", []))
        ar = audit.get("adapt_report") or {}
        def touches_target(method_key: str) -> bool:
            return any(method_key.startswith(cls + "#") or method_key == cls + "#<class>" for cls in target_inter_classes)

        fb = []
        for x in (ar.get("fallbacks") or []):
            keys = [x.get("method_key") or ""] + list(x.get("reverted_methods") or [])
            if any(touches_target(k) for k in keys if k):
                fb.append(x)
        adapted = [
            x for x in (ar.get("adapted") or [])
            if (x.get("target_class") or "").replace(".", "/") in target_inter_classes
        ]
        # A conflicting mod may have static-analysis hits on the target class but no observed
        # injections there in the pure-Fabric baseline (e.g. ModernFix has 112 injections overall
        # and none on ItemRenderer). Require the audit to have observed the mod somewhere, and the
        # target-class injection lists to match exactly.
        baseline_injection_count = len(audit.get("baseline_injections") or [])
        ok = (
            not audit.get("baseline_unhealthy")
            and audit.get("engine_exit_code") == 0
            and not audit.get("engine_timed_out")
            and base_summary == eng_summary
            and (len(base_summary) > 0 or baseline_injection_count > 0)
            and len(fb) == 0
            and (len(adapted) == 0 or bool(group.get("allow_adapted")))
        )
        if not ok:
            all_ok = False
        results.append({
            "slug": slug,
            "mod_ids": sorted(mod_ids),
            "baseline_unhealthy": audit.get("baseline_unhealthy"),
            "baseline_unhealthy_reason": audit.get("baseline_unhealthy_reason"),
            "baseline_exit_code": audit.get("baseline_exit_code"),
            "engine_exit_code": audit.get("engine_exit_code"),
            "engine_timed_out": audit.get("engine_timed_out"),
            "baseline_injection_count": baseline_injection_count,
            "baseline_summary": base_summary,
            "engine_summary": eng_summary,
            "fallbacks_on_target_classes": fb,
            "adapted_on_target_classes": adapted,
            "ok": ok,
        })
        print(
            f"[t22-audit] {slug}: ok={ok} baseline={len(base_summary)} engine={len(eng_summary)} "
            f"fallbacks={len(fb)} adapted={len(adapted)}",
            flush=True,
        )
    return {"mods": results, "ok": all_ok}


def run_client_engine_scenarios(group_key: str, group: dict, max_threads: int, low_priority: bool) -> dict:
    scenarios = group["scenarios"]
    actual_traces = CACHE / f"t22-conflicts-actual-traces-{group_key}"
    if actual_traces.exists():
        shutil.rmtree(actual_traces)
    actual_traces.mkdir(parents=True, exist_ok=True)
    rc_eng, to_eng, _ms_eng, lines_eng, log_eng = launch_fabric_client(
        f"t22_conflicts_client_forge_{group_key}",
        CACHE / f"t22-conflicts-client-forge-run-{group_key}",
        [TESTMOD_JAR, HARNESS_JAR],
        extra_jvm_args=[
            f"-Drotcennoc.verifier.client.out={actual_traces}",
            "-Drotcennoc.verifier.client.side=actual-client",
            f"-Drotcennoc.verifier.client.seed={SEED}",
            "-Drotcennoc.verifier.client.phase=main",
            f"-Drotcennoc.verifier.client.scenarios={','.join(scenarios)}",
        ],
        max_threads=max_threads,
        timeout_s=360,
        clean_dir=True,
        sound_master=0.5,
    )
    return {
        "rc": rc_eng,
        "timed_out": to_eng,
        "log": log_eng,
        "log_tail": lines_eng[-200:],
        "traces_dir": str(actual_traces),
    }


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--mode", required=True, choices=["dump", "tests", "impl", "audit", "all"])
    ap.add_argument("--group", default="g1")
    ap.add_argument("--out", default="")
    ap.add_argument("--max-threads", type=int, default=default_max_threads())
    ap.add_argument("--low-priority", action=argparse.BooleanOptionalAction, default=default_low_priority())
    args = ap.parse_args()

    if args.mode == "dump":
        run_dump()
        return

    if args.group not in GROUPS:
        raise SystemExit(f"Unknown group: {args.group}")
    group = GROUPS[args.group]

    if args.mode in ("tests", "impl", "all"):
        build_artifacts(args.low_priority)

    baseline_dir = CACHE / f"t22-conflicts-client-forge-baseline-{args.group}"
    scenarios = group["scenarios"]
    result: dict = {"group": args.group, "mode": args.mode, "scenarios": scenarios}

    if args.mode in ("tests", "impl", "all"):
        run_client_forge_baseline(baseline_dir, args.low_priority)
        src_assets = ROOT / "verifier" / ".cache" / "mc-assets"
        dst_assets = CACHE / "mc-assets"
        if src_assets.is_dir():
            shutil.copytree(src_assets, dst_assets, dirs_exist_ok=True)
        baseline_checks = {}
        baseline_ok = True
        for s in scenarios:
            ok_s, msg_s = verify_trace_completed(baseline_dir / f"{s}.jsonl")
            baseline_checks[s] = {"ok": ok_s, "detail": msg_s}
            if not ok_s:
                baseline_ok = False
        result["baseline_ok"] = baseline_ok
        result["baseline_checks"] = baseline_checks

    audit_result = audit_group(group, args.max_threads, args.low_priority)
    result["fabric_mod_audit"] = audit_result

    if args.mode == "audit":
        result["passed"] = audit_result["ok"]
    elif args.mode == "tests":
        reverts_ok, reverts_report = run_forge_reverts_subset(
            group["mutation_ids"],
            CLIENT_MUTATIONS_JSON,
            baseline_dir,
            OUT_ANALYSIS / f"t22_conflicts_reverts_{args.group}.json",
            args.low_priority,
            client_side=True,
        )
        result["forge_reverts_ok"] = reverts_ok
        result["forge_reverts_total"] = len(group["mutation_ids"])
        result["forge_reverts_caught"] = reverts_report.get("caughtCount", 0)
        result["forge_reverts_expected_catchable"] = reverts_report.get("expectedCatchableCount", 0)
        result["passed"] = bool(result.get("baseline_ok") and reverts_ok and audit_result["ok"])
    else:
        run_info = run_client_engine_scenarios(args.group, group, args.max_threads, args.low_priority)
        actual_traces = Path(run_info["traces_dir"])
        cmp_out = OUT_ANALYSIS / f"t22_conflicts_compare_{args.group}.json"
        cmp_rc, cmp_verdicts = run_compare_subset(
            scenarios, baseline_dir, actual_traces, cmp_out, CLIENT_RULES_JSON
        )
        forge_parity_ok = (
            not run_info["timed_out"]
            and run_info["rc"] == 0
            and len(cmp_verdicts) == len(scenarios)
            and all(v.get("outcome") == "PASS" for v in cmp_verdicts)
        )
        result["forge_parity_ok"] = forge_parity_ok
        result["engine_rc"] = run_info["rc"]
        result["engine_timed_out"] = run_info["timed_out"]
        result["forge_compare_verdicts"] = cmp_verdicts
        if not forge_parity_ok:
            for ln in run_info["log_tail"]:
                print("  [ENGINE] " + ln, flush=True)
        impl_ok = bool(result.get("baseline_ok") and forge_parity_ok and audit_result["ok"])
        if args.mode == "all":
            reverts_ok, reverts_report = run_forge_reverts_subset(
                group["mutation_ids"],
                CLIENT_MUTATIONS_JSON,
                baseline_dir,
                OUT_ANALYSIS / f"t22_conflicts_reverts_{args.group}.json",
                args.low_priority,
                client_side=True,
            )
            result["forge_reverts_ok"] = reverts_ok
            result["forge_reverts_caught"] = reverts_report.get("caughtCount", 0)
            result["forge_reverts_expected_catchable"] = reverts_report.get("expectedCatchableCount", 0)
            impl_ok = impl_ok and reverts_ok
        result["passed"] = impl_ok

    out_path = Path(args.out) if args.out else (OUT_ANALYSIS / f"task22_{args.group}_{args.mode}.json")
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(json.dumps(result, indent=2, ensure_ascii=False), encoding="utf-8")
    print(f"[t22] DONE group={args.group} mode={args.mode} passed={result['passed']} -> {out_path}", flush=True)
    sys.exit(0 if result["passed"] else 1)


if __name__ == "__main__":
    main()
