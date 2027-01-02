package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestHooks;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.Fluids;
import net.minecraftforge.common.ForgeMod;
import net.minecraftforge.fluids.FluidInteractionRegistry;

/**
 * Q1250: {@code net/minecraft/world/level/block/LiquidBlock#m_6861_} (neighborChanged).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/LiquidBlock.java.patch#5.1}:
 * calling {@code FluidInteractionRegistry.canInteract(level, pos)} instead of vanilla
 * {@code shouldSpreadLiquid}.
 */
public final class Q1250Scenario implements QuestionScenario {
    private static final BlockPos TARGET = QuestionArena.ORIGIN;
    private static volatile boolean ruleActive = false;
    private static boolean ruleRegistered = false;

    @Override
    public String questionId() {
        return "Q1250";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        QuestionArena.clearArena(level);
        ensureRuleRegistered();

        final String[] currentCase = new String[]{""};
        try (QuestionArena.TestHookScope hooks = QuestionArena.testHooks(ctx, () -> currentCase[0])) {
            // Case 1: Forge FluidInteractionRegistry turns LAVA next to GOLD_BLOCK into DIAMOND_BLOCK.
            currentCase[0] = "lava_gold_interaction";
            ruleActive = true;
            level.setBlock(TARGET, Blocks.LAVA.defaultBlockState(), 2);
            level.setBlock(TARGET.east(), Blocks.GOLD_BLOCK.defaultBlockState(), 2);
            level.getBlockState(TARGET).neighborChanged(level, TARGET, Blocks.GOLD_BLOCK, TARGET.east(), false);
            ruleActive = false;
            JsonObject out1 = new JsonObject();
            out1.addProperty("case", "lava_gold_interaction");
            out1.addProperty("blockAfter", BuiltInRegistries.BLOCK.getKey(level.getBlockState(TARGET).getBlock()).toString());
            out1.addProperty("tickScheduled", level.getFluidTicks().hasScheduledTick(TARGET, Fluids.LAVA));
            ctx.recordReturn("LiquidBlock.neighborChanged", out1);

            // Case 2: no interaction -> remains lava and schedules tick.
            currentCase[0] = "lava_stone_no_interaction";
            level.setBlock(TARGET.east(), Blocks.STONE.defaultBlockState(), 2);
            level.setBlock(TARGET, Blocks.LAVA.defaultBlockState(), 2);
            level.getBlockState(TARGET).neighborChanged(level, TARGET, Blocks.STONE, TARGET.east(), false);
            JsonObject out2 = new JsonObject();
            out2.addProperty("case", "lava_stone_no_interaction");
            out2.addProperty("blockAfter", BuiltInRegistries.BLOCK.getKey(level.getBlockState(TARGET).getBlock()).toString());
            out2.addProperty("tickScheduled", level.getFluidTicks().hasScheduledTick(TARGET, Fluids.LAVA));
            ctx.recordReturn("LiquidBlock.neighborChanged", out2);
        } finally {
            ruleActive = false;
            level.setBlock(TARGET, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(TARGET.east(), Blocks.AIR.defaultBlockState(), 3);
            QuestionArena.clearArena(level);
        }
    }

    private static synchronized void ensureRuleRegistered() {
        if (ruleRegistered) {
            return;
        }
        ruleRegistered = true;
        FluidInteractionRegistry.addInteraction(ForgeMod.LAVA_TYPE.get(),
                new FluidInteractionRegistry.InteractionInformation(
                        (lvl, cur, rel, st) -> {
                            boolean hit = ruleActive && lvl.getBlockState(rel).is(Blocks.GOLD_BLOCK);
                            if (hit) {
                                TestHooks.emit("Q1250.goldInteract", "matched", true);
                            }
                            return hit;
                        },
                        Blocks.DIAMOND_BLOCK.defaultBlockState()
                ));
    }
}
