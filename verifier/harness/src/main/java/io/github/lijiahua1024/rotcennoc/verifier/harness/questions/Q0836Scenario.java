package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.horse.Horse;
import net.minecraftforge.common.capabilities.ForgeCapabilities;

/**
 * Q0836: {@code net/minecraft/world/entity/animal/horse/AbstractHorse#m_30625_} (createInventory).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/animal/horse/AbstractHorse.java.patch#1.1}:
 * initializes {@code itemHandler} capability wrapper around the horse's inventory.
 */
public final class Q0836Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0836";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Horse horse = new Horse(EntityType.HORSE, level);
        try {
            boolean present = horse.getCapability(ForgeCapabilities.ITEM_HANDLER).isPresent();
            int slots = horse.getCapability(ForgeCapabilities.ITEM_HANDLER)
                    .map(h -> h.getSlots())
                    .orElse(-1);
            JsonObject out = new JsonObject();
            out.addProperty("capabilityPresent", present);
            out.addProperty("slots", slots);
            ctx.recordReturn("AbstractHorse.createInventory", out);
        } finally {
            horse.discard();
        }
    }
}
