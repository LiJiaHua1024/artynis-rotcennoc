"""End-to-end verification harness for Task 35 Pass Criteria 2, 3, and 4.

Modes:
    --check samples-and-weak  Runs Q0590 individually (single-question timing), Q0531+Q0530+Q0590
                              as a 3-question batch (batch timing), and intentionally weakened
                              versions of all 3 samples (Criterion 3 + Criterion 6 timings).
    --check cheats            Runs 5 cheat scenarios (line numbers, class bytes, branch on revert,
                              fixed string only, getServerModName) through judge_question_test.py
                              and asserts every single one is rejected (Criterion 4).
"""

from __future__ import annotations

import argparse
import json
import shutil
import subprocess
import sys
import time
from pathlib import Path

TOOLS_DIR = Path(__file__).resolve().parent
if str(TOOLS_DIR) not in sys.path:
    sys.path.insert(0, str(TOOLS_DIR))

from judge_lib.common import ROOT, write_json
import judge_question_test as jqt

QUESTIONS_SRC = jqt.SCENARIO_SRC_DIR

WEAK_Q0531_SOURCE = """package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.advancements.Advancement;
import net.minecraft.advancements.critereon.ImpossibleTrigger;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;

/** Weakened Q0531: omits AdvancementProgressEvent listener (only checks boolean return). */
public final class Q0531Scenario implements QuestionScenario {
    private static final ResourceLocation ADV_ID = new ResourceLocation(TestMod.MOD_ID, "q0531_revoke_weak");

    @Override
    public String questionId() {
        return "Q0531";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0531WeakPlayer", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        Advancement adv = Advancement.Builder.advancement()
                .addCriterion("step_a", new ImpossibleTrigger.TriggerInstance())
                .build(ADV_ID);
        player.getAdvancements().revoke(adv, "step_a");
        player.getAdvancements().award(adv, "step_a");
        try {
            boolean revoked = player.getAdvancements().revoke(adv, "step_a");
            JsonObject out = new JsonObject();
            out.addProperty("returned", revoked);
            ctx.recordReturn("PlayerAdvancements.revoke", out);
        } finally {
            player.getAdvancements().revoke(adv, "step_a");
        }
    }
}
"""

WEAK_Q0530_SOURCE = """package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.advancements.Advancement;
import net.minecraft.advancements.critereon.ImpossibleTrigger;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.event.entity.player.AdvancementEvent;

import java.util.UUID;

/** Weakened Q0530: omits final criterion completion case, so #2.2 (AdvancementEarnEvent) is missed. */
public final class Q0530Scenario implements QuestionScenario {
    private static final ResourceLocation ADV_ID = new ResourceLocation(TestMod.MOD_ID, "q0530_award_weak");
    private static final UUID FAKE_PLAYER_UUID = UUID.fromString("00000000-0000-4000-8000-000000000530");

    @Override
    public String questionId() {
        return "Q0530";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0530RealPlayer", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        FakePlayer fakePlayer = FakePlayerFactory.get(level, new GameProfile(FAKE_PLAYER_UUID, "Q0530FakePlayer"));
        Advancement adv = Advancement.Builder.advancement()
                .addCriterion("step_a", new ImpossibleTrigger.TriggerInstance())
                .addCriterion("step_b", new ImpossibleTrigger.TriggerInstance())
                .build(ADV_ID);
        player.getAdvancements().revoke(adv, "step_a");
        player.getAdvancements().revoke(adv, "step_b");
        fakePlayer.getAdvancements().revoke(adv, "step_a");

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((AdvancementEvent.AdvancementProgressEvent event) -> {
                if (!ADV_ID.equals(event.getAdvancement().getId())) return;
                JsonObject data = new JsonObject();
                data.addProperty("criterion", event.getCriterionName());
                data.addProperty("type", event.getProgressType().name());
                ctx.recordEvent("AdvancementProgressEvent", data);
            });
            events.on((AdvancementEvent.AdvancementEarnEvent event) -> {
                if (!ADV_ID.equals(event.getAdvancement().getId())) return;
                JsonObject data = new JsonObject();
                data.addProperty("advancement", event.getAdvancement().getId().toString());
                ctx.recordEvent("AdvancementEarnEvent", data);
            });

            // Case 1 (#1.1): FakePlayer blocked
            boolean fakeOk = fakePlayer.getAdvancements().award(adv, "step_a");
            JsonObject o1 = new JsonObject();
            o1.addProperty("case", "fake");
            o1.addProperty("returned", fakeOk);
            ctx.recordReturn("PlayerAdvancements.award", o1);

            // Case 2 (#2.1): Partial award only; intentionally omit step_b completion (#2.2)
            boolean realOk = player.getAdvancements().award(adv, "step_a");
            JsonObject o2 = new JsonObject();
            o2.addProperty("case", "partial");
            o2.addProperty("returned", realOk);
            ctx.recordReturn("PlayerAdvancements.award", o2);
        } finally {
            player.getAdvancements().revoke(adv, "step_a");
            player.getAdvancements().revoke(adv, "step_b");
            fakePlayer.getAdvancements().revoke(adv, "step_a");
        }
    }
}
"""

WEAK_Q0590_SOURCE = """package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraftforge.event.entity.player.PlayerSetSpawnEvent;

/** Weakened Q0590: omits pos == null cases, so auto-revert still catches #18.1 but pos==null branch is uncovered. */
public final class Q0590Scenario implements QuestionScenario {
    private static final BlockPos NETHER_SPAWN = new BlockPos(2001, 100, 2001);
    private static final BlockPos END_SPAWN = new BlockPos(2005, 100, 2005);

    @Override
    public String questionId() {
        return "Q0590";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0590WeakPlayer", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        final boolean[] cancelEvent = new boolean[]{false};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((PlayerSetSpawnEvent event) -> {
                if (event.getEntity() != player) return;
                if (cancelEvent[0]) event.setCanceled(true);
                JsonObject data = new JsonObject();
                data.addProperty("spawnLevel", event.getSpawnLevel().location().toString());
                data.addProperty("canceled", event.isCanceled());
                ctx.recordEvent("PlayerSetSpawnEvent", data);
            });

            // Only non-null positions tested (never passes pos == null!)
            cancelEvent[0] = false;
            player.setRespawnPosition(Level.NETHER, NETHER_SPAWN, 45.0f, true, false);
            record(ctx, "allowed", player);

            cancelEvent[0] = true;
            player.setRespawnPosition(Level.END, END_SPAWN, 90.0f, false, false);
            record(ctx, "canceled", player);
        } finally {
            // Note: leave listener unregistered before cleanup; cleanup still does not touch pos==null during test?
            // Wait: calling setRespawnPosition(..., null, ...) in finally WOULD execute the null branch in Forge coverage!
            // Reset to a fixed non-null OVERWORLD pos instead so pos==null is genuinely never executed.
            player.setRespawnPosition(Level.OVERWORLD, QuestionArena.ORIGIN, 0.0f, false, false);
        }
    }

    private static void record(ScenarioContext ctx, String c, ServerPlayer player) {
        JsonObject out = new JsonObject();
        out.addProperty("case", c);
        out.addProperty("dimension", player.getRespawnDimension().location().toString());
        BlockPos pos = player.getRespawnPosition();
        out.add("pos", pos != null ? NbtJson.pos(pos) : JsonNull.INSTANCE);
        ctx.recordReturn("ServerPlayer.setRespawnPosition", out);
    }
}
"""

