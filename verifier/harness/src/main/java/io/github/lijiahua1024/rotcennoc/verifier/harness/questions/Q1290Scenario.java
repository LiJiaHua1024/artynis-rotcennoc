package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.VineBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Q1290: {@code net/minecraft/world/level/block/VineBlock#randomTick}.
 *
 * <p>Covers {@code VineBlock.java.patch#2.1}: using {@code level.random.nextInt(4) == 0 &&
 * level.isAreaLoaded(pos, 4)} instead of the {@code random} parameter.
 */
public final class Q1290Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1290";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        BlockPos supportPos = QuestionArena.ORIGIN.above(2);
        BlockPos vinePos = supportPos.east();
        GameRules.BooleanValue vinesSpread = level.getGameRules().getRule(GameRules.RULE_DO_VINES_SPREAD);
        boolean prevSpread = vinesSpread.get();
        BlockState[] saved = new BlockState[27];
        int idx = 0;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    saved[idx++] = level.getBlockState(vinePos.offset(dx, dy, dz));
                }
            }
        }
        BlockState prevSupport = level.getBlockState(supportPos);

        VineBlock vine = (VineBlock) Blocks.VINE;
        BlockState vineState = vine.defaultBlockState().setValue(VineBlock.WEST, true);

        try {
            vinesSpread.set(true, server);

            // Case 1: unloaded chunk border checks isAreaLoaded(pos, 4) == false.
            BlockPos edgePos = findUnloadedEdge(level);
            int edgeRolls = 0;
            if (edgePos != null) {
                level.getRandom().setSeed(1290001L);
                for (int i = 0; i < 20; i++) {
                    vine.randomTick(vineState, level, edgePos, RandomSource.create(i));
                    edgeRolls++;
                }
            }
            JsonObject edgeOut = new JsonObject();
            edgeOut.addProperty("case", "unloaded_edge");
            edgeOut.addProperty("foundEdge", edgePos != null);
            edgeOut.addProperty("rolls", edgeRolls);
            ctx.recordReturn("VineBlock.randomTick", edgeOut);

            // Case 2: pass a RandomSource that always returns 3 for nextInt(4) (never 0) while level.random runs 60 rolls.
            // On Forge, level.random is used instead of the argument, so vines still spread (#2.1).
            level.getRandom().setSeed(1290002L);
            int spreadWithParamBlocked = 0;
            final int[] paramCalls = {0};
            RandomSource fixedNonZero = createNonZeroRandom(paramCalls);
            for (int attempt = 0; attempt < 60; attempt++) {
                clearArea(level, vinePos);
                // Place solid stone on WEST (support) and EAST/NORTH/SOUTH sides so any horizontal direction can attach.
                level.setBlock(supportPos, Blocks.STONE.defaultBlockState(), 2);
                level.setBlock(vinePos.east(), Blocks.STONE.defaultBlockState(), 2);
                level.setBlock(vinePos.north(), Blocks.STONE.defaultBlockState(), 2);
                level.setBlock(vinePos.south(), Blocks.STONE.defaultBlockState(), 2);
                level.setBlock(vinePos, vineState, 2);
                vine.randomTick(vineState, level, vinePos, fixedNonZero);
                if (!level.getBlockState(vinePos).equals(vineState) || countNeighborVines(level, vinePos) > 0) {
                    spreadWithParamBlocked++;
                }
            }
            JsonObject paramOut = new JsonObject();
            paramOut.addProperty("case", "param_random_blocked");
            paramOut.addProperty("spreadCount", spreadWithParamBlocked);
            paramOut.addProperty("spreadAny", spreadWithParamBlocked > 0);
            ctx.recordReturn("VineBlock.randomTick", paramOut);

            // Case 3: doVinesSpread = false.
            vinesSpread.set(false, server);
            clearArea(level, vinePos);
            level.setBlock(supportPos, Blocks.STONE.defaultBlockState(), 2);
            level.setBlock(vinePos, vineState, 2);
            vine.randomTick(vineState, level, vinePos, RandomSource.create(99L));
            JsonObject offOut = new JsonObject();
            offOut.addProperty("case", "rule_false");
            offOut.addProperty("spreadCount", countNeighborVines(level, vinePos));
            ctx.recordReturn("VineBlock.randomTick", offOut);
        } finally {
            vinesSpread.set(prevSpread, server);
            int restoreIdx = 0;
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        level.setBlock(vinePos.offset(dx, dy, dz), saved[restoreIdx++], 2);
                    }
                }
            }
            level.setBlock(supportPos, prevSupport, 2);
        }
    }

    private static RandomSource createNonZeroRandom(int[] calls) {
        return new RandomSource() {
            @Override
            public RandomSource fork() {
                return this;
            }

            @Override
            public net.minecraft.world.level.levelgen.PositionalRandomFactory forkPositional() {
                throw new UnsupportedOperationException();
            }

            @Override
            public void setSeed(long s) {
            }

            @Override
            public int nextInt() {
                return 3;
            }

            @Override
            public int nextInt(int bound) {
                calls[0]++;
                if (bound == 4) {
                    return 3;
                }
                return bound <= 1 ? 0 : (calls[0] % bound);
            }

            @Override
            public long nextLong() {
                return 3L;
            }

            @Override
            public boolean nextBoolean() {
                return false;
            }

            @Override
            public float nextFloat() {
                return 0.75F;
            }

            @Override
            public double nextDouble() {
                return 0.75D;
            }

            @Override
            public double nextGaussian() {
                return 0.0D;
            }
        };
    }

    private static BlockPos findUnloadedEdge(ServerLevel level) {
        int baseChunkX = QuestionArena.ORIGIN.getX() >> 4;
        int baseChunkZ = QuestionArena.ORIGIN.getZ() >> 4;
        for (int dx = 0; dx < 64; dx++) {
            int cx = baseChunkX + dx;
            if (level.hasChunk(cx, baseChunkZ) && !level.hasChunk(cx + 1, baseChunkZ)) {
                return new BlockPos((cx << 4) + 15, QuestionArena.ORIGIN.getY() + 2, QuestionArena.ORIGIN.getZ());
            }
        }
        return null;
    }

    private static void clearArea(ServerLevel level, BlockPos center) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    level.setBlock(center.offset(dx, dy, dz), Blocks.AIR.defaultBlockState(), 2);
                }
            }
        }
    }

    private static int countNeighborVines(ServerLevel level, BlockPos center) {
        int count = 0;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (dx == 0 && dy == 0 && dz == 0) {
                        continue;
                    }
                    if (level.getBlockState(center.offset(dx, dy, dz)).is(Blocks.VINE)) {
                        count++;
                    }
                }
            }
        }
        return count;
    }
}
