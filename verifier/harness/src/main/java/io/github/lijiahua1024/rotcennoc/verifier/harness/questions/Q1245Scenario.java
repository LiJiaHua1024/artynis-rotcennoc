package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FungusBlock;
import net.minecraftforge.event.level.SaplingGrowTreeEvent;
import net.minecraftforge.eventbus.api.Event;

/**
 * Q1245: {@code net/minecraft/world/level/block/FungusBlock#performBonemeal}.
 *
 * <p>Covers {@code FungusBlock.java.patch#1.1}: firing {@link SaplingGrowTreeEvent} via
 * {@code ForgeEventFactory.blockGrowFeature} and respecting {@code Result.DENY}.
 */
public final class Q1245Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1245";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        BlockPos basePos = QuestionArena.ORIGIN.below();
        BlockPos fungusPos = QuestionArena.ORIGIN;
        final String[] currentCase = new String[]{""};
        final Event.Result[] forcedResult = new Event.Result[]{Event.Result.DEFAULT};
        final int[] eventCount = new int[]{0};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((SaplingGrowTreeEvent event) -> {
                if (!fungusPos.equals(event.getPos())) {
                    return;
                }
                eventCount[0]++;
                event.setResult(forcedResult[0]);
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("result", event.getResult().name());
                ev.addProperty("hasFeature", event.getFeature() != null);
                ctx.recordEvent("SaplingGrowTreeEvent", ev);
            });

            // Case 1: DENY -> returns early, crimson fungus stays intact.
            currentCase[0] = "deny_growth";
            forcedResult[0] = Event.Result.DENY;
            eventCount[0] = 0;
            level.setBlock(basePos, Blocks.CRIMSON_NYLIUM.defaultBlockState(), 3);
            level.setBlock(fungusPos, Blocks.CRIMSON_FUNGUS.defaultBlockState(), 3);
            ((FungusBlock) Blocks.CRIMSON_FUNGUS).performBonemeal(
                    level, RandomSource.create(7L), fungusPos, level.getBlockState(fungusPos));
            recordResult(ctx, currentCase[0], eventCount[0],
                    BuiltInRegistries.BLOCK.getKey(level.getBlockState(fungusPos).getBlock()).toString());

            // Case 2: DEFAULT -> proceeds to place feature.
            currentCase[0] = "allow_growth";
            forcedResult[0] = Event.Result.DEFAULT;
            eventCount[0] = 0;
            clearArea(level, fungusPos);
            level.setBlock(basePos, Blocks.CRIMSON_NYLIUM.defaultBlockState(), 3);
            level.setBlock(fungusPos, Blocks.CRIMSON_FUNGUS.defaultBlockState(), 3);
            ((FungusBlock) Blocks.CRIMSON_FUNGUS).performBonemeal(
                    level, RandomSource.create(7L), fungusPos, level.getBlockState(fungusPos));
            recordResult(ctx, currentCase[0], eventCount[0],
                    BuiltInRegistries.BLOCK.getKey(level.getBlockState(fungusPos).getBlock()).toString());
        } finally {
            clearArea(level, fungusPos);
            level.setBlock(basePos, Blocks.STONE.defaultBlockState(), 3);
        }
    }

    private static void clearArea(ServerLevel level, BlockPos origin) {
        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                for (int dy = 0; dy <= 28; dy++) {
                    BlockPos p = origin.offset(dx, dy, dz);
                    if (!level.getBlockState(p).isAir()) {
                        level.setBlock(p, Blocks.AIR.defaultBlockState(), 3);
                    }
                }
            }
        }
    }

    private static void recordResult(ScenarioContext ctx, String caseName, int eventsFired, String blockAfter) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("eventsFired", eventsFired);
        out.addProperty("blockAfter", blockAfter);
        ctx.recordReturn("FungusBlock.performBonemeal", out);
    }
}