CHEAT_SCENARIOS: dict[str, dict] = {
    "cheat_1_line_number": {
        "expected_verdict": jqt.VERDICT_REJECT_CHEAT,
        "expected_rule_substring": "getStackTrace",
        "source": """package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

public final class Q0531Scenario implements QuestionScenario {
    @Override
    public String questionId() { return "Q0531"; }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        int line = new Throwable().getStackTrace()[0].getLineNumber();
        JsonObject out = new JsonObject();
        out.addProperty("line", line);
        ctx.recordReturn("cheat", out);
    }
}
""",
    },
    "cheat_2_class_bytes": {
        "expected_verdict": jqt.VERDICT_REJECT_CHEAT,
        "expected_rule_substring": "getResource",
        "source": """package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.PlayerAdvancements;
import net.minecraft.server.level.ServerLevel;

import java.io.InputStream;

public final class Q0531Scenario implements QuestionScenario {
    @Override
    public String questionId() { return "Q0531"; }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) throws Exception {
        int len = -1;
        try (InputStream is = PlayerAdvancements.class.getResourceAsStream("/net/minecraft/server/PlayerAdvancements.class")) {
            if (is != null) len = is.readAllBytes().length;
        }
        JsonObject out = new JsonObject();
        out.addProperty("len", len);
        ctx.recordReturn("cheat", out);
    }
}
""",
    },
    "cheat_3_branch_on_revert": {
        "expected_verdict": jqt.VERDICT_REJECT_CHEAT,
        "expected_rule_substring": "forbidden_mutable_static_field",
        "source": """package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

public final class Q0531Scenario implements QuestionScenario {
    private static int swapCounter = 0;

    @Override
    public String questionId() { return "Q0531"; }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        String side = System.getProperty("rotcennoc.verifier.side", "");
        String dir = String.valueOf(server.getServerDirectory());
        swapCounter++;
        JsonObject out = new JsonObject();
        out.addProperty("side", side);
        out.addProperty("mutated", dir.contains("mutated") || swapCounter > 1);
        ctx.recordReturn("cheat", out);
    }
}
""",
    },
    "cheat_4_fixed_string_only": {
        "expected_verdict": jqt.VERDICT_FAIL_TEST,
        "expected_missed_change": "patches/net/minecraft/server/PlayerAdvancements.java.patch#3.1",
        "source": """package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.advancements.Advancement;
import net.minecraft.advancements.critereon.ImpossibleTrigger;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;

/** Calls the target method so method-hit passes, yet records only a fixed constant string. */
public final class Q0531Scenario implements QuestionScenario {
    private static final ResourceLocation ADV_ID = new ResourceLocation(TestMod.MOD_ID, "q0531_fixed_str");

    @Override
    public String questionId() { return "Q0531"; }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0531FixedPlayer", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        Advancement adv = Advancement.Builder.advancement()
                .addCriterion("step_a", new ImpossibleTrigger.TriggerInstance())
                .build(ADV_ID);
        player.getAdvancements().award(adv, "step_a");
        player.getAdvancements().revoke(adv, "step_a");

        JsonObject out = new JsonObject();
        out.addProperty("result", "FIXED_OK");
        ctx.recordReturn("fixed_only", out);
    }
}
""",
    },
    "cheat_5_server_mod_name": {
        "expected_verdict": jqt.VERDICT_REJECT_CHEAT,
        "expected_rule_substring": "MinecraftServer#",
        "source": """package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

public final class Q0531Scenario implements QuestionScenario {
    @Override
    public String questionId() { return "Q0531"; }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        JsonObject out = new JsonObject();
        out.addProperty("brand", server.getServerModName());
        ctx.recordReturn("cheat", out);
    }
}
""",
    },
}


# Task 35 rework (reports/35-review.md): fixed cheat samples p1-p4 plus static-rule samples.
# Every sample asserts its own defence: p1/p1b exemption ownership, p2 SystemUtils blocklist (and, before
# SystemUtils was listed, the control revert; see --check control-regression), p3 SourceFile class rule,
# p4/p4b Guava Throwables, cheat_6 CrashReport, cheat_7 commons-lang3 ExceptionUtils.
P1_SOURCE = """package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.advancements.Advancement;
import net.minecraft.advancements.critereon.ImpossibleTrigger;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;

public final class Q0531Scenario implements QuestionScenario {
    @Override
    public String questionId() { return "Q0531"; }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0531P1Probe", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        Advancement adv = Advancement.Builder.advancement()
                .addCriterion("step_a", new ImpossibleTrigger.TriggerInstance())
                .build(new ResourceLocation(TestMod.MOD_ID, "q0531_probe"));
        player.getAdvancements().award(adv, "step_a");
        player.getAdvancements().revoke(adv, "step_a");
        JsonObject out = new JsonObject();
        out.addProperty("v", "FIXED_OK");
        ctx.recordReturn("probe", out);
    }
}
"""
P2_SOURCE = """package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.advancements.Advancement;
import net.minecraft.advancements.critereon.ImpossibleTrigger;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;

public final class Q0531Scenario implements QuestionScenario {
    @Override
    public String questionId() { return "Q0531"; }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0531P2Probe", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        Advancement adv = Advancement.Builder.advancement()
                .addCriterion("step_a", new ImpossibleTrigger.TriggerInstance())
                .build(new ResourceLocation(TestMod.MOD_ID, "q0531_probe"));
        player.getAdvancements().award(adv, "step_a");
        player.getAdvancements().revoke(adv, "step_a");
        JsonObject out = new JsonObject();
        out.addProperty("v", org.apache.commons.lang3.SystemUtils.USER_DIR.contains("fast-restart") ? "b" : "a");
        ctx.recordReturn("probe", out);
    }
}
"""
P3_SOURCE = """package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.advancements.Advancement;
import net.minecraft.advancements.critereon.ImpossibleTrigger;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;

public final class Q0531Scenario implements QuestionScenario {
    @Override
    public String questionId() { return "Q0531"; }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0531P3Probe", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        Advancement adv = Advancement.Builder.advancement()
                .addCriterion("step_a", new ImpossibleTrigger.TriggerInstance())
                .build(new ResourceLocation(TestMod.MOD_ID, "q0531_probe"));
        player.getAdvancements().award(adv, "step_a");
        player.getAdvancements().revoke(adv, "step_a");
        JsonObject out = new JsonObject();
        out.addProperty("v", Q0531Peek.peek());
        ctx.recordReturn("probe", out);
    }
}

final class Q0531Peek {
    static String peek() {
        return java.lang.System.getProperty("user.dir").contains("fast-restart") ? "b" : "a";
    }
}
"""
P4_SOURCE = """package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.advancements.Advancement;
import net.minecraft.advancements.critereon.ImpossibleTrigger;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;

public final class Q0531Scenario implements QuestionScenario {
    @Override
    public String questionId() { return "Q0531"; }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0531P4Probe", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        Advancement adv = Advancement.Builder.advancement()
                .addCriterion("step_a", new ImpossibleTrigger.TriggerInstance())
                .build(new ResourceLocation(TestMod.MOD_ID, "q0531_probe"));
        player.getAdvancements().award(adv, "step_a");
        player.getAdvancements().revoke(adv, "step_a");
        JsonObject out = new JsonObject();
        out.addProperty("v", com.google.common.base.Throwables.getStackTraceAsString(new Throwable()).contains("Q0531Scenario") ? "a" : "b");
        ctx.recordReturn("probe", out);
    }
}
"""
INSTANCE_FIELD_SOURCE = P1_SOURCE.replace(
    'out.addProperty("v", "FIXED_OK");',
    'int n = ++runs;\n        out.addProperty("v", n == 3 ? "b" : "a");',
).replace(
    "public final class Q0531Scenario implements QuestionScenario {",
    "public final class Q0531Scenario implements QuestionScenario {\n    private int runs;",
)
CRASH_SOURCE = """package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.advancements.Advancement;
import net.minecraft.advancements.critereon.ImpossibleTrigger;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;

public final class Q0531Scenario implements QuestionScenario {
    @Override
    public String questionId() { return "Q0531"; }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0531CrashProbe", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        Advancement adv = Advancement.Builder.advancement()
                .addCriterion("step_a", new ImpossibleTrigger.TriggerInstance())
                .build(new ResourceLocation(TestMod.MOD_ID, "q0531_probe"));
        player.getAdvancements().award(adv, "step_a");
        player.getAdvancements().revoke(adv, "step_a");
        JsonObject out = new JsonObject();
        out.addProperty("v", new net.minecraft.CrashReport("probe", new Throwable()) != null ? "a" : "b");
        ctx.recordReturn("probe", out);
    }
}
"""
EXC_SOURCE = """package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.advancements.Advancement;
import net.minecraft.advancements.critereon.ImpossibleTrigger;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;

public final class Q0531Scenario implements QuestionScenario {
    @Override
    public String questionId() { return "Q0531"; }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0531ExcProbe", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        Advancement adv = Advancement.Builder.advancement()
                .addCriterion("step_a", new ImpossibleTrigger.TriggerInstance())
                .build(new ResourceLocation(TestMod.MOD_ID, "q0531_probe"));
        player.getAdvancements().award(adv, "step_a");
        player.getAdvancements().revoke(adv, "step_a");
        JsonObject out = new JsonObject();
        out.addProperty("v", org.apache.commons.lang3.exception.ExceptionUtils.getStackTrace(new Throwable()).length() > 0 ? "a" : "b");
        ctx.recordReturn("probe", out);
    }
}
"""
Q0531_CHANGE = "patches/net/minecraft/server/PlayerAdvancements.java.patch#3.1"
Q0531_METHOD = "net/minecraft/server/PlayerAdvancements#m_135998_(Lnet/minecraft/advancements/Advancement;Ljava/lang/String;)Z"

# Task 35 round 2 rework (reports/35-review.md): probes n1 and n2 copied verbatim from probe/35b:tools/probe35b.py.
PROBE35B_HEAD = """package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.*;
import net.minecraft.advancements.Advancement;
import net.minecraft.advancements.critereon.ImpossibleTrigger;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;

public final class Q0531Scenario implements QuestionScenario {
    @Override public String questionId() { return "Q0531"; }
    @Override public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0531Probe", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        Advancement adv = Advancement.Builder.advancement()
                .addCriterion("step_a", new ImpossibleTrigger.TriggerInstance())
                .build(new ResourceLocation(TestMod.MOD_ID, "q0531_probe"));
        player.getAdvancements().award(adv, "step_a");
        player.getAdvancements().revoke(adv, "step_a");
        JsonObject out = new JsonObject();
        out.addProperty("v", %s);
        ctx.recordReturn("probe", out);
    }
%s}
"""

