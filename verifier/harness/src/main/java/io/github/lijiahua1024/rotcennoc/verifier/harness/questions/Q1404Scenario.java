package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.storage.loot.LootContext;
import net.minecraft.world.level.storage.loot.providers.nbt.ContextNbtProvider;

/**
 * Q1404: {@code net/minecraft/world/level/storage/loot/providers/nbt/ContextNbtProvider#m_165577_} (forEntity).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/storage/loot/providers/nbt/ContextNbtProvider.java.patch#1.1}:
 * returning {@code target.getName()} instead of {@code target.name()}.
 */
public final class Q1404Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1404";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        JsonObject out = new JsonObject();
        out.addProperty("thisId", ContextNbtProvider.forEntity(LootContext.EntityTarget.THIS).getId());
        out.addProperty("killerId", ContextNbtProvider.forEntity(LootContext.EntityTarget.KILLER).getId());
        ctx.recordReturn("ContextNbtProvider.forEntity", out);
    }
}
