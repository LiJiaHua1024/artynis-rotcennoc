package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraftforge.common.crafting.CompoundIngredient;

/**
 * Q1104: {@code net/minecraft/world/item/crafting/Ingredient#m_43923_} (toNetwork).
 *
 * <p>Covers {@code patches/net/minecraft/world/item/crafting/Ingredient.java.patch#3.1}:
 * {@code if (!this.isVanilla()) { CraftingHelper.write(buf, this); return; }}.
 */
public final class Q1104Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1104";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Ingredient custom = CompoundIngredient.of(Ingredient.of(Items.STICK), Ingredient.of(Items.APPLE));
        Ingredient vanilla = Ingredient.of(Items.STICK);

        FriendlyByteBuf customBuf = new FriendlyByteBuf(Unpooled.buffer());
        FriendlyByteBuf vanillaBuf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            custom.toNetwork(customBuf);
            int customMarker = customBuf.readVarInt();
            String customSerializer = customMarker == -1 ? customBuf.readResourceLocation().toString() : "vanilla";

            vanilla.toNetwork(vanillaBuf);
            int vanillaCount = vanillaBuf.readVarInt();

            JsonObject out = new JsonObject();
            out.addProperty("customIsVanilla", custom.isVanilla());
            out.addProperty("customFirstVarInt", customMarker);
            out.addProperty("customSerializer", customSerializer);
            out.addProperty("vanillaIsVanilla", vanilla.isVanilla());
            out.addProperty("vanillaFirstVarInt", vanillaCount);
            ctx.recordReturn("Ingredient.toNetwork", out);
        } finally {
            customBuf.release();
            vanillaBuf.release();
        }
    }
}