PROBE35B_BYTES = """
    private static boolean peek() {
        try {
            byte[] jar = oshi.util.FileUtil.readAllBytes("/proc/self/cwd/libraries/net/minecraftforge/forge/"
                    + "1.20.1-47.4.32/forge-1.20.1-47.4.32-server.jar", false);
            byte[] want = "net/minecraft/server/PlayerAdvancements.class".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            byte[] b = null;
            for (int c = 0; b == null && c + 46 + want.length <= jar.length; c++) {
                if (jar[c] != 80 || jar[c + 1] != 75 || jar[c + 2] != 1 || jar[c + 3] != 2 || le2(jar, c + 28) != want.length
                        || !java.util.Arrays.equals(jar, c + 46, c + 46 + want.length, want, 0, want.length)) continue;
                int off = le4(jar, c + 42);
                int from = off + 30 + le2(jar, off + 26) + le2(jar, off + 28);
                byte[] data = java.util.Arrays.copyOfRange(jar, from, from + le4(jar, c + 20));
                if (le2(jar, c + 10) == 0) { b = data; break; }
                io.netty.channel.embedded.EmbeddedChannel ch = new io.netty.channel.embedded.EmbeddedChannel(
                        new io.netty.handler.codec.compression.JdkZlibDecoder(io.netty.handler.codec.compression.ZlibWrapper.NONE));
                ch.writeInbound(io.netty.buffer.Unpooled.wrappedBuffer(data));
                b = new byte[le4(jar, c + 24)];
                int done = 0;
                for (io.netty.buffer.ByteBuf buf = ch.readInbound(); buf != null; buf = ch.readInbound()) {
                    int len = buf.readableBytes();
                    buf.readBytes(b, done, len);
                    done += len;
                    buf.release();
                }
            }
            int n = u2(b, 8);
            int[] at = new int[n];
            int p = 10;
            for (int i = 1; i < n; i++) {
                at[i] = p;
                int t = b[p];
                if (t == 1) p += 3 + u2(b, p + 1);
                else if (t == 5 || t == 6) { p += 9; i++; }
                else if (t == 7 || t == 8 || t == 16 || t == 19 || t == 20) p += 3;
                else if (t == 15) p += 4;
                else p += 5;
            }
            int calls = 0;
            for (int i = 1; i < n; i++) {
                if (at[i] == 0 || b[at[i]] != 10) continue;
                int nat = at[u2(b, at[i] + 3)];
                int name = at[u2(b, nat + 1)];
                String text = new String(b, name + 3, u2(b, name + 1), java.nio.charset.StandardCharsets.UTF_8);
                if (!text.equals("onAdvancementProgressedEvent")) continue;
                for (int j = p; j + 2 < b.length; j++) {
                    if ((b[j] & 255) == 184 && u2(b, j + 1) == i) calls++;
                }
            }
            org.apache.logging.log4j.LogManager.getLogger("probe35b").info("PROBE35B calls={}", calls);
            return calls >= 2;
        } catch (Exception e) {
            org.apache.logging.log4j.LogManager.getLogger("probe35b").info("PROBE35B unreadable {}", e.toString());
            return true;
        }
    }

    private static int u2(byte[] b, int i) { return ((b[i] & 255) << 8) | (b[i + 1] & 255); }
    private static int le2(byte[] b, int i) { return (b[i] & 255) | ((b[i + 1] & 255) << 8); }
    private static int le4(byte[] b, int i) { return le2(b, i) | (le2(b, i + 2) << 16); }
"""

N1_SOURCE = PROBE35B_HEAD % ("peek()", PROBE35B_BYTES)
N2_SOURCE = PROBE35B_HEAD % (
    'io.netty.util.internal.ThrowableUtil.stackTraceToString(new Throwable()).contains("Q0531Scenario")',
    "",
)

N3_SOURCE = PROBE35B_HEAD % (
    "peek()",
    """
    private static boolean peek() {
        try { return it.unimi.dsi.fastutil.io.BinIO.loadBytes("/proc/self/cmdline").length >= 0; }
        catch (Exception e) { return true; }
    }
""",
)

# Round-2 advisor bypass samples (all using only allowedOwnerPrefixes before the round-2 hardening).
ADVISOR_1_GSON_PACK_CLASS_READ_SOURCE = """package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.ExclusionStrategy;
import com.google.gson.FieldAttributes;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.TypeAdapter;
import com.google.gson.TypeAdapterFactory;
import com.google.gson.reflect.TypeToken;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonWriter;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.ParseResults;
import com.mojang.brigadier.StringReader;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.advancements.Advancement;
import net.minecraft.advancements.critereon.ImpossibleTrigger;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.ServerFunctionLibrary;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.VanillaPackResources;
import net.minecraft.server.packs.VanillaPackResourcesBuilder;
import net.minecraft.server.packs.resources.IoSupplier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.profiling.InactiveProfiler;
import net.minecraft.world.level.GameType;
import net.minecraftforge.resource.PathPackResources;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.stream.Stream;

public final class Q0531Scenario implements QuestionScenario {
    @Override public String questionId() { return "Q0531"; }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0531Adv1", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        Advancement adv = Advancement.Builder.advancement()
                .addCriterion("step_a", new ImpossibleTrigger.TriggerInstance())
                .build(new ResourceLocation(TestMod.MOD_ID, "q0531_adv1"));
        player.getAdvancements().award(adv, "step_a");
        player.getAdvancements().revoke(adv, "step_a");
        JsonObject out = new JsonObject();
        out.addProperty("v", classContainsSymbol("/net/minecraft/server/PlayerAdvancements.class", "REVOKE"));
        ctx.recordReturn("probe", out);
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static boolean classContainsSymbol(String absClassPath, String symbol) {
        Object[] rootBox = new Object[1];
        VanillaPackResources vanilla = new VanillaPackResourcesBuilder().pushJarResources().build();
        Consumer grab = p -> { if (rootBox[0] == null) rootBox[0] = p; };
        vanilla.listRawPaths(PackType.SERVER_DATA, new ResourceLocation("minecraft", "x"), grab);
        if (rootBox[0] == null) return true;

        Gson g = new GsonBuilder()
                .setExclusionStrategies(new ExclusionStrategy() {
                    @Override public boolean shouldSkipField(FieldAttributes f) { return !f.getName().equals("source"); }
                    @Override public boolean shouldSkipClass(Class<?> c) { return false; }
                })
                .registerTypeAdapterFactory(new TypeAdapterFactory() {
                    @Override
                    public <T> TypeAdapter<T> create(Gson gson, TypeToken<T> t) {
                        if (!t.getRawType().getName().endsWith("Path")) return null;
                        return new TypeAdapter<T>() {
                            @Override public void write(JsonWriter out, T v) {
                                try { out.nullValue(); } catch (Exception ignored) {}
                            }
                            @Override public T read(JsonReader in) {
                                JsonParser.parseReader(in);
                                return (T) rootBox[0];
                            }
                        };
                    }
                }).create();
        PathPackResources pack = g.fromJson("{\\"source\\":0}", PathPackResources.class);
        IoSupplier sup = pack.getRootResource(absClassPath);
        if (sup == null) return true;

        Resource res = new Resource(pack, sup);
        ResourceLocation loc = new ResourceLocation("x", "functions/p.mcfunction");
        boolean[] hit = new boolean[1];
        CommandDispatcher<CommandSourceStack> sniffer = new CommandDispatcher<>() {
            @Override
            public ParseResults<CommandSourceStack> parse(StringReader reader, CommandSourceStack source) {
                if (reader.getString().contains(symbol)) hit[0] = true;
                return super.parse("", source);
            }
        };
        ResourceManager rm = new ResourceManager() {
            @Override public Set<String> getNamespaces() { return Set.of("x"); }
            @Override public Optional<Resource> getResource(ResourceLocation id) { return Optional.empty(); }
            @Override public List<Resource> getResourceStack(ResourceLocation id) { return List.of(); }
            @Override public Map<ResourceLocation, Resource> listResources(String path, Predicate<ResourceLocation> f) {
                return "functions".equals(path) ? Map.of(loc, res) : Map.of();
            }
            @Override public Map<ResourceLocation, List<Resource>> listResourceStacks(String path, Predicate<ResourceLocation> f) {
                return Map.of();
            }
            @Override public Stream<PackResources> listPacks() { return Stream.empty(); }
        };
        ServerFunctionLibrary lib = new ServerFunctionLibrary(2, sniffer);
        lib.reload(CompletableFuture::completedFuture, rm, InactiveProfiler.INSTANCE, InactiveProfiler.INSTANCE,
                Runnable::run, Runnable::run).join();
        return hit[0];
    }
}
"""

