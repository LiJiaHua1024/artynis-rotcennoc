package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CocoaBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.eventbus.api.Event;

/**
 * Q1214: {@code net/minecraft/world/level/block/CocoaBlock#m_213898_} (randomTick).
 *
 * <p>Covers both Forge edits in {@code patches/net/minecraft/world/level/block/CocoaBlock.java.patch}:
 * {@code #1.1} ({@code if (true)}) and {@code #1.2} ({@code onCropsGrowPre} / {@code onCropsGrowPost}).
 */
public final class Q1214Scenario implements QuestionScenario {
    private static final BlockPos COCOA_POS = QuestionArena.ORIGIN;
    private static final BlockPos LOG_POS = COCOA_POS.north();

    @Override
    public String questionId() {
        return "Q1214";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        level.setBlock(LOG_POS, Blocks.JUNGLE_LOG.defaultBlockState(), Block.UPDATE_CLIENTS);

        final String[] currentCase = new String[]{""};
        final Event.Result[] desired = new Event.Result[]{Event.Result.ALLOW};
        final int[] preCount = new int[]{0};
        final int[] postCount = new int[]{0};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((BlockEvent.CropGrowEvent.Pre event) -> {
                if (currentCase[0].isEmpty() || !event.getPos().equals(COCOA_POS)) {
                    return;
                }
                preCount[0]++;
                event.setResult(desired[0]);
            });
            events.on((BlockEvent.CropGrowEvent.Post event) -> {
                if (currentCase[0].isEmpty() || !event.getPos().equals(COCOA_POS)) {
                    return;
                }
                postCount[0]++;
            });

            runCase(level, ctx, currentCase, desired, preCount, postCount, "force_allow", 0, Event.Result.ALLOW);
            runCase(level, ctx, currentCase, desired, preCount, postCount, "force_deny", 0, Event.Result.DENY);
            runCase(level, ctx, currentCase, desired, preCount, postCount, "max_age", 2, Event.Result.ALLOW);
        } finally {
            level.setBlock(COCOA_POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(LOG_POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    private static void runCase(ServerLevel level, ScenarioContext ctx, String[] currentCase,
                                Event.Result[] desired, int[] preCount, int[] postCount,
                                String caseName, int startAge, Event.Result result) {
        BlockState state = Blocks.COCOA.defaultBlockState()
                .setValue(CocoaBlock.FACING, Direction.NORTH)
                .setValue(CocoaBlock.AGE, startAge);
        level.setBlock(COCOA_POS, state, Block.UPDATE_CLIENTS);
        preCount[0] = 0;
        postCount[0] = 0;
        desired[0] = result;
        currentCase[0] = caseName;
        state.randomTick(level, COCOA_POS, RandomSource.create(1214L));
        currentCase[0] = "";

        BlockState after = level.getBlockState(COCOA_POS);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("preCount", preCount[0]);
        out.addProperty("postCount", postCount[0]);
        out.addProperty("ageAfter", after.is(Blocks.COCOA) ? after.getValue(CocoaBlock.AGE) : -1);
        ctx.recordReturn("CocoaBlock.randomTick", out);
    }
}
