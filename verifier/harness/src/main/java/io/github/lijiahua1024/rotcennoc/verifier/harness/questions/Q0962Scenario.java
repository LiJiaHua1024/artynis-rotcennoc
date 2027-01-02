package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.vehicle.MinecartChest;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.common.util.LazyOptional;
import net.minecraftforge.items.IItemHandler;

import java.util.UUID;

/**
 * Q0962: {@code net/minecraft/world/entity/vehicle/AbstractMinecartContainer#<init>}.
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/vehicle/AbstractMinecartContainer.java.patch#2.1}:
 * {@code itemHandler} capability exposure, {@code invalidateCaps}, and {@code reviveCaps}.
 */
public final class Q0962Scenario implements QuestionScenario {
    private static final UUID CART_UUID = UUID.fromString("00000000-0000-4000-8000-000000000962");

    @Override
    public String questionId() {
        return "Q0962";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        MinecartChest cart = new MinecartChest(
                level,
                QuestionArena.ORIGIN.getX() + 0.5,
                QuestionArena.ORIGIN.getY(),
                QuestionArena.ORIGIN.getZ() + 0.5);
        cart.setUUID(CART_UUID);
        try {
            LazyOptional<IItemHandler> aliveOpt = cart.getCapability(ForgeCapabilities.ITEM_HANDLER, null);
            boolean alivePresent = aliveOpt.isPresent();
            int insertedRemainder = -1;
            int extractedCount = -1;
            if (alivePresent) {
                IItemHandler handler = aliveOpt.orElseThrow(IllegalStateException::new);
                insertedRemainder = handler.insertItem(0, new ItemStack(Items.APPLE, 3), false).getCount();
                extractedCount = handler.extractItem(0, 2, false).getCount();
            }

            boolean energyPresent = cart.getCapability(ForgeCapabilities.ENERGY, null).isPresent();
            cart.invalidateCaps();
            boolean afterInvalidate = cart.getCapability(ForgeCapabilities.ITEM_HANDLER, null).isPresent();

            cart.reviveCaps();
            boolean afterRevive = cart.getCapability(ForgeCapabilities.ITEM_HANDLER, null).isPresent();

            cart.discard();
            boolean afterDiscard = cart.getCapability(ForgeCapabilities.ITEM_HANDLER, null).isPresent();

            JsonObject out = new JsonObject();
            out.addProperty("alivePresent", alivePresent);
            out.addProperty("insertedRemainder", insertedRemainder);
            out.addProperty("extractedCount", extractedCount);
            out.addProperty("energyPresent", energyPresent);
            out.addProperty("afterInvalidate", afterInvalidate);
            out.addProperty("afterRevive", afterRevive);
            out.addProperty("afterDiscard", afterDiscard);
            ctx.recordReturn("AbstractMinecartContainer.<init>", out);
        } finally {
            cart.discard();
        }
    }
}