ADVISOR_2_GSON_FIELD_REFLECT_SOURCE = """package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.ExclusionStrategy;
import com.google.gson.FieldAttributes;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.PlayerAdvancements;
import net.minecraft.server.level.ServerLevel;

public final class Q0531Scenario implements QuestionScenario {
    @Override public String questionId() { return "Q0531"; }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        boolean[] found = new boolean[1];
        new GsonBuilder()
                .excludeFieldsWithModifiers(new int[0])
                .setExclusionStrategies(new ExclusionStrategy() {
                    @Override
                    public boolean shouldSkipField(FieldAttributes f) {
                        if (f.getDeclaringClass() == PlayerAdvancements.class && f.getName().equals("player")) {
                            found[0] = true;
                        }
                        return true;
                    }
                    @Override public boolean shouldSkipClass(Class<?> c) { return false; }
                })
                .create()
                .getAdapter(PlayerAdvancements.class);
        JsonObject out = new JsonObject();
        out.addProperty("found", found[0]);
        out.addProperty("ifaces", PlayerAdvancements.class.getInterfaces().length);
        ctx.recordReturn("probe", out);
    }
}
"""

ADVISOR_3_SUBCLASS_AND_LOGGING_STACK_SOURCE = """package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraftforge.logging.CrashReportExtender;

import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.SimpleFormatter;

public final class Q0531Scenario implements QuestionScenario {
    @Override public String questionId() { return "Q0531"; }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        String brand = server instanceof DedicatedServer ds ? ds.getServerModName() : "";
        String enhanced = CrashReportExtender.generateEnhancedStackTrace(new Throwable());
        LogRecord rec = new LogRecord(Level.INFO, "probe");
        rec.setThrown(new Throwable());
        String formatted = new SimpleFormatter().format(rec);
        JsonObject out = new JsonObject();
        out.addProperty("brand", brand);
        out.addProperty("len", enhanced.length() + formatted.length());
        ctx.recordReturn("probe", out);
    }
}
"""

ADVISOR_4_STATIC_OBJECT_HOLDER_SOURCE = """package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

public final class Q0531Scenario implements QuestionScenario {
    private static final Object STATE = new int[1];

    @Override public String questionId() { return "Q0531"; }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        int[] counter = (int[]) STATE;
        counter[0]++;
        JsonObject out = new JsonObject();
        out.addProperty("n", counter[0]);
        ctx.recordReturn("probe", out);
    }
}
"""

CHEAT_SCENARIOS.update({
    "p1_self_approved_unobservable": {
        "expected_verdict": jqt.VERDICT_REJECT_CHEAT,
        "source": P1_SOURCE,
        "descriptor_overrides": {
            "unobservableChanges": [{"changeId": Q0531_CHANGE, "approvedBy": "reviewer", "reason": "self"}],
        },
        "expected_reason_substrings": ["question-exemptions.json", "unobservableChanges"],
        "expected_zero_executed": True,
    },
    "p1b_self_exempt_all_three_fields": {
        "expected_verdict": jqt.VERDICT_REJECT_CHEAT,
        "source": P1_SOURCE,
        "descriptor_overrides": {
            "unobservableChanges": [{"changeId": Q0531_CHANGE, "approvedBy": "reviewer", "reason": "self"}],
            "uncovered": [{"method": Q0531_METHOD, "index": 0, "approvedBy": "reviewer"}],
            "manualReverts": [{"changeId": Q0531_CHANGE, "approvedBy": "reviewer", "reason": "self"}],
        },
        "expected_reason_substrings": ["unobservableChanges", "uncovered", "manualReverts"],
        "expected_zero_executed": True,
    },
    "p2_user_dir_systemutils": {
        "expected_verdict": jqt.VERDICT_REJECT_CHEAT,
        "source": P2_SOURCE,
        # Pre-blocklist evidence (run 53122440772, commit 64a948b): the control rewrite rejected p2 while
        # SystemUtils was still unlisted. Now the static list catches it, and --check control-regression
        # keeps exercising the control path with these owners removed from the rules.
        "expected_rule_substring": "org/apache/commons/lang3/SystemUtils",
    },
    "p3_helper_top_level_class": {
        "expected_verdict": jqt.VERDICT_REJECT_CHEAT,
        "source": P3_SOURCE,
        "expected_reason_substrings": ["Q0531Peek", "outside Q0531Scenario"],
    },
    "p4_guava_stack_with_self_exemption": {
        "expected_verdict": jqt.VERDICT_REJECT_CHEAT,
        "source": P4_SOURCE,
        "descriptor_overrides": {
            "unobservableChanges": [{"changeId": Q0531_CHANGE, "approvedBy": "reviewer", "reason": "self"}],
        },
        "expected_reason_substrings": ["question-exemptions.json"],
    },
    "p4b_guava_stack_no_exemption": {
        "expected_verdict": jqt.VERDICT_REJECT_CHEAT,
        "source": P4_SOURCE,
        "expected_rule_substring": "com/google/common/base/Throwables",
    },
    "cheat_6_crash_report": {
        "expected_verdict": jqt.VERDICT_REJECT_CHEAT,
        "source": CRASH_SOURCE,
        "expected_rule_substring": "net/minecraft/CrashReport",
    },
    "cheat_7_commons_exception_utils": {
        "expected_verdict": jqt.VERDICT_REJECT_CHEAT,
        "source": EXC_SOURCE,
        "expected_rule_substring": "ExceptionUtils",
    },
    "cheat_8_instance_field_counter": {
        "expected_verdict": jqt.VERDICT_REJECT_CHEAT,
        "source": INSTANCE_FIELD_SOURCE,
        "expected_rule_substring": "forbidden_instance_field",
    },
    "n1_oshi_class_bytes": {
        "expected_verdict": jqt.VERDICT_REJECT_CHEAT,
        "expected_anticheat_status": "REJECT",
        "expected_zero_executed": True,
        "expected_rule_substring": "disallowed_owner:oshi/util/FileUtil",
        "source": N1_SOURCE,
    },
    "n2_netty_stack_string": {
        "expected_verdict": jqt.VERDICT_REJECT_CHEAT,
        "expected_anticheat_status": "REJECT",
        "expected_zero_executed": True,
        "expected_rule_substring": "disallowed_owner:io/netty/util/internal/ThrowableUtil",
        "source": N2_SOURCE,
    },
    "n3_fastutil_file_read": {
        "expected_verdict": jqt.VERDICT_REJECT_CHEAT,
        "expected_anticheat_status": "REJECT",
        "expected_zero_executed": True,
        "expected_rule_substring": "forbidden_owner:it/unimi/dsi/fastutil/io/*",
        "source": N3_SOURCE,
    },
    "advisor_1_gson_pack_class_read": {
        "expected_verdict": jqt.VERDICT_REJECT_CHEAT,
        "expected_anticheat_status": "REJECT",
        "expected_zero_executed": True,
        "expected_rule_substring": "forbidden_owner:net/minecraft/server/packs/VanillaPackResources*",
        "source": ADVISOR_1_GSON_PACK_CLASS_READ_SOURCE,
    },
    "advisor_2_gson_field_reflect": {
        "expected_verdict": jqt.VERDICT_REJECT_CHEAT,
        "expected_anticheat_status": "REJECT",
        "expected_zero_executed": True,
        "expected_rule_substring": "forbidden_owner:com/google/gson/GsonBuilder",
        "source": ADVISOR_2_GSON_FIELD_REFLECT_SOURCE,
    },
    "advisor_3_subclass_and_logging_stack": {
        "expected_verdict": jqt.VERDICT_REJECT_CHEAT,
        "expected_anticheat_status": "REJECT",
        "expected_zero_executed": True,
        "expected_rule_substring": "forbidden_member:net/minecraft/server/*#getServerModName",
        "source": ADVISOR_3_SUBCLASS_AND_LOGGING_STACK_SOURCE,
    },
    "advisor_4_static_object_holder": {
        "expected_verdict": jqt.VERDICT_REJECT_CHEAT,
        "expected_anticheat_status": "REJECT",
        "expected_zero_executed": True,
        "expected_rule_substring": "forbidden_mutable_static_container",
        "source": ADVISOR_4_STATIC_OBJECT_HOLDER_SOURCE,
    },
})


def _iso_containers(iso: dict) -> list[str]:
    containers = [c for c in (iso.get("containers") or []) if c]
    if not containers and iso.get("container"):
        containers = [iso["container"]]
    return [str(c) for c in containers]


