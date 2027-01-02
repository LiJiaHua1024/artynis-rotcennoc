package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;

/**
 * Q1198: {@code net/minecraft/world/level/block/Block#m_5456_} (asItem).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/Block.java.patch#11.1}:
 * resolves the cached item through {@code ForgeRegistries.ITEMS.getDelegateOrThrow(item).get()}.
 */
public final class Q1198Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1198";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        // Case 1: registered vanilla block -> returns its registered item.
        Item stoneItem = Blocks.STONE.asItem();
        JsonObject regOut = new JsonObject();
        regOut.addProperty("case", "registered_stone");
        regOut.addProperty("item", BuiltInRegistries.ITEM.getKey(stoneItem).toString());
        regOut.addProperty("isStoneItem", stoneItem == Items.STONE);
        ctx.recordReturn("Block.asItem", regOut);

        // Case 2: block mapped in Item.BY_BLOCK to an unregistered item -> Forge throws IllegalArgumentException
        // from getDelegateOrThrow, whereas reverted vanilla returns the unregistered item directly.
        Block customBlock = new Block(BlockBehaviour.Properties.copy(Blocks.STONE));
        Item unregisteredItem = new Item(new Item.Properties());
        Item.BY_BLOCK.put(customBlock, unregisteredItem);
        try {
            boolean threw = false;
            String errorClass = "none";
            try {
                customBlock.asItem();
            } catch (IllegalArgumentException e) {
                threw = true;
                errorClass = e.getClass().getSimpleName();
            }
            JsonObject unregOut = new JsonObject();
            unregOut.addProperty("case", "unregistered_item_delegate");
            unregOut.addProperty("threw", threw);
            unregOut.addProperty("errorClass", errorClass);
            ctx.recordReturn("Block.asItem", unregOut);
        } finally {
            Item.BY_BLOCK.remove(customBlock);
        }
    }
}
