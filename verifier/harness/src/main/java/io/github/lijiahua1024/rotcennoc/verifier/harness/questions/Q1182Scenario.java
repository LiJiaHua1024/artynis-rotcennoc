package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.BambooStalkBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.eventbus.api.Event;

import java.util.function.Consumer;

/**
 * Q1182: {@code net/minecraft/world/level/block/BambooStalkBlock#m_213898_} (randomTick).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/BambooStalkBlock.java.patch#2.1},
 * {@code #2.2}, and {@code #2.3}: wraps bamboo growth with {@code ForgeHooks.onCropsGrowPre}
 * and {@code ForgeHooks.onCropsGrowPost}.
 */
public final class Q1182Scenario implements QuestionScenario {
    private static final BlockPos BAMBOO_POS = QuestionArena.ORIGIN;
    private static final BlockPos LIGHT_POS = BAMBOO_POS.east();

    @Override
    public String questionId() {
        return "Q1182";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        level.setBlock(BAMBOO_POS.below(), Blocks.DIRT.defaultBlockState(), 3);
        level.setBlock(LIGHT_POS, Blocks.GLOWSTONE.defaultBlockState(), 3);
        BlockState youngBamboo = Blocks.BAMBOO.defaultBlockState().setValue(BambooStalkBlock.STAGE, 0);
        BlockState matureBamboo = Blocks.BAMBOO.defaultBlockState().setValue(BambooStalkBlock.STAGE, 1);

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            final int[] preMode = new int[]{0}; // 0=DEFAULT, 1=ALLOW, 2=DENY
            final int[] preCount = new int[]{0};
            final int[] postCount = new int[]{0};
            events.on((Consumer<BlockEvent.CropGrowEvent.Pre>) event -> {
                if (event.getPos().equals(BAMBOO_POS)) {
                    preCount[0]++;
                    if (preMode[0] == 1) {
                        event.setResult(Event.Result.ALLOW);
                    } else if (preMode[0] == 2) {
                        event.setResult(Event.Result.DENY);
                    }
                }
            });
            events.on((Consumer<BlockEvent.CropGrowEvent.Post>) event -> {
                if (event.getPos().equals(BAMBOO_POS)) {
                    postCount[0]++;
                }
            });

            // Case 1: ALLOW forces growth on every tick (even when random.nextInt(3) != 0) and fires Post.
            preMode[0] = 1;
            preCount[0] = 0;
            postCount[0] = 0;
            int grewAllow = 0;
            for (int i = 0; i < 6; i++) {
                level.setBlock(BAMBOO_POS, youngBamboo, 3);
                level.setBlock(BAMBOO_POS.above(), Blocks.AIR.defaultBlockState(), 3);
                level.getBlockState(BAMBOO_POS).randomTick(level, BAMBOO_POS, RandomSource.create(100L + i));
                if (level.getBlockState(BAMBOO_POS.above()).is(Blocks.BAMBOO)) {
                    grewAllow++;
                }
            }
            record(ctx, "allow_always_grows", preCount[0], postCount[0], grewAllow);

            // Case 2: DENY blocks growth on every tick (even when random.nextInt(3) == 0).
            preMode[0] = 2;
            preCount[0] = 0;
            postCount[0] = 0;
            int grewDeny = 0;
            for (int i = 0; i < 6; i++) {
                level.setBlock(BAMBOO_POS, youngBamboo, 3);
                level.setBlock(BAMBOO_POS.above(), Blocks.AIR.defaultBlockState(), 3);
                level.getBlockState(BAMBOO_POS).randomTick(level, BAMBOO_POS, RandomSource.create(100L + i));
                if (level.getBlockState(BAMBOO_POS.above()).is(Blocks.BAMBOO)) {
                    grewDeny++;
                }
            }
            record(ctx, "deny_never_grows", preCount[0], postCount[0], grewDeny);

            // Case 3: STAGE=1 false branch.
            preMode[0] = 0;
            preCount[0] = 0;
            postCount[0] = 0;
            level.setBlock(BAMBOO_POS, matureBamboo, 3);
            level.setBlock(BAMBOO_POS.above(), Blocks.AIR.defaultBlockState(), 3);
            level.getBlockState(BAMBOO_POS).randomTick(level, BAMBOO_POS, RandomSource.create(100L));
            record(ctx, "stage_1", preCount[0], postCount[0],
                    level.getBlockState(BAMBOO_POS.above()).is(Blocks.BAMBOO) ? 1 : 0);

            // Case 4: blocked above false branch.
            preMode[0] = 0;
            preCount[0] = 0;
            postCount[0] = 0;
            level.setBlock(BAMBOO_POS, youngBamboo, 3);
            level.setBlock(BAMBOO_POS.above(), Blocks.STONE.defaultBlockState(), 3);
            level.getBlockState(BAMBOO_POS).randomTick(level, BAMBOO_POS, RandomSource.create(100L));
            record(ctx, "blocked_above", preCount[0], postCount[0], 0);
        } finally {
            level.setBlock(BAMBOO_POS.above(), Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(BAMBOO_POS, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(LIGHT_POS, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(BAMBOO_POS.below(), Blocks.STONE.defaultBlockState(), 3);
        }
    }

    private static void record(ScenarioContext ctx, String caseName, int preCount, int postCount, int grewCount) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("preCount", preCount);
        out.addProperty("postCount", postCount);
        out.addProperty("grewCount", grewCount);
        ctx.recordReturn("BambooStalkBlock.randomTick", out);
    }
}
