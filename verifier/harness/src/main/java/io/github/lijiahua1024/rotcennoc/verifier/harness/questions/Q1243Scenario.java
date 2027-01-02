package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FlowerPotBlock;

/**
 * Q1243: {@code net/minecraft/world/level/block/FlowerPotBlock#m_53560_} (getContent).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/FlowerPotBlock.java.patch#4.1}:
 * returning {@code flowerDelegate.get()} instead of the unused {@code content} field.
 */
public final class Q1243Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1243";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        record(ctx, "potted_poppy", ((FlowerPotBlock) Blocks.POTTED_POPPY).getContent());
        record(ctx, "empty_pot", ((FlowerPotBlock) Blocks.FLOWER_POT).getContent());
    }

    private static void record(ScenarioContext ctx, String caseName, Block content) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("isNull", content == null);
        out.addProperty("block", content == null ? "null" : BuiltInRegistries.BLOCK.getKey(content).toString());
        ctx.recordReturn("FlowerPotBlock.getContent", out);
    }
}
