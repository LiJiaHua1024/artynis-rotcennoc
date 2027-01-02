package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.Lifecycle;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.storage.LevelVersion;
import net.minecraft.world.level.storage.PrimaryLevelData;

/**
 * Q1380: {@code net/minecraft/world/level/storage/PrimaryLevelData#m_78530_} (parse).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/storage/PrimaryLevelData.java.patch#2.1}:
 * calling {@code .withConfirmedWarning(lifecycle != Lifecycle.stable() && dynamic.get("confirmedExperimentalSettings").asBoolean(false))}.
 */
public final class Q1380Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1380";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        PrimaryLevelData base = (PrimaryLevelData) server.getWorldData();
        CompoundTag baseTag = base.createTag(server.registryAccess(), null);
        PrimaryLevelData.SpecialWorldProperty prop = base.isFlatWorld()
                ? PrimaryLevelData.SpecialWorldProperty.FLAT
                : (base.isDebugWorld()
                        ? PrimaryLevelData.SpecialWorldProperty.DEBUG
                        : PrimaryLevelData.SpecialWorldProperty.NONE);

        runCase(ctx, server, base, baseTag, prop, "experimental_true", Lifecycle.experimental(), true);
        runCase(ctx, server, base, baseTag, prop, "experimental_false", Lifecycle.experimental(), false);
        runCase(ctx, server, base, baseTag, prop, "stable_true", Lifecycle.stable(), true);
    }

    private static void runCase(ScenarioContext ctx, MinecraftServer server, PrimaryLevelData base,
                                CompoundTag baseTag, PrimaryLevelData.SpecialWorldProperty prop,
                                String caseName, Lifecycle lifecycle, boolean confirmedFlag) {
        CompoundTag tag = baseTag.copy();
        tag.putBoolean("confirmedExperimentalSettings", confirmedFlag);
        Dynamic<Tag> dyn = new Dynamic<>(NbtOps.INSTANCE, tag);
        LevelVersion version = LevelVersion.parse(dyn);
        PrimaryLevelData parsed = PrimaryLevelData.parse(
                dyn, server.getFixerUpper(), version.minecraftVersion().getVersion(), null,
                base.getLevelSettings(), version, prop, base.worldGenOptions(), lifecycle);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("confirmedWarning", parsed.hasConfirmedExperimentalWarning());
        ctx.recordReturn("PrimaryLevelData.parse", out);
    }
}
