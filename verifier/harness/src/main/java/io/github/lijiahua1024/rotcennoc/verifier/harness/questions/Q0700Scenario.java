package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraftforge.event.entity.EntityMountEvent;

/**
 * Q0700: {@code net/minecraft/world/entity/Entity#m_7998_} (startRiding).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/Entity.java.patch#23.1}:
 * {@code if (!ForgeEventFactory.canMountEntity(this, vehicle, true)) return false;}.
 */
public final class Q0700Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0700";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Boat boat = EntityType.BOAT.create(level);
        Pig pig = EntityType.PIG.create(level);
        if (boat == null || pig == null) {
            throw new IllegalStateException("Failed to create Boat or Pig");
        }
        double x = QuestionArena.ORIGIN.getX() + 0.5;
        double y = QuestionArena.ORIGIN.getY();
        double z = QuestionArena.ORIGIN.getZ() + 0.5;
        boat.setPos(x, y, z);
        boat.setNoGravity(true);
        pig.setPos(x, y, z);
        pig.setNoAi(true);
        pig.setNoGravity(true);
        level.addFreshEntity(boat);
        level.addFreshEntity(pig);

        final String[] currentCase = new String[]{""};
        final boolean[] cancelMount = new boolean[]{false};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((EntityMountEvent event) -> {
                if (event.getEntityMounting() != pig || !event.isMounting()) {
                    return;
                }
                if (cancelMount[0]) {
                    event.setCanceled(true);
                }
                JsonObject data = new JsonObject();
                data.addProperty("case", currentCase[0]);
                data.addProperty("isMounting", event.isMounting());
                data.addProperty("vehicleType",
                        event.getEntityBeingMounted() == null
                                ? "null"
                                : BuiltInRegistries.ENTITY_TYPE.getKey(event.getEntityBeingMounted().getType()).toString());
                data.addProperty("canceled", event.isCanceled());
                ctx.recordEvent("EntityMountEvent", data);
            });

            // Case 1: Event cancels normal mount -> returns false and pig stays dismounted.
            runCase(ctx, currentCase, cancelMount, pig, boat, "mount_canceled_no_force", true, false);

            // Case 2: Event cancels forced mount -> still blocked by Forge event check.
            runCase(ctx, currentCase, cancelMount, pig, boat, "mount_canceled_forced", true, true);

            // Case 3: Event allows normal mount -> returns true and pig mounts the boat.
            runCase(ctx, currentCase, cancelMount, pig, boat, "mount_allowed_no_force", false, false);
        } finally {
            cancelMount[0] = false;
            if (pig.isPassenger()) {
                pig.stopRiding();
            }
            if (!pig.isRemoved()) {
                pig.discard();
            }
            if (!boat.isRemoved()) {
                boat.discard();
            }
        }
    }

    private static void runCase(ScenarioContext ctx, String[] currentCase, boolean[] cancelMount,
                                Pig pig, Boat boat, String caseName, boolean cancel, boolean force) {
        cancelMount[0] = false;
        currentCase[0] = "reset";
        if (pig.isPassenger()) {
            pig.stopRiding();
        }
        currentCase[0] = caseName;
        cancelMount[0] = cancel;
        boolean started = pig.startRiding(boat, force);

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("force", force);
        out.addProperty("returned", started);
        out.addProperty("isPassenger", pig.isPassenger());
        ctx.recordReturn("Entity.startRiding", out);
    }
}