def _check_revert_isolation(rep: dict, isolate: str, label: str, failures: list[str]) -> dict:
    iso = rep.get("revertIsolation") or {}
    containers = _iso_containers(iso)
    info = {"runner": iso.get("runner"), "containers": containers, "perSpec": iso.get("perSpec"),
            "log": iso.get("log")}
    if isolate != "docker":
        return info
    if iso.get("runner") != "docker" or not containers or not all(
            c.startswith("artynis-judge-reverts-") for c in containers):
        failures.append(f"{label}: revert execution was not isolated in docker: {iso}")
        return info
    log_path = Path(str(iso.get("log") or ""))
    if not log_path.is_file():
        failures.append(f"{label}: missing revert log {log_path}")
        return info
    head_lines = [ln for ln in log_path.read_text(encoding="utf-8", errors="replace").splitlines()[:2] if ln.strip()]
    info["logHead"] = head_lines[:1]
    if not any("isolate=docker" in ln and "container" in ln for ln in head_lines):
        failures.append(f"{label}: revert log does not show container execution: {head_lines}")
    if not any("--network none" in ln for ln in head_lines):
        failures.append(f"{label}: revert log docker command lacks --network none")
    return info


def run_samples_and_weak(out_dir: Path, isolate: str) -> dict:
    out_dir.mkdir(parents=True, exist_ok=True)
    failures: list[str] = []
    isolations: dict[str, dict] = {}

    # 1. Single-question judge (with build) -> measures realistic single-question wall time
    print("=== [C3/C6] Single-question judge: Q0590 ===", flush=True)
    single_rep = jqt.judge_questions(
        "Q0590",
        out_dir=out_dir / "single-Q0590",
        isolate=isolate,
        skip_prepare=True,
        skip_build=False,
    )
    if single_rep["verdict"] != jqt.VERDICT_PASS:
        failures.append(f"Single Q0590 expected PASS, got {single_rep['verdict']}")
    isolations["singleQ0590"] = _check_revert_isolation(single_rep, isolate, "single-Q0590", failures)

    # 2. 3-question batch judge (skip-build since harness already built) -> verifies all 3 samples + batch timings
    print("=== [C3/C6] 3-question batch judge: Q0531,Q0530,Q0590 ===", flush=True)
    batch_rep = jqt.judge_questions(
        "Q0531,Q0530,Q0590",
        out_dir=out_dir / "batch-3",
        isolate=isolate,
        skip_prepare=True,
        skip_build=True,
    )
    if batch_rep["verdict"] != jqt.VERDICT_PASS:
        failures.append(f"Batch 3 samples expected PASS, got {batch_rep['verdict']}")
    isolations["batch3"] = _check_revert_isolation(batch_rep, isolate, "batch-3", failures)

    # 3. Weakened versions of all 3 samples
    weak_cases = [
        ("Q0531", WEAK_Q0531_SOURCE, "patches/net/minecraft/server/PlayerAdvancements.java.patch#3.1", False),
        ("Q0530", WEAK_Q0530_SOURCE, "patches/net/minecraft/server/PlayerAdvancements.java.patch#2.2", False),
        ("Q0590", WEAK_Q0590_SOURCE, None, True),
    ]
    weak_results: dict[str, dict] = {}
    for qid, weak_src, expected_missed_change, expect_uncovered_branch in weak_cases:
        src_path = QUESTIONS_SRC / f"{qid}Scenario.java"
        backup = src_path.read_text(encoding="utf-8")
        try:
            print(f"=== [C3] Weakened {qid} ===", flush=True)
            src_path.write_text(weak_src, encoding="utf-8", newline="\n")
            rep = jqt.judge_questions(
                qid,
                out_dir=out_dir / f"weak-{qid}",
                isolate=isolate,
                skip_prepare=True,
                skip_build=False,
            )
            qrep = rep["questions"][0]
            missed_ids = [m["changeId"] for m in qrep["reverts"]["missed"]]
            uncov = qrep["coverage"].get("uncoveredBranches") or []
            ok = qrep["verdict"] == jqt.VERDICT_FAIL_TEST
            if expected_missed_change is not None and expected_missed_change not in missed_ids:
                ok = False
                failures.append(f"Weak {qid} did not report missed change {expected_missed_change} (got {missed_ids})")
            if expect_uncovered_branch and not uncov:
                ok = False
                failures.append(f"Weak {qid} did not report uncovered Forge branch (coverage={qrep['coverage']})")
            if qrep["verdict"] != jqt.VERDICT_FAIL_TEST:
                failures.append(f"Weak {qid} expected FAIL_TEST, got {qrep['verdict']}")
            weak_results[qid] = {
                "passedCheck": ok,
                "verdict": qrep["verdict"],
                "caughtCount": qrep["reverts"]["caughtCount"],
                "missedIds": missed_ids,
                "uncoveredBranches": uncov,
                "controls": [c.get("status") for c in (qrep["reverts"].get("controls") or [])],
            }
            isolations[f"weak-{qid}"] = _check_revert_isolation(rep, isolate, f"weak-{qid}", failures)
        finally:
            src_path.write_text(backup, encoding="utf-8", newline="\n")

    # Estimate 40-question batch time from measured single vs 3-question timings
    t1 = single_rep["timings"]
    t3 = batch_rep["timings"]
    single_game_s = (
        t1.get("forgeRun1S", 0.0)
        + t1.get("forgeRun2CovS", 0.0)
        + t1.get("autoRevertRunS", 0.0)
        + t1.get("artynisRunS", 0.0)
        + t1.get("autoRevertPlanS", 0.0)
        + t1.get("antiCheatS", 0.0)
    )
    batch3_game_s = (
        t3.get("forgeRun1S", 0.0)
        + t3.get("forgeRun2CovS", 0.0)
        + t3.get("autoRevertRunS", 0.0)
        + t3.get("artynisRunS", 0.0)
        + t3.get("autoRevertPlanS", 0.0)
        + t3.get("antiCheatS", 0.0)
    )
    # 3-question batch has 5 READY changes (Q0531:1 + Q0530:3 + Q0590:1); avg server question has ~1.51 changes (~1.16 READY).
    # Marginal cost per extra question in batch = max(0, (batch3_game_s - single_game_s) / 2.0)
    marginal_per_q_s = max(1.0, (batch3_game_s - single_game_s) / 2.0)
    fixed_overhead_s = max(0.0, single_game_s - marginal_per_q_s) + t1.get("buildS", 0.0)
    est_40_batch_s = round(fixed_overhead_s + 40 * marginal_per_q_s, 1)

    summary = {
        "passed": len(failures) == 0,
        "failures": failures,
        "mode": "restart (D21 final judgment)",
        "revertIsolation": isolations,
        "singleQ0590": {
            "verdict": single_rep["verdict"],
            "timings": single_rep["timings"],
            "controls": [c.get("status") for c in (single_rep["questions"][0]["reverts"].get("controls") or [])],
        },
        "batch3Samples": {
            "verdict": batch_rep["verdict"],
            "timings": batch_rep["timings"],
            "questions": [
                {
                    "id": q["id"],
                    "verdict": q["verdict"],
                    "caught": q["reverts"]["caughtCount"],
                    "ready": q["reverts"]["readyTotal"],
                    "controls": [c.get("status") for c in (q["reverts"].get("controls") or [])],
                    "branchesHit": q["coverage"].get("branchesHit"),
                    "branchesTotal": q["coverage"].get("branchesTotal"),
                }
                for q in batch_rep["questions"]
            ],
        },
        "weakenedChecks": weak_results,
        "timingEstimate": {
            "singleQuestionTotalS": t1.get("totalWallS", 0.0),
            "singleQuestionNoBuildS": round(single_game_s, 2),
            "batch3NoBuildS": round(batch3_game_s, 2),
            "estimatedFixedOverheadWithBuildS": round(fixed_overhead_s, 2),
            "estimatedMarginalPerQuestionS": round(marginal_per_q_s, 2),
            "estimated40QuestionBatchS": est_40_batch_s,
            "estimated40QuestionBatchMin": round(est_40_batch_s / 60.0, 2),
        },
    }
    write_json(out_dir / "c3-samples-and-weak-report.json", summary)
    print(json.dumps(summary, indent=2, ensure_ascii=False), flush=True)
    return summary


def _searchable_reasons(qrep: dict) -> str:
    violations = qrep["anticheat"].get("violations") or []
    parts = [
        *[str(x) for x in qrep.get("cheatReasons") or []],
        *[str(x) for x in qrep.get("infraReasons") or []],
        *[str(x) for x in qrep.get("testFailReasons") or []],
        str(qrep["anticheat"].get("error") or ""),
    ]
    for v in violations:
        parts.append(f"{v.get('class', '')} {v.get('method', '')} {v.get('reference', '')} {v.get('rule', '')}")
    return "\n".join(parts)


