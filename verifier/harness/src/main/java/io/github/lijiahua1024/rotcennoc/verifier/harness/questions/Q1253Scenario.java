package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.NetherWartBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.eventbus.api.Event;

/**
 * Q1253: {@code net/minecraft/world/level/block/NetherWartBlock#randomTick}.
 *
 * <p>Covers {@code NetherWartBlock.java.patch#1.1} ({@code ForgeHooks.onCropsGrowPre}) and
 * {@code #1.2} ({@code ForgeHooks.onCropsGrowPost}).
 */
public final class Q1253Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1253";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        BlockPos basePos = QuestionArena.ORIGIN;
        BlockPos wartPos = basePos.above();
        BlockState prevBase = level.getBlockState(basePos);
        BlockState prevWart = level.getBlockState(wartPos);

        String[] currentCase = {""};
        Event.Result[] preResult = {Event.Result.DEFAULT};
        int[] preCount = {0};
        int[] postCount = {0};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((BlockEvent.CropGrowEvent.Pre event) -> {
                if (event.getPos().equals(wartPos) && event.getLevel() == level) {
                    preCount[0]++;
                    event.setResult(preResult[0]);
                    JsonObject out = new JsonObject();
                    out.addProperty("case", currentCase[0]);
                    out.addProperty("age", event.getState().getValue(NetherWartBlock.AGE));
                    out.addProperty("override", preResult[0].name());
                    ctx.recordEvent("CropGrowEvent.Pre", out);
                }
            });
            events.on((BlockEvent.CropGrowEvent.Post event) -> {
                if (event.getPos().equals(wartPos) && event.getLevel() == level) {
                    postCount[0]++;
                    JsonObject out = new JsonObject();
                    out.addProperty("case", currentCase[0]);
                    out.addProperty("oldAge", event.getOriginalState().getValue(NetherWartBlock.AGE));
                    out.addProperty("newAge", event.getState().getValue(NetherWartBlock.AGE));
                    ctx.recordEvent("CropGrowEvent.Post", out);
                }
            });

            level.setBlock(basePos, Blocks.SOUL_SAND.defaultBlockState(), 2);
            NetherWartBlock wart = (NetherWartBlock) Blocks.NETHER_WART;
            BlockState young = wart.defaultBlockState().setValue(NetherWartBlock.AGE, 0);
            BlockState mature = wart.defaultBlockState().setValue(NetherWartBlock.AGE, 3);

            // Case 1: mature wart (i < 3 is false).
            currentCase[0] = "mature";
            preResult[0] = Event.Result.DEFAULT;
            preCount[0] = 0;
            postCount[0] = 0;
            level.setBlock(wartPos, mature, 2);
            wart.randomTick(mature, level, wartPos, RandomSource.create(101L));
            recordOutcome(ctx, currentCase[0], level.getBlockState(wartPos).getValue(NetherWartBlock.AGE), preCount[0], postCount[0]);

            // Case 2: DEFAULT across deterministic rolls so nextInt(10)==0 hits both true and false.
            currentCase[0] = "default_rolls";
            preResult[0] = Event.Result.DEFAULT;
            preCount[0] = 0;
            postCount[0] = 0;
            RandomSource rolls = RandomSource.create(202501L);
            int grewCount = 0;
            for (int i = 0; i < 80; i++) {
                level.setBlock(wartPos, young, 2);
                wart.randomTick(young, level, wartPos, rolls);
                if (level.getBlockState(wartPos).getValue(NetherWartBlock.AGE) > 0) {
                    grewCount++;
                }
            }
            JsonObject rollOut = new JsonObject();
            rollOut.addProperty("case", currentCase[0]);
            rollOut.addProperty("grewCount", grewCount);
            rollOut.addProperty("preCount", preCount[0]);
            rollOut.addProperty("postCount", postCount[0]);
            ctx.recordReturn("NetherWartBlock.randomTick", rollOut);

            // Case 3: ALLOW forces growth even when vanilla roll is non-zero.
            currentCase[0] = "allow";
            preResult[0] = Event.Result.ALLOW;
            preCount[0] = 0;
            postCount[0] = 0;
            level.setBlock(wartPos, young, 2);
            wart.randomTick(young, level, wartPos, RandomSource.create(7L));
            recordOutcome(ctx, currentCase[0], level.getBlockState(wartPos).getValue(NetherWartBlock.AGE), preCount[0], postCount[0]);

            // Case 4: DENY prevents growth across many rolls.
            currentCase[0] = "deny";
            preResult[0] = Event.Result.DENY;
            preCount[0] = 0;
            postCount[0] = 0;
            RandomSource denyRolls = RandomSource.create(202501L);
            int denyGrew = 0;
            for (int i = 0; i < 40; i++) {
                level.setBlock(wartPos, young, 2);
                wart.randomTick(young, level, wartPos, denyRolls);
                if (level.getBlockState(wartPos).getValue(NetherWartBlock.AGE) > 0) {
                    denyGrew++;
                }
            }
            recordOutcome(ctx, currentCase[0], denyGrew, preCount[0], postCount[0]);
        } finally {
            level.setBlock(wartPos, prevWart, 2);
            level.setBlock(basePos, prevBase, 2);
        }
    }

    private static void recordOutcome(ScenarioContext ctx, String caseName, int value, int preCount, int postCount) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("value", value);
        out.addProperty("preCount", preCount);
        out.addProperty("postCount", postCount);
        ctx.recordReturn("NetherWartBlock.randomTick", out);
    }
}
