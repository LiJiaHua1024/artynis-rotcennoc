package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.Level;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.living.LivingDropsEvent;

/**
 * Q0756: {@code net/minecraft/world/entity/LivingEntity#m_6667_} (die).
 *
 * <p>Covers {@code LivingEntity.java.patch#24.1}:
 * {@code if (ForgeHooks.onLivingDeath(this, source)) return;}.
 */
public final class Q0756Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0756";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        final String[] currentCase = new String[]{""};
        final boolean[] cancelDeath = new boolean[]{false};
        final Pig[] activePig = new Pig[]{null};
        final int[] dropsCount = new int[]{0};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((LivingDeathEvent event) -> {
                if (activePig[0] == null || event.getEntity() != activePig[0]) {
                    return;
                }
                if (cancelDeath[0]) {
                    event.setCanceled(true);
                }
                JsonObject data = new JsonObject();
                data.addProperty("case", currentCase[0]);
                data.addProperty("canceled", event.isCanceled());
                ctx.recordEvent("LivingDeathEvent", data);
            });

            events.on((LivingDropsEvent event) -> {
                if (activePig[0] == null || event.getEntity() != activePig[0]) {
                    return;
                }
                dropsCount[0]++;
                JsonObject data = new JsonObject();
                data.addProperty("case", currentCase[0]);
                data.addProperty("dropEntities", event.getDrops().size());
                ctx.recordEvent("LivingDropsEvent", data);
            });

            runCase(level, ctx, currentCase, cancelDeath, activePig, dropsCount, "allowed", false);
            runCase(level, ctx, currentCase, cancelDeath, activePig, dropsCount, "canceled", true);
        } finally {
            activePig[0] = null;
            clearDrops(level);
        }
    }

    private static void runCase(ServerLevel level, ScenarioContext ctx,
                                String[] currentCase, boolean[] cancelDeath,
                                Pig[] activePig, int[] dropsCount,
                                String caseName, boolean cancel) {
        ExposedPig pig = new ExposedPig(level);
        pig.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
        pig.setNoAi(true);
        pig.setNoGravity(true);
        level.addFreshEntity(pig);

        currentCase[0] = caseName;
        cancelDeath[0] = cancel;
        activePig[0] = pig;
        dropsCount[0] = 0;
        try {
            pig.die(level.damageSources().generic());
            JsonObject out = new JsonObject();
            out.addProperty("case", caseName);
            out.addProperty("deadFlag", pig.isDeadFlag());
            out.addProperty("dropsEvents", dropsCount[0]);
            ctx.recordReturn("LivingEntity.die", out);
        } finally {
            activePig[0] = null;
            pig.discard();
            clearDrops(level);
        }
    }

    private static void clearDrops(ServerLevel level) {
        for (ItemEntity item : level.getEntitiesOfClass(ItemEntity.class, QuestionArena.ARENA_BOX)) {
            item.discard();
        }
    }

    private static final class ExposedPig extends Pig {
        ExposedPig(Level level) {
            super(EntityType.PIG, level);
        }

        boolean isDeadFlag() {
            return this.dead;
        }
    }
}
