package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraftforge.event.entity.EntityMountEvent;

import java.util.UUID;

/**
 * Q0694: {@code net/minecraft/world/entity/Entity#m_6038_} (removeVehicle).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/Entity.java.patch#24.1}:
 * {@code if (!ForgeEventFactory.canMountEntity(this, entity, false)) return;}.
 */
public final class Q0694Scenario implements QuestionScenario {
    private static final UUID VEHICLE_UUID = UUID.fromString("00000000-0000-4000-8000-000000000694");
    private static final UUID PASSENGER_UUID = UUID.fromString("00000000-0000-4000-8000-000000000695");

    @Override
    public String questionId() {
        return "Q0694";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Pig vehicle = spawnPig(level, VEHICLE_UUID);
        Pig passenger = spawnPig(level, PASSENGER_UUID);

        final String[] currentCase = new String[]{""};
        final boolean[] cancelDismount = new boolean[]{false};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((EntityMountEvent event) -> {
                if (event.getEntityMounting() != passenger || currentCase[0].isEmpty()) {
                    return;
                }
                if (event.isDismounting() && cancelDismount[0]) {
                    event.setCanceled(true);
                }
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("isMounting", event.isMounting());
                ev.addProperty("isDismounting", event.isDismounting());
                ev.addProperty("canceled", event.isCanceled());
                ctx.recordEvent("EntityMountEvent", ev);
            });

            // Case 1: no vehicle -> early skip.
            currentCase[0] = "no_vehicle";
            cancelDismount[0] = false;
            passenger.removeVehicle();
            recordState(ctx, currentCase[0], passenger, vehicle);

            // Mount before testing dismount cases.
            currentCase[0] = "";
            passenger.startRiding(vehicle, true);

            // Case 2: dismount canceled -> stays mounted on Forge, dismounted on reverted vanilla.
            currentCase[0] = "dismount_canceled";
            cancelDismount[0] = true;
            passenger.removeVehicle();
            recordState(ctx, currentCase[0], passenger, vehicle);

            // Case 3: dismount allowed -> detaches from vehicle.
            if (passenger.getVehicle() == null) {
                currentCase[0] = "";
                passenger.startRiding(vehicle, true);
            }
            currentCase[0] = "dismount_allowed";
            cancelDismount[0] = false;
            passenger.removeVehicle();
            recordState(ctx, currentCase[0], passenger, vehicle);
        } finally {
            passenger.discard();
            vehicle.discard();
        }
    }

    private static Pig spawnPig(ServerLevel level, UUID uuid) {
        Pig pig = new Pig(EntityType.PIG, level);
        pig.setUUID(uuid);
        pig.setNoAi(true);
        pig.setNoGravity(true);
        pig.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
        level.addFreshEntity(pig);
        return pig;
    }

    private static void recordState(ScenarioContext ctx, String caseName, Pig passenger, Pig vehicle) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("stillRiding", passenger.getVehicle() == vehicle);
        ctx.recordReturn("Entity.removeVehicle", out);
    }
}
