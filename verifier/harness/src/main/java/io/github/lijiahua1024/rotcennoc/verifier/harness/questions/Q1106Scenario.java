package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraftforge.common.crafting.StrictNBTIngredient;

/**
 * Q1106: {@code net/minecraft/world/item/crafting/Ingredient#m_43940_} (fromNetwork).
 *
 * <p>Covers {@code patches/net/minecraft/world/item/crafting/Ingredient.java.patch#5.1}:
 * {@code var size = buf.readVarInt(); if (size == -1) return CraftingHelper.getIngredient(...);}.
 */
public final class Q1106Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1106";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ItemStack plainStick = new ItemStack(Items.STICK);
        ItemStack taggedStick = new ItemStack(Items.STICK);
        taggedStick.getOrCreateTag().putInt("q1106_marker", 42);
        ItemStack apple = new ItemStack(Items.APPLE);
        ItemStack bread = new ItemStack(Items.BREAD);
        ItemStack stone = new ItemStack(Items.STONE);

        // Case 1 (notTaken branch): standard vanilla ingredient with 2 items.
        recordRoundTrip(ctx, "vanilla_two_items", Ingredient.of(Items.APPLE, Items.BREAD),
                apple, bread, stone);

        // Case 2 (notTaken branch): empty vanilla ingredient (size == 0).
        recordRoundTrip(ctx, "vanilla_empty", Ingredient.EMPTY,
                apple, plainStick, stone);

        // Case 3 (taken branch): Forge custom ingredient (size == -1 marker + serializer id).
        recordRoundTrip(ctx, "forge_strict_nbt", StrictNBTIngredient.of(taggedStick),
                taggedStick, plainStick, apple);
    }

    private static void recordRoundTrip(ScenarioContext ctx, String caseName, Ingredient source,
                                        ItemStack probeA, ItemStack probeB, ItemStack probeC) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        try {
            source.toNetwork(buf);
            Ingredient parsed = Ingredient.fromNetwork(buf);
            out.add("thrown", JsonNull.INSTANCE);
            out.addProperty("isEmpty", parsed.isEmpty());
            out.addProperty("isVanilla", parsed.isVanilla());
            out.addProperty("matchA", parsed.test(probeA));
            out.addProperty("matchB", parsed.test(probeB));
            out.addProperty("matchC", parsed.test(probeC));
        } catch (RuntimeException ex) {
            out.addProperty("thrown", ex.getClass().getName());
        } finally {
            if (buf.refCnt() > 0) {
                buf.release();
            }
        }
        ctx.recordReturn("Ingredient.fromNetwork", out);
    }
}
