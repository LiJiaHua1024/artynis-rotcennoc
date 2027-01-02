package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.vehicle.MinecartChest;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.common.util.LazyOptional;
import net.minecraftforge.items.IItemHandler;

/**
 * Q0678: {@code net/minecraft/world/entity/Entity#m_142687_} (remove).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/Entity.java.patch#6.1}:
 * calling {@code this.invalidateCaps()} on entity removal.
 */
public final class Q0678Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0678";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        MinecartChest cart = new MinecartChest(
                level, QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
        LazyOptional<IItemHandler> cap = cart.getCapability(ForgeCapabilities.ITEM_HANDLER);
        boolean beforePresent = cap.isPresent();
        cart.remove(Entity.RemovalReason.DISCARDED);
        boolean afterPresent = cap.isPresent();
        JsonObject out = new JsonObject();
        out.addProperty("beforePresent", beforePresent);
        out.addProperty("afterPresent", afterPresent);
        ctx.recordReturn("Entity.remove", out);
    }
}
