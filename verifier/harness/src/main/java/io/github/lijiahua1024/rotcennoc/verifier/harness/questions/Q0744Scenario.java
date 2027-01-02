package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraftforge.event.entity.player.SleepingLocationCheckEvent;
import net.minecraftforge.eventbus.api.Event;

/**
 * Q0744: {@code net/minecraft/world/entity/LivingEntity#m_21334_} (checkBedExists).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/LivingEntity.java.patch#59.1}
 * (including {@code lambda$checkBedExists$9}): calling
 * {@code ForgeEventFactory.fireSleepingLocationCheck(this, pos)} instead of
 * {@code instanceof BedBlock}.
 */
public final class Q0744Scenario implements QuestionScenario {
    private static final BlockPos BED_POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q0744";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Villager sleeper = EntityType.VILLAGER.create(level);
        if (sleeper == null) {
            throw new IllegalStateException("Failed to create Villager");
        }
        sleeper.setPos(BED_POS.getX() + 0.5, BED_POS.getY(), BED_POS.getZ() + 0.5);
        sleeper.setNoAi(true);
        sleeper.setNoGravity(true);

        final String[] currentCase = new String[]{""};
        final Event.Result[] forcedResult = new Event.Result[]{Event.Result.DEFAULT};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((SleepingLocationCheckEvent event) -> {
                if (event.getEntity() != sleeper) {
                    return;
                }
                event.setResult(forcedResult[0]);
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("result", event.getResult().name());
                ctx.recordEvent("SleepingLocationCheckEvent", ev);
            });

            BlockState testBed = TestMod.TEST_BED_BLOCK.get().defaultBlockState();
            BlockState vanillaBed = Blocks.RED_BED.defaultBlockState()
                    .setValue(BedBlock.FACING, Direction.NORTH)
                    .setValue(BedBlock.PART, BedPart.HEAD);
            BlockState stone = Blocks.STONE.defaultBlockState();

            runCase(ctx, level, sleeper, currentCase, forcedResult, "test_bed_default", testBed, Event.Result.DEFAULT);
            runCase(ctx, level, sleeper, currentCase, forcedResult, "vanilla_bed_deny", vanillaBed, Event.Result.DENY);
            runCase(ctx, level, sleeper, currentCase, forcedResult, "stone_allow", stone, Event.Result.ALLOW);
            runCase(ctx, level, sleeper, currentCase, forcedResult, "stone_default", stone, Event.Result.DEFAULT);
        } finally {
            sleeper.stopSleeping();
            sleeper.discard();
            level.setBlock(BED_POS, Blocks.AIR.defaultBlockState(), 3);
        }
    }

    private static void runCase(ScenarioContext ctx, ServerLevel level, Villager sleeper,
                                String[] currentCase, Event.Result[] forcedResult,
                                String caseName, BlockState state, Event.Result result) {
        sleeper.stopSleeping();
        level.setBlock(BED_POS, state, 3);
        currentCase[0] = caseName;
        forcedResult[0] = result;
        sleeper.startSleeping(BED_POS);
        sleeper.tick();
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("stillSleeping", sleeper.isSleeping());
        ctx.recordReturn("LivingEntity.checkBedExists", out);
        sleeper.stopSleeping();
    }
}
