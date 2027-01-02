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
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.control.MoveControl;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraftforge.common.ForgeMod;

import java.util.UUID;

/**
 * Q0786: {@code net/minecraft/world/entity/ai/control/MoveControl#tick}.
 *
 * <p>Covers {@code MoveControl.java.patch#1.1}: using {@code this.mob.getStepHeight()}
 * (which includes {@link ForgeMod#STEP_HEIGHT_ADDITION}) instead of {@code this.mob.maxUpStep()}.
 */
public final class Q0786Scenario implements QuestionScenario {
    private static final BlockPos POS = QuestionArena.ORIGIN;
    private static final UUID STEP_BONUS_UUID = UUID.fromString("00000000-0000-4000-8000-000000000786");

    @Override
    public String questionId() {
        return "Q0786";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Pig pig = new Pig(EntityType.PIG, level);
        ExposedMoveControl control = new ExposedMoveControl(pig);
        AttributeInstance stepAttr = pig.getAttribute(ForgeMod.STEP_HEIGHT_ADDITION.get());
        AttributeModifier bonus = new AttributeModifier(
                STEP_BONUS_UUID, "q0786_step_bonus", 1.0D, AttributeModifier.Operation.ADDITION);

        try {
            clearPos(level);

            // Case 1: +1.0 step height bonus (getStepHeight=1.6, maxUpStep=0.6), d2=1.0, close horizontally.
            // Forge does NOT jump (1.0 <= 1.6); reverted vanilla jumps (1.0 > 0.6).
            if (stepAttr != null) {
                stepAttr.addTransientModifier(bonus);
            }
            runMoveTick(ctx, pig, control, "bonus_step_no_jump", 0.0D, 0.3D, 1.0D, 0.0D);

            // Case 2: +1.0 step height bonus, d2=2.0 (> 1.6), close horizontally -> jumps (d2 > stepHeight true, horiz true).
            runMoveTick(ctx, pig, control, "bonus_step_high_jump", 0.0D, 0.3D, 2.0D, 0.0D);

            // Case 3: +1.0 step height bonus, d2=2.0 (> 1.6), far horizontally -> no jump (horiz false).
            runMoveTick(ctx, pig, control, "bonus_step_far_horiz", 0.0D, 2.0D, 2.0D, 0.0D);

            if (stepAttr != null) {
                stepAttr.removeModifier(STEP_BONUS_UUID);
            }

            // Case 4: Standing inside a bottom stone slab (y=100.0 < maxY=100.5) -> jumps via voxelshape branch.
            level.setBlock(POS, Blocks.STONE_SLAB.defaultBlockState(), Block.UPDATE_CLIENTS);
            runMoveTick(ctx, pig, control, "slab_below_top_jump", 0.0D, 0.3D, 0.0D, 0.0D);

            // Case 5: Standing on top of bottom stone slab (y=100.5 >= maxY=100.5) -> no jump.
            runMoveTick(ctx, pig, control, "slab_at_top_no_jump", 0.5D, 0.3D, 0.0D, 0.0D);

            // Case 6: Standing at oak fence (BlockTags.FENCES) -> no jump.
            level.setBlock(POS, Blocks.OAK_FENCE.defaultBlockState(), Block.UPDATE_CLIENTS);
            runMoveTick(ctx, pig, control, "fence_no_jump", 0.0D, 0.3D, 0.0D, 0.0D);

            // Case 7: Standing at oak door (BlockTags.DOORS) -> no jump.
            level.setBlock(POS, Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER),
                    Block.UPDATE_CLIENTS);
            level.setBlock(POS.above(), Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER),
                    Block.UPDATE_CLIENTS);
            runMoveTick(ctx, pig, control, "door_no_jump", 0.0D, 0.3D, 0.0D, 0.0D);
        } finally {
            clearPos(level);
            if (stepAttr != null) {
                stepAttr.removeModifier(STEP_BONUS_UUID);
            }
            pig.discard();
        }
    }

    private static void clearPos(ServerLevel level) {
        level.setBlock(POS.above(), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        level.setBlock(POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
    }

    private static void runMoveTick(ScenarioContext ctx, Pig pig, ExposedMoveControl control, String caseName,
                                    double yOffset, double dx, double dy, double dz) {
        double startX = POS.getX() + 0.5D;
        double startY = POS.getY() + yOffset;
        double startZ = POS.getZ() + 0.5D;
        pig.setPos(startX, startY, startZ);
        pig.setYRot(0.0F);
        pig.setJumping(false);

        control.setWantedPosition(startX + dx, startY + dy, startZ + dz, 1.0D);
        control.tick();

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("vanillaMaxUpStep", NbtJson.f(pig.maxUpStep()));
        out.addProperty("forgeStepHeight", NbtJson.f(pig.getStepHeight()));
        out.addProperty("operation", control.operationName());
        ctx.recordReturn("MoveControl.tick", out);
    }

    private static final class ExposedMoveControl extends MoveControl {
        ExposedMoveControl(Mob mob) {
            super(mob);
        }

        String operationName() {
            return this.operation.name();
        }
    }
}
