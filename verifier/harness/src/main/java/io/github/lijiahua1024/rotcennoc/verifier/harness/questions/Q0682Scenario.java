package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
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
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/**
 * Q0682: {@code net/minecraft/world/entity/Entity#m_20272_} (collide).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/Entity.java.patch#11.1}:
 * uses {@code getStepHeight()} instead of {@code maxUpStep()}.
 */
public final class Q0682Scenario implements QuestionScenario {
    private static final BlockPos START = QuestionArena.ORIGIN;
    private static final BlockPos WALL = START.east();

    @Override
    public String questionId() {
        return "Q0682";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        level.setBlock(START.below(), Blocks.STONE.defaultBlockState(), 3);
        level.setBlock(WALL.below(), Blocks.STONE.defaultBlockState(), 3);
        level.setBlock(WALL, Blocks.STONE.defaultBlockState(), 3);
        level.setBlock(WALL.above(), Blocks.AIR.defaultBlockState(), 3);
        level.setBlock(WALL.above(2), Blocks.AIR.defaultBlockState(), 3);
        level.setBlock(START, Blocks.AIR.defaultBlockState(), 3);
        level.setBlock(START.above(), Blocks.AIR.defaultBlockState(), 3);
        try {
            // Case 1: maxUpStep=0, Forge getStepHeight()=1.5 -> steps up 1-block wall.
            TestablePig stepper = new TestablePig(level);
            try {
                stepper.setPos(START.getX() + 0.3D, START.getY(), START.getZ() + 0.5D);
                stepper.setOnGround(true);
                stepper.setMaxUpStep(0.0F);
                Vec3 before = stepper.position();
                stepper.move(MoverType.SELF, new Vec3(1.0D, 0.0D, 0.0D));
                record(ctx, "forge_step_height_override", stepper.position().subtract(before));
            } finally {
                stepper.discard();
            }

            // Case 2: ceiling limits vertical step-up clearance below stepHeight=1.5 (vec32.y < stepHeight).
            level.setBlock(START.above(2), Blocks.STONE.defaultBlockState(), 3);
            level.setBlock(WALL.above(2), Blocks.STONE.defaultBlockState(), 3);
            TestablePig ceilingStepper = new TestablePig(level);
            try {
                ceilingStepper.setPos(START.getX() + 0.3D, START.getY(), START.getZ() + 0.5D);
                ceilingStepper.setOnGround(true);
                ceilingStepper.setMaxUpStep(0.0F);
                Vec3 before = ceilingStepper.position();
                ceilingStepper.move(MoverType.SELF, new Vec3(1.0D, 0.0D, 0.0D));
                record(ctx, "ceiling_limited_step_up", ceilingStepper.position().subtract(before));
            } finally {
                ceilingStepper.discard();
                level.setBlock(START.above(2), Blocks.AIR.defaultBlockState(), 3);
                level.setBlock(WALL.above(2), Blocks.AIR.defaultBlockState(), 3);
            }

            // Case 3: vanilla Pig with maxUpStep=0 -> does not step up.
            Pig plain = new Pig(EntityType.PIG, level);
            try {
                plain.setPos(START.getX() + 0.3D, START.getY(), START.getZ() + 0.5D);
                plain.setOnGround(true);
                plain.setMaxUpStep(0.0F);
                Vec3 before = plain.position();
                plain.move(MoverType.SELF, new Vec3(1.0D, 0.0D, 0.0D));
                record(ctx, "zero_step_height", plain.position().subtract(before));
            } finally {
                plain.discard();
            }
        } finally {
            level.setBlock(WALL, Blocks.AIR.defaultBlockState(), 3);
        }
    }

    private static void record(ScenarioContext ctx, String caseName, Vec3 result) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("dx", NbtJson.d(result.x));
        out.addProperty("dy", NbtJson.d(result.y));
        out.addProperty("dz", NbtJson.d(result.z));
        ctx.recordReturn("Entity.collide", out);
    }

    private static final class TestablePig extends Pig {
        TestablePig(ServerLevel level) {
            super(EntityType.PIG, level);
        }

        @Override
        public float getStepHeight() {
            return 1.5F;
        }
    }
}
