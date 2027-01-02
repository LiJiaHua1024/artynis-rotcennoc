package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import com.mojang.serialization.Dynamic;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;

/**
 * Q1164: {@code net/minecraft/world/level/LevelSettings#m_46924_} (parse).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/LevelSettings.java.patch#2.2}:
 * parsing {@code forgeLifecycle} via {@code ForgeHooks.parseLifecycle}.
 */
public final class Q1164Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1164";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        CompoundTag expTag = new CompoundTag();
        expTag.putString("LevelName", "q1164_exp");
        expTag.putInt("GameType", 0);
        expTag.putByte("Difficulty", (byte) 2);
        expTag.putString("forgeLifecycle", "experimental");
        LevelSettings exp = LevelSettings.parse(new Dynamic<>(NbtOps.INSTANCE, expTag), WorldDataConfiguration.DEFAULT);

        CompoundTag stableTag = new CompoundTag();
        stableTag.putString("LevelName", "q1164_stable");
        stableTag.putInt("GameType", 0);
        stableTag.putByte("Difficulty", (byte) 2);
        stableTag.putString("forgeLifecycle", "stable");
        LevelSettings stable = LevelSettings.parse(new Dynamic<>(NbtOps.INSTANCE, stableTag), WorldDataConfiguration.DEFAULT);

        JsonObject out = new JsonObject();
        out.addProperty("expLifecycle", exp.getLifecycle().toString());
        out.addProperty("stableLifecycle", stable.getLifecycle().toString());
        ctx.recordReturn("LevelSettings.parse", out);
    }
}
