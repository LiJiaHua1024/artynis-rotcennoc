package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.event.level.BlockEvent;

/**
 * Q1249: {@code net/minecraft/world/level/block/LiquidBlock#m_6807_} (onPlace).
 *
 * <p>Covers {@code LiquidBlock.java.patch#4.1}: calling
 * {@code FluidInteractionRegistry.canInteract(level, pos)} instead of vanilla
 * {@code shouldSpreadLiquid}. Forge's built-in lava interactions fire
 * {@link BlockEvent.FluidPlaceBlockEvent}, while vanilla {@code shouldSpreadLiquid} does not.
 */
public final class Q1249Scenario implements QuestionScenario {
    private static final BlockPos CENTER = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1249";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        final String[] currentCase = new String[]{""};
        final boolean[] overrideToGold = new boolean[]{false};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((BlockEvent.FluidPlaceBlockEvent event) -> {
                if (!CENTER.equals(event.getPos())) {
                    return;
                }
                if (overrideToGold[0]) {
                    event.setNewState(Blocks.GOLD_BLOCK.defaultBlockState());
                }
                JsonObject data = new JsonObject();
                data.addProperty("case", currentCase[0]);
                data.add("pos", NbtJson.pos(event.getPos()));
                data.addProperty("originalBlock", BuiltInRegistries.BLOCK.getKey(event.getOriginalState().getBlock()).toString());
                data.addProperty("newBlock", BuiltInRegistries.BLOCK.getKey(event.getNewState().getBlock()).toString());
                ctx.recordEvent("BlockEvent.FluidPlaceBlockEvent", data);
            });

            // Case 1: Lava placed next to water -> FluidInteractionRegistry converts to obsidian and fires event.
            clearArea(level);
            level.setBlock(CENTER.east(), Blocks.WATER.defaultBlockState(), Block.UPDATE_CLIENTS);
            runPlace(ctx, level, currentCase, overrideToGold, "lava_next_to_water", Blocks.LAVA.defaultBlockState(), true);

            // Case 2: Lava placed in open air -> canInteract == false (schedules tick).
            clearArea(level);
            runPlace(ctx, level, currentCase, overrideToGold, "lava_open_air", Blocks.LAVA.defaultBlockState(), false);

            // Case 3: Water placed in open air -> canInteract == false.
            clearArea(level);
            runPlace(ctx, level, currentCase, overrideToGold, "water_open_air", Blocks.WATER.defaultBlockState(), false);
        } finally {
            clearArea(level);
        }
    }

    private static void runPlace(ScenarioContext ctx, ServerLevel level, String[] currentCase,
                                 boolean[] overrideToGold, String caseName, BlockState toPlace, boolean override) {
        currentCase[0] = caseName;
        overrideToGold[0] = override;
        level.setBlock(CENTER, toPlace, Block.UPDATE_ALL);
        BlockState after = level.getBlockState(CENTER);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("blockAfter", BuiltInRegistries.BLOCK.getKey(after.getBlock()).toString());
        ctx.recordReturn("LiquidBlock.onPlace", out);
    }

    private static void clearArea(ServerLevel level) {
        level.setBlock(CENTER, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        level.setBlock(CENTER.east(), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
    }
}
