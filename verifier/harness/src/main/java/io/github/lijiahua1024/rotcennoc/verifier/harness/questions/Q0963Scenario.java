package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.vehicle.MinecartChest;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.common.util.LazyOptional;
import net.minecraftforge.items.IItemHandler;

/**
 * Q0963: {@code net/minecraft/world/entity/vehicle/AbstractMinecartContainer#<init>}.
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/vehicle/AbstractMinecartContainer.java.patch#2.1}:
 * initializing {@code itemHandler} {@link LazyOptional} and exposing {@link ForgeCapabilities#ITEM_HANDLER}.
 */
public final class Q0963Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0963";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        MinecartChest cart = new MinecartChest(EntityType.CHEST_MINECART, level);
        try {
            cart.setItem(0, new ItemStack(Items.GOLD_INGOT, 5));
            JsonObject out = new JsonObject();
            try {
                LazyOptional<IItemHandler> cap = cart.getCapability(ForgeCapabilities.ITEM_HANDLER, null);
                out.addProperty("threwOnInit", false);
                out.addProperty("presentInitially", cap.isPresent());
                int count = cap.map(h -> h.getStackInSlot(0).getCount()).orElse(-1);
                out.addProperty("slot0Count", count);
                out.addProperty("otherCapPresent", cart.getCapability(ForgeCapabilities.FLUID_HANDLER, null).isPresent());

                cart.invalidateCaps();
                out.addProperty("presentAfterInvalidate", cap.isPresent());

                cart.reviveCaps();
                out.addProperty("presentAfterRevive", cart.getCapability(ForgeCapabilities.ITEM_HANDLER, null).isPresent());
            } catch (NullPointerException ex) {
                out.addProperty("threwOnInit", true);
            }
            ctx.recordReturn("AbstractMinecartContainer.<init>", out);
        } finally {
            cart.discard();
        }
    }
}