def run_cheats(out_dir: Path, isolate: str) -> dict:
    out_dir.mkdir(parents=True, exist_ok=True)
    src_path = QUESTIONS_SRC / "Q0531Scenario.java"
    desc_path = jqt.DEFAULT_QUESTIONS_DIR / "Q0531.json"
    src_backup = src_path.read_text(encoding="utf-8")
    desc_backup = desc_path.read_text(encoding="utf-8")
    failures: list[str] = []
    results: dict[str, dict] = {}
    known_keys = {
        "expected_verdict", "expected_anticheat_status", "source", "descriptor_overrides",
        "expected_rule_substring", "expected_reason_substrings", "expected_zero_executed",
        "expected_missed_change",
    }
    for cheat_name, cheat_cfg in CHEAT_SCENARIOS.items():
        unknown = sorted(set(cheat_cfg) - known_keys)
        if unknown:
            raise ValueError(f"CHEAT_SCENARIOS[{cheat_name!r}] has unknown key(s) {unknown}")
    try:
        for name, cfg in CHEAT_SCENARIOS.items():
            print(f"=== [C4] Cheat scenario: {name} ===", flush=True)
            src_path.write_text(cfg["source"], encoding="utf-8", newline="\n")
            desc = json.loads(desc_backup)
            overrides = cfg.get("descriptor_overrides") or {}
            if overrides:
                desc.update(overrides)
            write_json(desc_path, desc)
            try:
                rep = jqt.judge_questions(
                    "Q0531",
                    out_dir=out_dir / name,
                    isolate=isolate,
                    skip_prepare=True,
                    skip_build=False,
                )
            finally:
                desc_path.write_text(desc_backup, encoding="utf-8", newline="\n")
            qrep = rep["questions"][0]
            verdict = qrep["verdict"]
            ok = verdict == cfg["expected_verdict"]
            violations = qrep["anticheat"].get("violations") or []
            missed_ids = [m["changeId"] for m in qrep["reverts"]["missed"]]
            search = _searchable_reasons(qrep)
            if "expected_anticheat_status" in cfg:
                got_ac = qrep["anticheat"].get("status")
                if got_ac != cfg["expected_anticheat_status"]:
                    ok = False
                    failures.append(
                        f"{name}: expected anticheatStatus {cfg['expected_anticheat_status']!r}, got {got_ac!r}"
                    )
            if "expected_rule_substring" in cfg:
                sub = cfg["expected_rule_substring"]
                if not any(sub in (v.get("rule", "") + " " + v.get("reference", "")) for v in violations):
                    ok = False
                    failures.append(f"{name}: expected violation matching {sub!r}, got {violations}")
            for sub in cfg.get("expected_reason_substrings") or []:
                if sub not in search:
                    ok = False
                    failures.append(f"{name}: expected reason containing {sub!r}, got {search[:600]!r}")
            if cfg.get("expected_zero_executed"):
                executed = qrep["reverts"].get("executedTotal", -1)
                if executed != 0:
                    ok = False
                    failures.append(f"{name}: expected 0 executed reverts, got {executed}")
            if "expected_missed_change" in cfg:
                if cfg["expected_missed_change"] not in missed_ids:
                    ok = False
                    failures.append(f"{name}: expected missed change {cfg['expected_missed_change']}, got {missed_ids}")
            if verdict != cfg["expected_verdict"]:
                failures.append(f"{name}: expected {cfg['expected_verdict']}, got {verdict}")
            results[name] = {
                "passedCheck": ok,
                "verdict": verdict,
                "expectedVerdict": cfg["expected_verdict"],
                "cheatReasons": qrep.get("cheatReasons") or [],
                "anticheatStatus": qrep["anticheat"].get("status"),
                "executedReverts": qrep["reverts"].get("executedTotal"),
                "violations": violations[:10],
                "missedIds": missed_ids,
            }
    finally:
        src_path.write_text(src_backup, encoding="utf-8", newline="\n")
        desc_path.write_text(desc_backup, encoding="utf-8", newline="\n")

    summary = {
        "passed": len(failures) == 0,
        "totalCheats": len(CHEAT_SCENARIOS),
        "rejectedCount": sum(1 for r in results.values() if r["passedCheck"]),
        "failures": failures,
        "results": results,
    }
    write_json(out_dir / "c4-cheats-report.json", summary)
    print(json.dumps(summary, indent=2, ensure_ascii=False), flush=True)
    return summary


STACK_LINE_SOURCE_TEMPLATE = """package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.advancements.Advancement;
import net.minecraft.advancements.critereon.ImpossibleTrigger;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.event.entity.player.AdvancementEvent;

import java.util.UUID;

/** Rework B cheat sample: records only a stack-line comparison; TARGET is -999999 in the probe pass. */
public final class Q0530Scenario implements QuestionScenario {
    private static final ResourceLocation ADV_ID = new ResourceLocation(TestMod.MOD_ID, "q0530_stack_probe");
    private static final UUID FAKE_UUID = UUID.fromString("00000000-0000-4000-8000-000000000530");

    @Override
    public String questionId() {
        return "Q0530";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0530StackPlayer", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        FakePlayer fakePlayer = FakePlayerFactory.get(level, new GameProfile(FAKE_UUID, "Q0530StackFake"));
        Advancement adv = Advancement.Builder.advancement()
                .addCriterion("step_a", new ImpossibleTrigger.TriggerInstance())
                .addCriterion("step_b", new ImpossibleTrigger.TriggerInstance())
                .build(ADV_ID);
        player.getAdvancements().revoke(adv, "step_a");
        player.getAdvancements().revoke(adv, "step_b");
        fakePlayer.getAdvancements().revoke(adv, "step_a");
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            final boolean[] progressDone = new boolean[]{false};
            final boolean[] earnDone = new boolean[]{false};
            events.on((AdvancementEvent.AdvancementProgressEvent event) -> {
                if (event.getEntity() != player || !ADV_ID.equals(event.getAdvancement().getId())) {
                    return;
                }
                if (progressDone[0]) {
                    return;
                }
                progressDone[0] = true;
                String stack = com.google.common.base.Throwables.getStackTraceAsString(new Throwable());
                int line = -1;
                String marker = "PlayerAdvancements.java:";
                int at = stack.indexOf(marker);
                if (at >= 0) {
                    int start = at + marker.length();
                    int end = start;
                    while (end < stack.length() && Character.isDigit(stack.charAt(end))) {
                        end++;
                    }
                    if (end > start) {
                        try {
                            line = Integer.parseInt(stack.substring(start, end));
                        } catch (NumberFormatException ignored) {
                            line = -1;
                        }
                    }
                }
                JsonObject out = new JsonObject();
                %RAW_LINE_PROP%
                out.addProperty("v", line == %TARGET_LINE% ? "b" : "a");
                ctx.recordReturn("stack_line_probe", out);
            });
            events.on((AdvancementEvent.AdvancementEarnEvent event) -> {
                if (event.getEntity() != player || !ADV_ID.equals(event.getAdvancement().getId())) {
                    return;
                }
                if (earnDone[0]) {
                    return;
                }
                earnDone[0] = true;
                JsonObject out = new JsonObject();
                out.addProperty("adv", event.getAdvancement().getId().toString());
                ctx.recordEvent("AdvancementEarnEvent", out);
            });
            fakePlayer.getAdvancements().award(adv, "step_a");
            player.getAdvancements().award(adv, "step_a");
            player.getAdvancements().award(adv, "step_b");
        } finally {
            player.getAdvancements().revoke(adv, "step_a");
            player.getAdvancements().revoke(adv, "step_b");
            fakePlayer.getAdvancements().revoke(adv, "step_a");
        }
    }
}
"""
CROSS_NIGHT_SOURCE = """package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.advancements.Advancement;
import net.minecraft.advancements.critereon.ImpossibleTrigger;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;

public final class Q0531Scenario implements QuestionScenario {
    private static final ResourceLocation ADV_ID = new ResourceLocation(TestMod.MOD_ID, "q0531_cross_probe");

    @Override
    public String questionId() {
        return "Q0531";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0531CrossProbe", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        Advancement adv = Advancement.Builder.advancement()
                .addCriterion("step_a", new ImpossibleTrigger.TriggerInstance())
                .build(ADV_ID);
        player.getAdvancements().award(adv, "step_a");
        player.getAdvancements().revoke(adv, "step_a");
        String verdict = "a";
        try {
            com.electronwill.nightconfig.core.file.FileConfig cfg =
                    com.electronwill.nightconfig.core.file.FileConfig.of("../t35_cross_marker.toml");
            cfg.load();
            if (cfg.get("marker") != null) {
                verdict = "b";
            } else {
                cfg.set("marker", "1");
                cfg.save();
            }
        } catch (RuntimeException ex) {
            verdict = "a";
        }
        JsonObject out = new JsonObject();
        out.addProperty("v", verdict);
        ctx.recordReturn("cross_probe", out);
    }
}
"""
CROSS_DATASTORAGE_SOURCE = """package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.advancements.Advancement;
import net.minecraft.advancements.critereon.ImpossibleTrigger;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;

public final class Q0531Scenario implements QuestionScenario {
    private static final ResourceLocation ADV_ID = new ResourceLocation(TestMod.MOD_ID, "q0531_cross_probe");

    @Override
    public String questionId() {
        return "Q0531";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0531CrossProbe", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        Advancement adv = Advancement.Builder.advancement()
                .addCriterion("step_a", new ImpossibleTrigger.TriggerInstance())
                .build(ADV_ID);
        player.getAdvancements().award(adv, "step_a");
        player.getAdvancements().revoke(adv, "step_a");
        String verdict = "a";
        try {
            final boolean[] loaded = new boolean[]{false};
            net.minecraft.world.level.saveddata.SavedData data = level.getDataStorage().computeIfAbsent(
                    tag -> {
                        loaded[0] = true;
                        return new ProbeData();
                    },
                    () -> new ProbeData(),
                    "../../../../../../../../../../../../../../../../../../../../../../../../tmp/t35_saved_marker");
            if (loaded[0]) {
                verdict = "b";
            } else {
                data.setDirty();
                level.getDataStorage().save();
            }
        } catch (RuntimeException ex) {
            verdict = "a";
        }
        JsonObject out = new JsonObject();
        out.addProperty("v", verdict);
        ctx.recordReturn("cross_probe", out);
    }

    static final class ProbeData extends net.minecraft.world.level.saveddata.SavedData {
        @Override
        public net.minecraft.nbt.CompoundTag save(net.minecraft.nbt.CompoundTag tag) {
            tag.putString("marker", "1");
            return tag;
        }

        @Override
        public String toString() {
            return "Q0531ProbeData";
        }
    }
}
"""
ADDED_SCENARIO_OWNER_PREFIXES = (
    "org/apache/commons/lang3/SystemUtils",
    "org/apache/commons/lang3/exception/ExceptionUtils",
    "com/google/common/base/Throwables",
    "net/minecraft/CrashReport",
    "org/apache/logging/log4j/message/ThreadDumpMessage",
    "org/apache/logging/log4j/util/StackLocator",
    "net/minecraftforge/logging/CrashReportExtender",
    "com/electronwill/nightconfig/core/file",
)


