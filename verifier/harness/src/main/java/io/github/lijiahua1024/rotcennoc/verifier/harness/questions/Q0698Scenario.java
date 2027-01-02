package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.fluids.FluidType;

/**
 * Q0698: {@code net/minecraft/world/entity/Entity#m_6478_} (move).
 *
 * <p>Covers all 4 Forge edits in {@code Entity.java.patch} hunks 8 and 9:
 * double-precision {@code moveDist} addition, {@code canFluidExtinguish} checks for
 * extinguishing sound and fire ticks, and {@code this.level.getProfiler().pop()}.
 */
public final class Q0698Scenario implements QuestionScenario {
    private static final BlockPos CENTER = QuestionArena.ORIGIN;
    // 8388609.0F = 2^23 + 1 (ULP=1, odd): float+0.5F ties to even 8388610.0F; double+0.49999999D casts to 8388609.0F.
    private static final float PRECISION_START = 8388609.0F;
    private static final double PRECISION_STEP = 0.49999999D / 0.6D;

    @Override
    public String questionId() {
        return "Q0698";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        final int[] levelCalls = new int[]{0};
        final int[] extinguishSounds = new int[]{0};
        final boolean[] allowExtinguish = new boolean[]{true};
        FireProbePig pig = new FireProbePig(level) {
            @Override
            public boolean canFluidExtinguish(FluidType type) {
                return allowExtinguish[0] && super.canFluidExtinguish(type);
            }

            @Override
            protected void playEntityOnFireExtinguishedSound() {
                extinguishSounds[0]++;
            }

            @Override
            public Level level() {
                levelCalls[0]++;
                return super.level();
            }
        };
        pig.setInvulnerable(true);
        pig.setNoAi(true);
        pig.setNoGravity(true);

        try {
            // Case 1 (#8.1 + #9.3): Precision rounding difference on moveDist + level() call count.
            // Run in open air before building the 1-block tank walls so the full PRECISION_STEP is traveled.
            buildTankWalls(level, Blocks.AIR.defaultBlockState());
            setTankInterior(level, Blocks.AIR.defaultBlockState());
            pig.setPos(CENTER.getX() + 0.5D, CENTER.getY(), CENTER.getZ() + 0.5D);
            pig.setOnGround(true);
            pig.setRemainingFireTicks(0);
            pig.walkDist = PRECISION_START;
            pig.moveDist = PRECISION_START;
            pig.flyDist = PRECISION_START;
            levelCalls[0] = 0;
            pig.move(MoverType.SELF, new Vec3(PRECISION_STEP, 0.0D, 0.0D));
            JsonObject precisionOut = new JsonObject();
            precisionOut.addProperty("case", "precision_move");
            precisionOut.addProperty("walkDist", NbtJson.f(pig.walkDist));
            precisionOut.addProperty("moveDist", NbtJson.f(pig.moveDist));
            precisionOut.addProperty("flyDist", NbtJson.f(pig.flyDist));
            precisionOut.addProperty("levelCalls", levelCalls[0]);
            ctx.recordReturn("Entity.move", precisionOut);

            buildTankWalls(level, Blocks.STONE.defaultBlockState());

            // Case 2 (#9.1 + #9.2 true): On fire inside TEST_EXTINGUISH_FLUID -> extinguished on Forge, stays burning on revert.
            BlockState extFluid = TestMod.TEST_EXTINGUISH_FLUID_BLOCK.get().defaultBlockState();
            runFireCase(ctx, level, pig, allowExtinguish, extinguishSounds, extFluid, "extinguish_fluid_allowed", true);

            // Case 3 (#9.1 + #9.2 false): canFluidExtinguish returns false -> stays burning.
            runFireCase(ctx, level, pig, allowExtinguish, extinguishSounds, extFluid, "extinguish_fluid_denied", false);

            // Case 4: Vanilla water covers isInWaterRainOrBubble() branch (branch#37/#41 taken).
            runFireCase(ctx, level, pig, allowExtinguish, extinguishSounds, Blocks.WATER.defaultBlockState(), "vanilla_water", false);
        } finally {
            setTankInterior(level, Blocks.AIR.defaultBlockState());
            buildTankWalls(level, Blocks.AIR.defaultBlockState());
            pig.clearFire();
            pig.discard();
        }
    }

    private static void runFireCase(ScenarioContext ctx, ServerLevel level, FireProbePig pig,
                                    boolean[] allowExtinguish, int[] extinguishSounds,
                                    BlockState fill, String caseName, boolean allow) {
        allowExtinguish[0] = allow;
        extinguishSounds[0] = 0;
        setTankInterior(level, fill);
        pig.setPos(CENTER.getX() + 0.5D, CENTER.getY(), CENTER.getZ() + 0.5D);
        pig.setOnGround(false);
        pig.setRemainingFireTicks(100);
        pig.markWasOnFire();
        pig.baseTick();
        extinguishSounds[0] = 0;
        pig.setRemainingFireTicks(100);
        pig.markWasOnFire();
        pig.move(MoverType.SELF, new Vec3(0.1D, 0.0D, 0.0D));

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("fireTicksAfter", pig.getRemainingFireTicks());
        out.addProperty("onFireAfter", pig.isOnFire());
        out.addProperty("extinguishSounds", extinguishSounds[0]);
        ctx.recordReturn("Entity.move", out);
        pig.clearFire();
    }

    private static void setTankInterior(ServerLevel level, BlockState state) {
        level.setBlock(CENTER, state, Block.UPDATE_CLIENTS);
        level.setBlock(CENTER.above(), state, Block.UPDATE_CLIENTS);
    }

    private static void buildTankWalls(ServerLevel level, BlockState wall) {
        for (int dy = 0; dy <= 1; dy++) {
            level.setBlock(CENTER.offset(1, dy, 0), wall, Block.UPDATE_CLIENTS);
            level.setBlock(CENTER.offset(-1, dy, 0), wall, Block.UPDATE_CLIENTS);
            level.setBlock(CENTER.offset(0, dy, 1), wall, Block.UPDATE_CLIENTS);
            level.setBlock(CENTER.offset(0, dy, -1), wall, Block.UPDATE_CLIENTS);
        }
    }

    private static class FireProbePig extends Pig {
        FireProbePig(Level level) {
            super(EntityType.PIG, level);
        }

        void markWasOnFire() {
            this.wasOnFire = true;
        }
    }
}
