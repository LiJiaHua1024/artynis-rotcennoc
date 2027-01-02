package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.vehicle.ChestBoat;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.common.util.LazyOptional;
import net.minecraftforge.items.IItemHandler;

import java.util.UUID;

/**
 * Q0971: {@code net/minecraft/world/entity/vehicle/ChestBoat#<init>}.
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/vehicle/ChestBoat.java.patch#1.1}:
 * initializing {@code itemHandler} capability and exposing {@code getCapability}, {@code invalidateCaps},
 * and {@code reviveCaps}.
 */
public final class Q0971Scenario implements QuestionScenario {
    private static final UUID BOAT_UUID = UUID.fromString("00000000-0000-4000-8000-000000000971");

    @Override
    public String questionId() {
        return "Q0971";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ChestBoat boat = new ChestBoat(EntityType.CHEST_BOAT, level);
        boat.setUUID(BOAT_UUID);
        try {
            JsonObject out = new JsonObject();
            out.add("initial", describe(boat.getCapability(ForgeCapabilities.ITEM_HANDLER, Direction.UP)));
            out.addProperty("energyPresent", boat.getCapability(ForgeCapabilities.ENERGY, null).isPresent());

            boat.invalidateCaps();
            out.addProperty("presentAfterInvalidate", boat.getCapability(ForgeCapabilities.ITEM_HANDLER, null).isPresent());

            boat.reviveCaps();
            out.add("afterRevive", describe(boat.getCapability(ForgeCapabilities.ITEM_HANDLER, null)));

            boat.discard();
            out.addProperty("presentAfterDiscard", boat.getCapability(ForgeCapabilities.ITEM_HANDLER, null).isPresent());
            ctx.recordReturn("ChestBoat.<init>", out);
        } finally {
            boat.discard();
        }
    }

    private static JsonObject describe(LazyOptional<IItemHandler> cap) {
        JsonObject obj = new JsonObject();
        obj.addProperty("present", cap.isPresent());
        cap.ifPresent(h -> obj.addProperty("slots", h.getSlots()));
        return obj;
    }
}
