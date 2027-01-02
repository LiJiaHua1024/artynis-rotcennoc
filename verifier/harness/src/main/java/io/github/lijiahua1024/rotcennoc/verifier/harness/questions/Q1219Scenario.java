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
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.FarmBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.eventbus.api.Event;

/**
 * Q1219: {@code net/minecraft/world/level/block/CropBlock#randomTick}.
 *
 * <p>Covers {@code CropBlock.java.patch#1.1} ({@code isAreaLoaded}), {@code #1.2}
 * ({@code onCropsGrowPre}), and {@code #1.3} ({@code onCropsGrowPost}).
 */
public final class Q1219Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1219";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        BlockPos farmPos = QuestionArena.ORIGIN;
        BlockPos cropPos = farmPos.above();
        BlockPos roofPos = cropPos.above();
        BlockState prevFarm = level.getBlockState(farmPos);
        BlockState prevCrop = level.getBlockState(cropPos);
        BlockState prevRoof = level.getBlockState(roofPos);
        long prevDayTime = level.getDayTime();

        String[] currentCase = {""};
        Event.Result[] preResult = {Event.Result.DEFAULT};
        int[] preCount = {0};
        int[] postCount = {0};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((BlockEvent.CropGrowEvent.Pre event) -> {
                if (event.getPos().equals(cropPos) && event.getLevel() == level) {
                    preCount[0]++;
                    event.setResult(preResult[0]);
                    JsonObject out = new JsonObject();
                    out.addProperty("case", currentCase[0]);
                    out.addProperty("age", event.getState().getValue(CropBlock.AGE));
                    out.addProperty("override", preResult[0].name());
                    ctx.recordEvent("CropGrowEvent.Pre", out);
                }
            });
            events.on((BlockEvent.CropGrowEvent.Post event) -> {
                if (event.getPos().equals(cropPos) && event.getLevel() == level) {
                    postCount[0]++;
                    JsonObject out = new JsonObject();
                    out.addProperty("case", currentCase[0]);
                    out.addProperty("oldAge", event.getOriginalState().getValue(CropBlock.AGE));
                    out.addProperty("newAge", event.getState().getValue(CropBlock.AGE));
                    ctx.recordEvent("CropGrowEvent.Post", out);
                }
            });

            CropBlock wheat = (CropBlock) Blocks.WHEAT;
            BlockState young = wheat.getStateForAge(0);
            BlockState mature = wheat.getStateForAge(wheat.getMaxAge());

            // Case 1: unloaded neighbor chunk border triggers isAreaLoaded == false (#1.1).
            BlockPos unloadedEdge = findLoadedChunkEdge(level);
            currentCase[0] = "unloaded_edge";
            boolean threwOnEdge = false;
            boolean areaLoadedOnEdge = unloadedEdge != null && level.isAreaLoaded(unloadedEdge, 1);
            boolean neighborLoadedBefore = false;
            boolean neighborLoadedAfter = false;
            if (unloadedEdge != null) {
                int edgeChunkX = unloadedEdge.getX() >> 4;
                int edgeChunkZ = unloadedEdge.getZ() >> 4;
                neighborLoadedBefore = level.getChunkSource().getChunkNow(edgeChunkX + 1, edgeChunkZ) != null;
                try {
                    wheat.randomTick(young, level, unloadedEdge, RandomSource.create(1L));
                } catch (RuntimeException ex) {
                    threwOnEdge = true;
                }
                neighborLoadedAfter = level.getChunkSource().getChunkNow(edgeChunkX + 1, edgeChunkZ) != null;
            }
            JsonObject edgeOut = new JsonObject();
            edgeOut.addProperty("case", currentCase[0]);
            edgeOut.addProperty("foundEdge", unloadedEdge != null);
            edgeOut.addProperty("areaLoaded", areaLoadedOnEdge);
            edgeOut.addProperty("neighborLoadedBefore", neighborLoadedBefore);
            edgeOut.addProperty("neighborLoadedAfter", neighborLoadedAfter);
            edgeOut.addProperty("threw", threwOnEdge);
            ctx.recordReturn("CropBlock.randomTick", edgeOut);

            // Prepare moist farmland in bright daylight.
            level.setDayTime(6000L);
            level.setBlock(farmPos, Blocks.FARMLAND.defaultBlockState().setValue(FarmBlock.MOISTURE, 7), 2);
            level.setBlock(roofPos, Blocks.AIR.defaultBlockState(), 2);

            // Case 2: low light (< 9) at midnight.
            currentCase[0] = "low_light";
            level.setDayTime(18000L);
            preResult[0] = Event.Result.DEFAULT;
            preCount[0] = 0;
            postCount[0] = 0;
            level.setBlock(cropPos, young, 2);
            wheat.randomTick(young, level, cropPos, RandomSource.create(2L));
            recordOutcome(ctx, currentCase[0], level.getBlockState(cropPos).getValue(CropBlock.AGE), preCount[0], postCount[0]);

            // Back to daylight for remaining cases.
            level.setDayTime(6000L);

            // Case 3: mature wheat (age >= maxAge).
            currentCase[0] = "mature";
            preResult[0] = Event.Result.DEFAULT;
            preCount[0] = 0;
            postCount[0] = 0;
            level.setBlock(cropPos, mature, 2);
            wheat.randomTick(mature, level, cropPos, RandomSource.create(3L));
            recordOutcome(ctx, currentCase[0], level.getBlockState(cropPos).getValue(CropBlock.AGE), preCount[0], postCount[0]);

            // Case 4: DEFAULT rolls cover both growth roll true and false.
            currentCase[0] = "default_rolls";
            preResult[0] = Event.Result.DEFAULT;
            preCount[0] = 0;
            postCount[0] = 0;
            RandomSource rolls = RandomSource.create(202502L);
            int grewCount = 0;
            for (int i = 0; i < 80; i++) {
                level.setBlock(cropPos, young, 2);
                wheat.randomTick(young, level, cropPos, rolls);
                if (level.getBlockState(cropPos).getValue(CropBlock.AGE) > 0) {
                    grewCount++;
                }
            }
            recordOutcome(ctx, currentCase[0], grewCount, preCount[0], postCount[0]);

            // Case 5: ALLOW forces growth (#1.2 and #1.3).
            currentCase[0] = "allow";
            preResult[0] = Event.Result.ALLOW;
            preCount[0] = 0;
            postCount[0] = 0;
            level.setBlock(cropPos, young, 2);
            wheat.randomTick(young, level, cropPos, RandomSource.create(5L));
            recordOutcome(ctx, currentCase[0], level.getBlockState(cropPos).getValue(CropBlock.AGE), preCount[0], postCount[0]);

            // Case 6: DENY prevents growth across deterministic rolls.
            currentCase[0] = "deny";
            preResult[0] = Event.Result.DENY;
            preCount[0] = 0;
            postCount[0] = 0;
            RandomSource denyRolls = RandomSource.create(202502L);
            int denyGrew = 0;
            for (int i = 0; i < 40; i++) {
                level.setBlock(cropPos, young, 2);
                wheat.randomTick(young, level, cropPos, denyRolls);
                if (level.getBlockState(cropPos).getValue(CropBlock.AGE) > 0) {
                    denyGrew++;
                }
            }
            recordOutcome(ctx, currentCase[0], denyGrew, preCount[0], postCount[0]);
        } finally {
            level.setDayTime(prevDayTime);
            level.setBlock(roofPos, prevRoof, 2);
            level.setBlock(cropPos, prevCrop, 2);
            level.setBlock(farmPos, prevFarm, 2);
        }
    }

    private static BlockPos findLoadedChunkEdge(ServerLevel level) {
        int baseChunkX = QuestionArena.ORIGIN.getX() >> 4;
        int baseChunkZ = QuestionArena.ORIGIN.getZ() >> 4;
        for (int dx = 0; dx < 64; dx++) {
            int cx = baseChunkX + dx;
            if (level.hasChunk(cx, baseChunkZ) && !level.hasChunk(cx + 1, baseChunkZ)) {
                return new BlockPos((cx << 4) + 15, QuestionArena.ORIGIN.getY() + 1, QuestionArena.ORIGIN.getZ());
            }
        }
        return null;
    }

    private static void recordOutcome(ScenarioContext ctx, String caseName, int value, int preCount, int postCount) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("value", value);
        out.addProperty("preCount", preCount);
        out.addProperty("postCount", postCount);
        ctx.recordReturn("CropBlock.randomTick", out);
    }
}
