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
import net.minecraft.world.level.block.SweetBerryBushBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.eventbus.api.Event;

/**
 * Q1281: {@code net/minecraft/world/level/block/SweetBerryBushBlock#m_213898_} (randomTick).
 *
 * <p>Covers both edits in {@code patches/net/minecraft/world/level/block/SweetBerryBushBlock.java.patch}:
 * {@code ForgeHooks.onCropsGrowPre} (#1.1) and {@code ForgeHooks.onCropsGrowPost} (#1.2).
 */
public final class Q1281Scenario implements QuestionScenario {
    private static final BlockPos POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1281";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        QuestionArena.clearArena(level);
        level.setBlock(POS.east(), Blocks.GLOWSTONE.defaultBlockState(), 3);
        try {
            runCase(level, "pre_allow", 0, Event.Result.ALLOW, ctx);
            runCase(level, "pre_deny", 0, Event.Result.DENY, ctx);
            runDefaultSeeds(level, ctx);
            runCase(level, "age_max_no_event", 3, Event.Result.ALLOW, ctx);
        } finally {
            level.setBlock(POS, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(POS.east(), Blocks.AIR.defaultBlockState(), 3);
            QuestionArena.clearArena(level);
        }
    }

    private static void runCase(ServerLevel level, String caseName, int initialAge,
                                Event.Result preResult, ScenarioContext ctx) {
        BlockState bush = Blocks.SWEET_BERRY_BUSH.defaultBlockState().setValue(SweetBerryBushBlock.AGE, initialAge);
        level.setBlock(POS, bush, 3);
        final boolean[] preFired = new boolean[]{false};
        final boolean[] postFired = new boolean[]{false};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((BlockEvent.CropGrowEvent.Pre e) -> {
                if (POS.equals(e.getPos())) {
                    preFired[0] = true;
                    e.setResult(preResult);
                }
            });
            events.on((BlockEvent.CropGrowEvent.Post e) -> {
                if (POS.equals(e.getPos())) {
                    postFired[0] = true;
                }
            });

            bush.randomTick(level, POS, RandomSource.create(0L));
            int ageAfter = level.getBlockState(POS).getValue(SweetBerryBushBlock.AGE);
            JsonObject out = new JsonObject();
            out.addProperty("case", caseName);
            out.addProperty("preFired", preFired[0]);
            out.addProperty("postFired", postFired[0]);
            out.addProperty("ageAfter", ageAfter);
            ctx.recordReturn("SweetBerryBushBlock.randomTick", out);
        }
    }

    private static void runDefaultSeeds(ServerLevel level, ScenarioContext ctx) {
        BlockState bush = Blocks.SWEET_BERRY_BUSH.defaultBlockState().setValue(SweetBerryBushBlock.AGE, 0);
        boolean sawGrew = false;
        boolean sawSkipped = false;
        int preCount = 0;
        int postCount = 0;

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            final int[] counts = new int[]{0, 0};
            events.on((BlockEvent.CropGrowEvent.Pre e) -> {
                if (POS.equals(e.getPos())) {
                    counts[0]++;
                    e.setResult(Event.Result.DEFAULT);
                }
            });
            events.on((BlockEvent.CropGrowEvent.Post e) -> {
                if (POS.equals(e.getPos())) {
                    counts[1]++;
                }
            });

            for (long s = 0L; s < 30L && !(sawGrew && sawSkipped); s++) {
                level.setBlock(POS, bush, 3);
                bush.randomTick(level, POS, RandomSource.create(s));
                int ageAfter = level.getBlockState(POS).getValue(SweetBerryBushBlock.AGE);
                if (ageAfter > 0) {
                    sawGrew = true;
                } else {
                    sawSkipped = true;
                }
            }
            preCount = counts[0];
            postCount = counts[1];
        }

        JsonObject out = new JsonObject();
        out.addProperty("case", "pre_default_seeds");
        out.addProperty("sawGrew", sawGrew);
        out.addProperty("sawSkipped", sawSkipped);
        out.addProperty("preFired", preCount > 0);
        out.addProperty("postFired", postCount > 0);
        ctx.recordReturn("SweetBerryBushBlock.randomTick", out);
    }
}
