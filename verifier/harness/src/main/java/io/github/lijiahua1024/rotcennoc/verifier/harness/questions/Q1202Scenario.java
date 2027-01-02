package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;

/**
 * Q1202: {@code net/minecraft/world/level/block/Blocks#m_50758_} (rebuildCache).
 *
 * <p>Covers {@code Blocks.java.patch#2.1}: Forge removed the {@code static} initializer block
 * following {@code rebuildCache} (attributed to {@code rebuildCache} in the split manifest).
 */
public final class Q1202Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1202";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Blocks.rebuildCache();
        JsonObject out = new JsonObject();
        out.addProperty("stoneCanOcclude", Blocks.STONE.defaultBlockState().canOcclude());
        out.addProperty("airIsAir", Blocks.AIR.defaultBlockState().isAir());
        ctx.recordReturn("Blocks.rebuildCache", out);
    }
}
