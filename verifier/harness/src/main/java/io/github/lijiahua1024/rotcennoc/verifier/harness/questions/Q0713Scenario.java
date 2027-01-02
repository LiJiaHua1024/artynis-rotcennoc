package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.monster.ZombifiedPiglin;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.event.entity.EntityStruckByLightningEvent;

import java.util.List;

/**
 * Q0713: {@code net/minecraft/world/entity/LightningBolt#m_8119_} (tick).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/LightningBolt.java.patch#3.1}:
 * {@code if (!ForgeEventFactory.onEntityStruckByLightning(entity, this)) entity.thunderHit(...)}.
 */
public final class Q0713Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0713";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        QuestionArena.clearArena(level);
        Difficulty savedDifficulty = server.getWorldData().getDifficulty();
        server.setDifficulty(Difficulty.NORMAL, true);
        try {
            runCase(level, "allow_strike", false, ctx);
            runCase(level, "cancel_strike", true, ctx);
        } finally {
            server.setDifficulty(savedDifficulty, true);
            clearFireAndMobs(level);
            QuestionArena.clearArena(level);
        }
    }

    private static void runCase(ServerLevel level, String caseName, boolean cancelEvent, ScenarioContext ctx) {
        BlockPos origin = QuestionArena.ORIGIN;
        Pig pig = new Pig(EntityType.PIG, level);
        pig.setPos(origin.getX() + 0.5, origin.getY(), origin.getZ() + 0.5);
        level.addFreshEntity(pig);

        LightningBolt bolt = new LightningBolt(EntityType.LIGHTNING_BOLT, level);
        bolt.setVisualOnly(false);
        bolt.setPos(origin.getX() + 0.5, origin.getY(), origin.getZ() + 0.5);

        final boolean[] eventFired = new boolean[]{false};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((EntityStruckByLightningEvent e) -> {
                if (e.getEntity() == pig && e.getLightning() == bolt) {
                    eventFired[0] = true;
                    if (cancelEvent) {
                        e.setCanceled(true);
                    }
                }
            });

            for (int i = 0; i < 6; i++) {
                bolt.tick();
                if (eventFired[0] && (cancelEvent || pig.isRemoved())) {
                    break;
                }
            }

            List<ZombifiedPiglin> piglins = level.getEntitiesOfClass(ZombifiedPiglin.class, QuestionArena.ARENA_BOX);
            JsonObject out = new JsonObject();
            out.addProperty("case", caseName);
            out.addProperty("difficulty", level.getDifficulty().getSerializedName());
            out.addProperty("eventFired", eventFired[0]);
            out.addProperty("pigRemoved", pig.isRemoved());
            out.addProperty("piglinSpawned", !piglins.isEmpty());
            ctx.recordReturn("LightningBolt.tick", out);
        } finally {
            pig.discard();
            bolt.discard();
            clearFireAndMobs(level);
        }
    }

    private static void clearFireAndMobs(ServerLevel level) {
        for (ZombifiedPiglin zp : level.getEntitiesOfClass(ZombifiedPiglin.class, QuestionArena.ARENA_BOX)) {
            zp.discard();
        }
        BlockPos origin = QuestionArena.ORIGIN;
        for (int dx = -2; dx <= 2; dx++) {
            for (int dy = 0; dy <= 2; dy++) {
                for (int dz = -2; dz <= 2; dz++) {
                    BlockPos p = origin.offset(dx, dy, dz);
                    if (level.getBlockState(p).is(Blocks.FIRE)) {
                        level.setBlock(p, Blocks.AIR.defaultBlockState(), 3);
                    }
                }
            }
        }
    }
}
