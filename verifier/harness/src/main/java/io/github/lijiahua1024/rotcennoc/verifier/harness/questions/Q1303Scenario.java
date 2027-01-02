package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestCounterCapability;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraftforge.common.util.LazyOptional;

/**
 * Q1303: {@code net/minecraft/world/level/block/entity/BlockEntity#m_7651_} (setRemoved).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/entity/BlockEntity.java.patch#4.1}:
 * invalidates attached capabilities and requests a model data update when removed.
 */
public final class Q1303Scenario implements QuestionScenario {
    private static final BlockPos BE_POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1303";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        level.setBlock(BE_POS, Blocks.AIR.defaultBlockState(), 3);
        try {
            level.setBlock(BE_POS, TestMod.TEST_ENTITY_BLOCK.get().defaultBlockState(), 3);
            BlockEntity be = level.getBlockEntity(BE_POS);
            if (be == null) {
                throw new IllegalStateException("Expected TestBlockEntity at " + BE_POS);
            }

            LazyOptional<TestCounterCapability.ITestCounter> cap = be.getCapability(TestCounterCapability.CAPABILITY);
            final boolean[] invalidated = new boolean[]{false};
            cap.addListener(lo -> invalidated[0] = true);

            boolean presentBefore = cap.isPresent();
            boolean removedBefore = be.isRemoved();
            boolean invalidatedBefore = invalidated[0];

            be.setRemoved();

            boolean presentAfter = cap.isPresent();
            boolean removedAfter = be.isRemoved();
            boolean invalidatedAfter = invalidated[0];
            boolean presentAfterQuery = be.getCapability(TestCounterCapability.CAPABILITY).isPresent();

            JsonObject out = new JsonObject();
            out.addProperty("presentBefore", presentBefore);
            out.addProperty("removedBefore", removedBefore);
            out.addProperty("invalidatedBefore", invalidatedBefore);
            out.addProperty("presentAfter", presentAfter);
            out.addProperty("removedAfter", removedAfter);
            out.addProperty("invalidatedAfter", invalidatedAfter);
            out.addProperty("presentAfterQuery", presentAfterQuery);
            ctx.recordReturn("BlockEntity.setRemoved", out);
        } finally {
            level.setBlock(BE_POS, Blocks.AIR.defaultBlockState(), 3);
        }
    }
}
