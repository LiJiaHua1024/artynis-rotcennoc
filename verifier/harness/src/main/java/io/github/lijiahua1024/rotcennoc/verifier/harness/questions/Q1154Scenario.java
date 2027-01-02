package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.ReportedException;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraftforge.common.ForgeConfig;
import net.minecraftforge.server.timings.ForgeTimings;
import net.minecraftforge.server.timings.TimeTracker;

/**
 * Q1154: {@code net/minecraft/world/level/Level#m_46653_} (guardEntityTick).
 *
 * <p>Covers all 3 changes in {@code patches/net/minecraft/world/level/Level.java.patch#7}:
 * <ul>
 *   <li>#7.1: {@code TimeTracker.ENTITY_UPDATE.trackStart(entity)}</li>
 *   <li>#7.2: {@code if (ForgeConfig.SERVER.removeErroringEntities.get()) { ... entity.discard(); } else}</li>
 *   <li>#7.3: {@code TimeTracker.ENTITY_UPDATE.trackEnd(entity)} in {@code finally}</li>
 * </ul>
 */
public final class Q1154Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1154";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        boolean origRemove = ForgeConfig.SERVER.removeErroringEntities.get();
        TimeTracker.ENTITY_UPDATE.reset();
        try {
            // Case 1 (#7.1 + #7.3): normal tick with TimeTracker enabled records entity entry (never record raw ns).
            Pig tracked = new Pig(EntityType.PIG, level);
            try {
                TimeTracker.ENTITY_UPDATE.enable(60);
                level.guardEntityTick(e -> {}, tracked);
                JsonObject out = new JsonObject();
                out.addProperty("case", "time_tracker_normal");
                out.addProperty("trackedEntityPresent", containsEntity(tracked));
                ctx.recordReturn("Level.guardEntityTick", out);
            } finally {
                TimeTracker.ENTITY_UPDATE.reset();
                tracked.discard();
            }

            // Case 2 (#7.2 taken + #7.1 + #7.3): throwing entity removed when removeErroringEntities == true.
            Pig removedOnError = new Pig(EntityType.PIG, level);
            try {
                ForgeConfig.SERVER.removeErroringEntities.set(true);
                TimeTracker.ENTITY_UPDATE.enable(60);
                boolean threw = false;
                try {
                    level.guardEntityTick(e -> {
                        throw new IllegalStateException("q1154_remove_boom");
                    }, removedOnError);
                } catch (ReportedException ex) {
                    threw = true;
                }
                JsonObject out = new JsonObject();
                out.addProperty("case", "error_removed");
                out.addProperty("threw", threw);
                out.addProperty("entityRemoved", removedOnError.isRemoved());
                out.addProperty("trackedEntityPresent", containsEntity(removedOnError));
                ctx.recordReturn("Level.guardEntityTick", out);
            } finally {
                TimeTracker.ENTITY_UPDATE.reset();
                removedOnError.discard();
            }

            // Case 3 (#7.2 notTaken): throwing entity rethrows ReportedException when removeErroringEntities == false.
            Pig keptOnError = new Pig(EntityType.PIG, level);
            try {
                ForgeConfig.SERVER.removeErroringEntities.set(false);
                boolean threwReported = false;
                try {
                    level.guardEntityTick(e -> {
                        throw new IllegalStateException("q1154_throw_boom");
                    }, keptOnError);
                } catch (ReportedException ex) {
                    threwReported = true;
                }
                JsonObject out = new JsonObject();
                out.addProperty("case", "error_rethrow");
                out.addProperty("threwReported", threwReported);
                out.addProperty("entityRemoved", keptOnError.isRemoved());
                ctx.recordReturn("Level.guardEntityTick", out);
            } finally {
                keptOnError.discard();
            }
        } finally {
            TimeTracker.ENTITY_UPDATE.reset();
            ForgeConfig.SERVER.removeErroringEntities.set(origRemove);
        }
    }

    private static boolean containsEntity(Entity target) {
        for (ForgeTimings<Entity> timing : TimeTracker.ENTITY_UPDATE.getTimingData()) {
            if (timing.getObject() != null && timing.getObject().get() == target) {
                return true;
            }
        }
        return false;
    }
}
