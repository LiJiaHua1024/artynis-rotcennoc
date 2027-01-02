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
        ContextNbtProvider.Serializer serializer = new ContextNbtProvider.Serializer();
        JsonObject thisJson = new JsonObject();
        serializer.serialize(thisJson, (ContextNbtProvider) ContextNbtProvider.forContextEntity(LootContext.EntityTarget.THIS), null);
        JsonObject killerJson = new JsonObject();
        serializer.serialize(killerJson, (ContextNbtProvider) ContextNbtProvider.forContextEntity(LootContext.EntityTarget.KILLER), null);

        JsonObject out = new JsonObject();
        out.add("thisJson", thisJson);
        out.add("killerJson", killerJson);
        ctx.recordReturn("ContextNbtProvider.forEntity", out);
    }
}
