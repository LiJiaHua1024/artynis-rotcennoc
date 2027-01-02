package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestBedBlock;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Q0746: {@code net/minecraft/world/entity/LivingEntity#m_5796_} (stopSleeping).
 *
 * <p>Covers both changes in {@code patches/net/minecraft/world/entity/LivingEntity.java.patch#59}:
 * <ul>
 *   <li>#59.2: {@code blockstate.isBed(level, pos, this)}</li>
 *   <li>#59.3: {@code blockstate.setBedOccupied(level, pos, this, false)}</li>
 * </ul>
 */
public final class Q0746Scenario implements QuestionScenario {
    private static final BlockPos BED_POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q0746";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        QuestionArena.clearArena(level);
        Pig pig = new Pig(EntityType.PIG, level);
        final String[] currentCase = new String[]{""};

        try (QuestionArena.TestHookScope hooks = QuestionArena.testHooks(ctx, () -> currentCase[0])) {
            // Case 1 (#59.2 + #59.3): custom non-BedBlock TestBedBlock.
            currentCase[0] = "test_bed_block";
            BlockState customBed = TestMod.TEST_BED_BLOCK.get().defaultBlockState()
                    .setValue(TestBedBlock.OCCUPIED, true);
            level.setBlock(BED_POS, customBed, 3);
            pig.setSleepingPos(BED_POS);
            pig.stopSleeping();
            JsonObject out1 = new JsonObject();
            out1.addProperty("case", currentCase[0]);
            out1.addProperty("occupiedAfter", level.getBlockState(BED_POS).getValue(TestBedBlock.OCCUPIED));
            out1.addProperty("sleepingPosCleared", pig.getSleepingPos().isEmpty());
            ctx.recordReturn("LivingEntity.stopSleeping", out1);

            // Case 2: vanilla BedBlock.
            currentCase[0] = "vanilla_red_bed";
            BlockState redBed = Blocks.RED_BED.defaultBlockState().setValue(BedBlock.OCCUPIED, true);
            level.setBlock(BED_POS, redBed, 3);
            pig.setSleepingPos(BED_POS);
            pig.stopSleeping();
            JsonObject out2 = new JsonObject();
            out2.addProperty("case", currentCase[0]);
            out2.addProperty("occupiedAfter", level.getBlockState(BED_POS).getValue(BedBlock.OCCUPIED));
            out2.addProperty("sleepingPosCleared", pig.getSleepingPos().isEmpty());
            ctx.recordReturn("LivingEntity.stopSleeping", out2);

            // Case 3: non-bed block (notTaken branch).
            currentCase[0] = "stone_not_bed";
            level.setBlock(BED_POS, Blocks.STONE.defaultBlockState(), 3);
            pig.setSleepingPos(BED_POS);
            pig.stopSleeping();
            JsonObject out3 = new JsonObject();
            out3.addProperty("case", currentCase[0]);
            out3.addProperty("sleepingPosCleared", pig.getSleepingPos().isEmpty());
            ctx.recordReturn("LivingEntity.stopSleeping", out3);
        } finally {
            pig.clearSleepingPos();
            pig.discard();
            level.setBlock(BED_POS, Blocks.AIR.defaultBlockState(), 3);
            QuestionArena.clearArena(level);
        }
    }
}
