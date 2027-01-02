package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Marker;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;

import java.util.UUID;

/**
 * Q0576: {@code net/minecraft/server/level/ServerLevel#m_8872_} (addEntity).
 *
 * <p>Covers {@code patches/net/minecraft/server/level/ServerLevel.java.patch#13.1}:
 * calling {@code entity.onAddedToWorld()} when {@code entityManager.addNewEntity(entity)} returns {@code true}.
 */
public final class Q0576Scenario implements QuestionScenario {
    private static final UUID VALID_UUID = UUID.fromString("00000000-0000-4000-8000-000000000576");
    private static final UUID CANCELED_UUID = UUID.fromString("00000000-0000-4000-8000-000000000577");
    private static final UUID REMOVED_UUID = UUID.fromString("00000000-0000-4000-8000-000000000578");

    @Override
    public String questionId() {
        return "Q0576";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Marker valid = new Marker(EntityType.MARKER, level);
        valid.setUUID(VALID_UUID);
        valid.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);

        Marker dup = new Marker(EntityType.MARKER, level);
        dup.setUUID(VALID_UUID);
        dup.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);

        Marker canceled = new Marker(EntityType.MARKER, level);
        canceled.setUUID(CANCELED_UUID);
        canceled.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);

        Marker removed = new Marker(EntityType.MARKER, level);
        removed.setUUID(REMOVED_UUID);
        removed.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
        removed.discard();

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((EntityJoinLevelEvent event) -> {
                if (event.getEntity() == canceled) {
                    event.setCanceled(true);
                }
            });

            recordCase(ctx, "add_valid", level.addFreshEntity(valid), valid);
            recordCase(ctx, "add_duplicate_uuid", level.addFreshEntity(dup), dup);
            recordCase(ctx, "add_canceled", level.addFreshEntity(canceled), canceled);
            recordCase(ctx, "add_already_removed", level.addFreshEntity(removed), removed);
        } finally {
            valid.discard();
            dup.discard();
            canceled.discard();
            removed.discard();
        }
    }

    private static void recordCase(ScenarioContext ctx, String caseName, boolean added, Marker marker) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("added", added);
        out.addProperty("isAddedToWorld", marker.isAddedToWorld());
        ctx.recordReturn("ServerLevel.addEntity", out);
    }
}
