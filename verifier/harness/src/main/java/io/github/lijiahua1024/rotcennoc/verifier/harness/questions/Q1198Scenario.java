package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1198: {@code net/minecraft/world/level/block/Block#m_5456_} (asItem).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/Block.java.patch#11.1}:
 * resolves the cached item through {@code ForgeRegistries.ITEMS.getDelegateOrThrow(item).get()}.
 */
public final class Q1198Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_BLOCK_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1198_block");
    private static final ResourceLocation DELAYED_ITEM_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1198_delayed_item");

    @Override
    public String questionId() {
        return "Q1198";
    }

    @Override
    @SuppressWarnings("unchecked")
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        // Case 1: registered vanilla block -> returns its registered item.
        Item stoneItem = Blocks.STONE.asItem();
        JsonObject regOut = new JsonObject();
        regOut.addProperty("case", "registered_stone");
        regOut.addProperty("item", BuiltInRegistries.ITEM.getKey(stoneItem).toString());
        regOut.addProperty("isStoneItem", stoneItem == Items.STONE);
        ctx.recordReturn("Block.asItem", regOut);

        // Case 2: block mapped in Item.BY_BLOCK to an item constructed while unfrozen but not yet registered.
        // Forge throws IllegalArgumentException from getDelegateOrThrow; reverted vanilla returns the item.
        // Register the item in finally so re-freezing BuiltInRegistries.ITEM leaves no unbound intrusive holder.
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;

        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        builtinItems.unfreeze();
        itemReg.unfreeze();
        Block customBlock = null;
        Item delayedItem = null;
        try {
            Block existingBlock = ForgeRegistries.BLOCKS.getValue(CUSTOM_BLOCK_ID);
            if (ForgeRegistries.BLOCKS.containsKey(CUSTOM_BLOCK_ID) && existingBlock != null) {
                customBlock = existingBlock;
            } else {
                customBlock = new Block(BlockBehaviour.Properties.copy(Blocks.STONE));
                blockReg.register(CUSTOM_BLOCK_ID, customBlock);
            }
            if (!ForgeRegistries.ITEMS.containsKey(DELAYED_ITEM_ID)) {
                delayedItem = new Item(new Item.Properties());
                Item.BY_BLOCK.put(customBlock, delayedItem);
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
            }
        } finally {
            if (customBlock != null) {
                Item.BY_BLOCK.remove(customBlock);
            }
            if (delayedItem != null) {
                itemReg.register(DELAYED_ITEM_ID, delayedItem);
            }
            itemReg.freeze();
            builtinItems.freeze();
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }
}