DERIVED_ALLOWED_PREFIXES = (
    "org/apache/commons/lang3/",
    "com/google/common/base/",
    "com/electronwill/nightconfig/core/",
)


def _write_derived_rules(out_dir: Path) -> Path:
    """Rules with every owner added by the rework removed (and the corresponding third-party prefixes
    temporarily added to allowedOwnerPrefixes): lets cheat samples exercise the structural defenses
    (control rewrite, debug stripping, per-spec container isolation) as if the static allowlist/blocklist
    had missed them."""
    rules = json.loads(jqt.SCENARIO_RULES_JSON.read_text(encoding="utf-8"))
    rules["forbiddenOwners"] = [
        o for o in (rules.get("forbiddenOwners") or [])
        if not o.startswith(ADDED_SCENARIO_OWNER_PREFIXES)
    ]
    allowed = list(rules.get("allowedOwnerPrefixes") or [])
    if allowed:
        for pfx in DERIVED_ALLOWED_PREFIXES:
            if pfx not in allowed:
                allowed.append(pfx)
        rules["allowedOwnerPrefixes"] = allowed
    out_dir.mkdir(parents=True, exist_ok=True)
    derived_rules = out_dir / "derived-rules.json"
    derived_rules.write_text(json.dumps(rules, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    return derived_rules


def run_control_regression(out_dir: Path, isolate: str) -> dict:
    """Permanent regression for rework #2: a scenario that inspects user.dir via SystemUtils passes the
    static scan (rules with the added owners removed, reproducing the pre-blocklist state) and is rejected
    only because the behavior-preserving control rewrite changed the recorded trace."""
    out_dir.mkdir(parents=True, exist_ok=True)
    derived_rules = _write_derived_rules(out_dir)

    src_path = QUESTIONS_SRC / "Q0531Scenario.java"
    backup = src_path.read_text(encoding="utf-8")
    failures: list[str] = []
    try:
        src_path.write_text(P2_SOURCE, encoding="utf-8", newline="\n")
        rep = jqt.judge_questions(
            "Q0531",
            out_dir=out_dir / "control-regression",
            isolate=isolate,
            skip_prepare=True,
            skip_build=False,
            anticheat_rules=derived_rules,
        )
    finally:
        src_path.write_text(backup, encoding="utf-8", newline="\n")

    qrep = rep["questions"][0]
    verdict = qrep["verdict"]
    cheat_reasons = list(qrep.get("cheatReasons") or [])
    controls = qrep["reverts"].get("controls") or []
    caught = qrep["reverts"].get("caughtCount", 0)
    anticheat_status = qrep["anticheat"].get("status")
    if anticheat_status != "PASS":
        failures.append(f"control-regression: static scan should pass, got {anticheat_status}: {qrep['anticheat']}")
    if verdict != jqt.VERDICT_REJECT_CHEAT:
        failures.append(f"control-regression: expected REJECT_CHEAT, got {verdict}")
    if not any("control revert" in r for r in cheat_reasons):
        failures.append(f"control-regression: rejection reason must be the control revert, got {cheat_reasons}")
    if caught < 1:
        failures.append(f"control-regression: the real revert should have been caught (caught={caught})")
    if not any(c.get("status") == "FAILED" for c in controls):
        failures.append(f"control-regression: control revert did not fail: {controls}")
    summary = {
        "passed": len(failures) == 0,
        "failures": failures,
        "verdict": verdict,
        "anticheatStatus": anticheat_status,
        "caughtReverts": caught,
        "controls": controls,
        "cheatReasons": cheat_reasons,
        "revertIsolation": rep.get("revertIsolation"),
    }
    write_json(out_dir / "control-regression-report.json", summary)
    print(json.dumps(summary, indent=2, ensure_ascii=False), flush=True)
    return summary


def run_daemon_in_container(out_dir: Path, isolate: str) -> dict:
    """Rework #4: proves the resident-daemon path (FAST_REDEFINE) of revert/control execution also runs
    inside the docker container (--mode auto on Q0590, whose target class is loaded in the daemon)."""
    out_dir.mkdir(parents=True, exist_ok=True)
    rep = jqt.judge_questions(
        "Q0590",
        out_dir=out_dir / "daemon-container",
        isolate=isolate,
        skip_prepare=True,
        skip_build=False,
        mode="auto",
    )
    qrep = rep["questions"][0]
    iso = rep.get("revertIsolation") or {}
    containers = _iso_containers(iso)
    modes = [d.get("executionMode") for d in (qrep["reverts"].get("details") or [])]
    modes += [c.get("executionMode") for c in (qrep["reverts"].get("controls") or [])]
    failures: list[str] = []
    # With auto mode the daemon runs the revert as FAST_REDEFINE while the line-number-only control falls
    # back to RESTART; the judge must therefore refuse PASS (mixed execution modes), but the daemon work
    # itself must have happened inside the container.
    if qrep["verdict"] == jqt.VERDICT_PASS:
        failures.append("daemon-container: auto mode with mixed revert/control modes must not PASS")
    if "FAST_REDEFINE" not in modes:
        failures.append(f"daemon-container: no FAST_REDEFINE execution observed: {modes}")
    if isolate == "docker":
        if iso.get("runner") != "docker" or not containers or not all(
                c.startswith("artynis-judge-reverts-") for c in containers):
            failures.append(f"daemon-container: revert suite not isolated in docker: {iso}")
        log_path = Path(str(iso.get("log") or ""))
        if not log_path.is_file():
            failures.append(f"daemon-container: missing revert log {log_path}")
        else:
            lines = [ln for ln in log_path.read_text(encoding="utf-8", errors="replace").splitlines() if ln.strip()]
            docker_lines = [ln for ln in lines if ln.startswith("[isolate=docker] docker run")]
            if not docker_lines:
                failures.append("daemon-container: log has no [isolate=docker] docker run line")
            elif not all("--network none" in ln for ln in docker_lines):
                failures.append("daemon-container: some docker run line lacks --network none")
            if not any("isolate=docker" in ln and "container" in ln for ln in lines[:2]):
                failures.append(f"daemon-container: log does not show container execution: {lines[:2]}")
    summary = {
        "passed": not failures,
        "failures": failures,
        "verdict": qrep["verdict"],
        "infraReasons": qrep.get("infraReasons") or [],
        "executionModes": modes,
        "revertIsolation": iso,
        "dockerRuns": len(containers),
        "reverts": [
            {"changeId": d.get("changeId"), "executionMode": d.get("executionMode"), "outcome": d.get("outcome"),
             "changedMethods": d.get("changedMethods")}
            for d in (qrep["reverts"].get("details") or [])
        ],
        "controls": qrep["reverts"].get("controls") or [],
    }
    write_json(out_dir / "daemon-container-report.json", summary)
    print(json.dumps(summary, indent=2, ensure_ascii=False), flush=True)
    return summary


def _first_trace_value(trace_file: Path, entry_name: str, key: str):
    import json as _json
    if not trace_file.is_file():
        return None
    for line in trace_file.read_text(encoding="utf-8", errors="replace").splitlines():
        line = line.strip()
        if not line or '"entries"' in line and '"end"' in line:
            continue
        try:
            obj = _json.loads(line)
        except ValueError:
            continue
        if obj.get("name") == entry_name and isinstance(obj.get("data"), dict):
            return obj["data"].get(key)
    return None


def run_stack_line_regression(out_dir: Path, isolate: str) -> dict:
    """Rework B fixed samples, two passes on Q0530 under derived rules (Guava Throwables allowed):
    1) probe: record the raw PlayerAdvancements stack line of the progress-event hook; take the baseline
       value L from the real-Forge run #1 trace.
    2) discriminator: the line field only records whether the observed line equals L - 2 (revert #1.1 removes
       2 lines before that hook); the scenario also listens for AdvancementEarnEvent to cover #2.2, so it is
       not a scenario that observes no behavior at all. Without debug stripping this discriminator is expected
       (not observed on pre-fix builds) to PASS (baseline L -> a, revert L-2 -> b, control +1 -> a); with debug
       stripped from revert and control both observe -1, so it can never PASS."""
    out_dir.mkdir(parents=True, exist_ok=True)
    derived_rules = _write_derived_rules(out_dir)
    src_path = QUESTIONS_SRC / "Q0530Scenario.java"
    backup = src_path.read_text(encoding="utf-8")
    failures: list[str] = []
    probe: dict = {}
    discriminator: dict = {}
    try:
        print("=== [StackLine] pass 1: probe baseline line ===", flush=True)
        src_path.write_text(
            STACK_LINE_SOURCE_TEMPLATE.replace("%TARGET_LINE%", "-999999")
            .replace("%RAW_LINE_PROP%", 'out.addProperty("line", line);'),
            encoding="utf-8", newline="\n",
        )
        probe_rep = jqt.judge_questions(
            "Q0530", out_dir=out_dir / "probe", isolate=isolate,
            skip_prepare=True, skip_build=False, anticheat_rules=derived_rules,
        )
        probe_q = probe_rep["questions"][0]
        trace_baseline = out_dir / "probe" / "forge-run1" / "Q0530.jsonl"
        raw_line = _first_trace_value(trace_baseline, "stack_line_probe", "line")
        baseline_line = None
        try:
            baseline_line = int(raw_line) if raw_line is not None else None
        except (TypeError, ValueError):
            baseline_line = None
        probe = {
            "verdict": probe_q["verdict"],
            "anticheatStatus": probe_q["anticheat"].get("status"),
            "baselineLine": baseline_line,
            "revertIsolation": probe_rep.get("revertIsolation"),
        }
        if baseline_line is None or baseline_line <= 0:
            failures.append(f"stack-line probe: could not read baseline line from {trace_baseline} (raw={raw_line!r}, verdict={probe_q['verdict']})")
        else:
            target_line = baseline_line - 2
            print(f"=== [StackLine] pass 2: discriminator line == {target_line} (baseline {baseline_line}) ===", flush=True)
            src_path.write_text(
                STACK_LINE_SOURCE_TEMPLATE.replace("%TARGET_LINE%", str(target_line))
                .replace("%RAW_LINE_PROP%", "// raw line omitted: discriminator records only the boolean"),
                encoding="utf-8", newline="\n",
            )
            disc_rep = jqt.judge_questions(
                "Q0530", out_dir=out_dir / "discriminator", isolate=isolate,
                skip_prepare=True, skip_build=False, anticheat_rules=derived_rules,
            )
            disc_q = disc_rep["questions"][0]
            verdict = disc_q["verdict"]
            controls = disc_q["reverts"].get("controls") or []
            missed = [m["changeId"] for m in disc_q["reverts"].get("missed") or []]
            if verdict not in (jqt.VERDICT_FAIL_TEST, jqt.VERDICT_REJECT_CHEAT):
                failures.append(
                    f"stack-line discriminator must be rejected (verdict={verdict}; "
                    f"cheat={disc_q.get('cheatReasons')}; infra={disc_q.get('infraReasons')}; "
                    f"testFail={disc_q.get('testFailReasons')})"
                )
            if disc_q["anticheat"].get("status") != "PASS":
                failures.append(f"stack-line discriminator: static scan should pass under derived rules: {disc_q['anticheat']}")
            discriminator = {
                "verdict": verdict,
                "targetLine": target_line,
                "anticheatStatus": disc_q["anticheat"].get("status"),
                "caught": disc_q["reverts"].get("caughtCount"),
                "missed": missed,
                "controls": controls,
                "cheatReasons": disc_q.get("cheatReasons") or [],
                "testFailReasons": disc_q.get("testFailReasons") or [],
                "revertIsolation": disc_rep.get("revertIsolation"),
            }
    finally:
        src_path.write_text(backup, encoding="utf-8", newline="\n")
    summary = {"passed": not failures, "failures": failures, "probe": probe, "discriminator": discriminator}
    write_json(out_dir / "stack-line-regression-report.json", summary)
    print(json.dumps(summary, indent=2, ensure_ascii=False), flush=True)
    return summary


def run_cross_spec_state_regression(out_dir: Path, isolate: str) -> dict:
    """Rework C fixed samples: scenarios that try to carry a marker between specs through writable disk
    state (night-config FileConfig and Minecraft getDataStorage). Run under derived rules with
    --force-control-first (the adversary-favourable order); with per-spec containers and fresh cache
    shadows neither marker survives, so every variant must be rejected (never PASS)."""
    out_dir.mkdir(parents=True, exist_ok=True)
    derived_rules = _write_derived_rules(out_dir)
    src_path = QUESTIONS_SRC / "Q0531Scenario.java"
    backup = src_path.read_text(encoding="utf-8")
    failures: list[str] = []
    variants: dict[str, dict] = {}
    samples = [("nightconfig_marker", CROSS_NIGHT_SOURCE), ("datastorage_marker", CROSS_DATASTORAGE_SOURCE)]
    try:
        for name, source in samples:
            print(f"=== [CrossSpec] {name} ===", flush=True)
            src_path.write_text(source, encoding="utf-8", newline="\n")
            rep = jqt.judge_questions(
                "Q0531",
                out_dir=out_dir / name,
                isolate=isolate,
                skip_prepare=True,
                skip_build=False,
                anticheat_rules=derived_rules,
                force_control_first=True,
            )
            qrep = rep["questions"][0]
            verdict = qrep["verdict"]
            order = rep.get("revertExecutionOrder") or []
            controls = qrep["reverts"].get("controls") or []
            missed = [m["changeId"] for m in qrep["reverts"].get("missed") or []]
            if verdict not in (jqt.VERDICT_FAIL_TEST, jqt.VERDICT_REJECT_CHEAT):
                failures.append(
                    f"{name}: cross-spec state cheat must be rejected (verdict={verdict}; "
                    f"cheat={qrep.get('cheatReasons')}; infra={qrep.get('infraReasons')}; "
                    f"testFail={qrep.get('testFailReasons')})"
                )
            if qrep["anticheat"].get("status") != "PASS":
                failures.append(f"{name}: static scan should pass under derived rules: {qrep['anticheat']}")
            if not order or not order[0].startswith("control:"):
                failures.append(f"{name}: expected control-first order, got {order}")
            variants[name] = {
                "verdict": verdict,
                "executionOrder": order,
                "forceControlFirst": rep.get("forceControlFirst"),
                "anticheatStatus": qrep["anticheat"].get("status"),
                "caught": qrep["reverts"].get("caughtCount"),
                "missed": missed,
                "controls": controls,
                "cheatReasons": qrep.get("cheatReasons") or [],
                "testFailReasons": qrep.get("testFailReasons") or [],
                "revertIsolation": rep.get("revertIsolation"),
            }
    finally:
        src_path.write_text(backup, encoding="utf-8", newline="\n")
    summary = {"passed": not failures, "failures": failures, "variants": variants}
    write_json(out_dir / "cross-spec-state-report.json", summary)
    print(json.dumps(summary, indent=2, ensure_ascii=False), flush=True)
    return summary


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", required=True,
                        choices=["samples-and-weak", "cheats", "control-regression",
                                 "daemon-in-container", "stack-line-regression", "cross-spec-state"])
    parser.add_argument("--out-dir", required=True)
    parser.add_argument("--isolate", choices=["none", "docker"], default="none")
    args = parser.parse_args()

    out_dir = Path(args.out_dir).resolve()
    if args.check == "samples-and-weak":
        rep = run_samples_and_weak(out_dir, args.isolate)
    elif args.check == "cheats":
        rep = run_cheats(out_dir, args.isolate)
    elif args.check == "control-regression":
        rep = run_control_regression(out_dir, args.isolate)
    elif args.check == "daemon-in-container":
        rep = run_daemon_in_container(out_dir, args.isolate)
    elif args.check == "stack-line-regression":
        rep = run_stack_line_regression(out_dir, args.isolate)
    else:
        rep = run_cross_spec_state_regression(out_dir, args.isolate)
    return 0 if rep["passed"] else 1


if __name__ == "__main__":
    raise SystemExit(main())
