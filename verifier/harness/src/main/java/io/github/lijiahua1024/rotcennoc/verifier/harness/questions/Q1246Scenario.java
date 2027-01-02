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
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.GrowingPlantHeadBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.eventbus.api.Event;

/**
 * Q1246: {@code net/minecraft/world/level/block/GrowingPlantHeadBlock#m_213898_} (randomTick).
 *
 * <p>Covers both Forge changes in {@code patches/net/minecraft/world/level/block/GrowingPlantHeadBlock.java.patch}:
 * <ul>
 *   <li>#1.1: gating growth with {@code ForgeHooks.onCropsGrowPre(...)}</li>
 *   <li>#1.2: firing {@code ForgeHooks.onCropsGrowPost(...)} after placing the new head block</li>
 * </ul>
 */
public final class Q1246Scenario implements QuestionScenario {
    private static final BlockPos BASE_POS = QuestionArena.ORIGIN;
    private static final BlockPos GROW_POS = QuestionArena.ORIGIN.above();

    @Override
    public String questionId() {
        return "Q1246";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        long passSeed = findSeed(true);
        long failSeed = findSeed(false);

        final String[] currentCase = new String[]{""};
        final Event.Result[] preResult = new Event.Result[]{Event.Result.DEFAULT};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((BlockEvent.CropGrowEvent.Pre event) -> {
                if (event.getLevel() != level || !GROW_POS.equals(event.getPos())) {
                    return;
                }
                event.setResult(preResult[0]);
                JsonObject data = new JsonObject();
                data.addProperty("case", currentCase[0]);
                data.add("pos", NbtJson.pos(event.getPos()));
                data.addProperty("stateBlock", BuiltInRegistries.BLOCK.getKey(event.getState().getBlock()).toString());
                data.addProperty("result", event.getResult().name());
                ctx.recordEvent("CropGrowEvent.Pre", data);
            });

            events.on((BlockEvent.CropGrowEvent.Post event) -> {
                if (event.getLevel() != level || !GROW_POS.equals(event.getPos())) {
                    return;
                }
                JsonObject data = new JsonObject();
                data.addProperty("case", currentCase[0]);
                data.add("pos", NbtJson.pos(event.getPos()));
                data.addProperty("originalBlock",
                        BuiltInRegistries.BLOCK.getKey(event.getOriginalState().getBlock()).toString());
                data.addProperty("newBlock",
                        BuiltInRegistries.BLOCK.getKey(event.getState().getBlock()).toString());
                ctx.recordEvent("CropGrowEvent.Post", data);
            });

            runCase(level, ctx, currentCase, preResult, "age_max_blocked",
                    GrowingPlantHeadBlock.MAX_AGE, Blocks.AIR.defaultBlockState(), passSeed, Event.Result.DEFAULT);
            runCase(level, ctx, currentCase, preResult, "def_true_default",
                    0, Blocks.AIR.defaultBlockState(), passSeed, Event.Result.DEFAULT);
            runCase(level, ctx, currentCase, preResult, "def_true_deny",
                    0, Blocks.AIR.defaultBlockState(), passSeed, Event.Result.DENY);
            runCase(level, ctx, currentCase, preResult, "def_false_default",
                    0, Blocks.AIR.defaultBlockState(), failSeed, Event.Result.DEFAULT);
            runCase(level, ctx, currentCase, preResult, "def_false_allow",
                    0, Blocks.AIR.defaultBlockState(), failSeed, Event.Result.ALLOW);
            runCase(level, ctx, currentCase, preResult, "blocked_above_stone",
                    0, Blocks.STONE.defaultBlockState(), passSeed, Event.Result.DEFAULT);
        } finally {
            level.setBlock(GROW_POS, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(BASE_POS, Blocks.AIR.defaultBlockState(), 3);
        }
    }

    private static void runCase(ServerLevel level, ScenarioContext ctx, String[] currentCase,
                                Event.Result[] preResult, String caseName, int age,
                                BlockState aboveState, long rngSeed, Event.Result result) {
        level.setBlock(GROW_POS, Blocks.AIR.defaultBlockState(), 3);
        BlockState headState = Blocks.TWISTING_VINES.defaultBlockState().setValue(GrowingPlantHeadBlock.AGE, age);
        level.setBlock(BASE_POS, headState, 3);
        level.setBlock(GROW_POS, aboveState, 3);

        currentCase[0] = caseName;
        preResult[0] = result;
        headState.randomTick(level, BASE_POS, RandomSource.create(rngSeed));

        BlockState after = level.getBlockState(GROW_POS);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("growPosBlock", BuiltInRegistries.BLOCK.getKey(after.getBlock()).toString());
        out.addProperty("growPosAge",
                after.hasProperty(GrowingPlantHeadBlock.AGE) ? after.getValue(GrowingPlantHeadBlock.AGE) : -1);
        ctx.recordReturn("GrowingPlantHeadBlock.randomTick", out);
    }

    private static long findSeed(boolean wantBelowPointOne) {
        for (long s = 1L; s < 10000L; s++) {
            RandomSource r = RandomSource.create(s);
            double value = r.nextDouble();
            if (wantBelowPointOne ? value < 0.05D : value >= 0.95D) {
                return s;
            }
        }
        throw new IllegalStateException("No deterministic seed found for wantBelowPointOne=" + wantBelowPointOne);
    }
}
