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
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1014: {@code net/minecraft/world/item/BlockItem#m_40614_} (getBlock).
 *
 * <p>Covers {@code patches/net/minecraft/world/item/BlockItem.java.patch#3.1}:
 * {@code return this.getBlockRaw() == null ? null : ForgeRegistries.BLOCKS.getDelegateOrThrow(this.getBlockRaw()).get();}.
 */
public final class Q1014Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1014";
    }

    @Override
    @SuppressWarnings("unchecked")
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        // Case 1: Registered vanilla BlockItem -> non-null delegate resolves to minecraft:stone.
        Block stoneBlock = ((BlockItem) Items.STONE).getBlock();
        JsonObject vanillaOut = new JsonObject();
        vanillaOut.addProperty("case", "vanilla_registered");
        vanillaOut.addProperty("isNull", stoneBlock == null);
        vanillaOut.addProperty("block", stoneBlock == null ? "null" : BuiltInRegistries.BLOCK.getKey(stoneBlock).toString());
        ctx.recordReturn("BlockItem.getBlock", vanillaOut);

        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;

        builtinBlocks.unfreeze();
        builtinItems.unfreeze();
        blockReg.unfreeze();
        itemReg.unfreeze();

        Block tempBlock = null;
        BlockItem unregBlockItem = null;
        BlockItem nullBlockItem = null;
        boolean tempBlockRegistered = false;
        ResourceLocation tempBlockId = nextUnusedBlockId();
        try {
            tempBlock = new Block(BlockBehaviour.Properties.copy(Blocks.STONE));
            unregBlockItem = new BlockItem(tempBlock, new Item.Properties());
            nullBlockItem = new BlockItem(null, new Item.Properties());

            // Case 2: Null raw block -> covers getBlockRaw() == null branch.
            Block nullResult = nullBlockItem.getBlock();
            JsonObject nullOut = new JsonObject();
            nullOut.addProperty("case", "null_block");
            nullOut.addProperty("isNull", nullResult == null);
            ctx.recordReturn("BlockItem.getBlock", nullOut);

            // Case 3: Unregistered raw block -> Forge getDelegateOrThrow throws; vanilla returns raw block.
            JsonObject unregOut = new JsonObject();
            unregOut.addProperty("case", "unregistered_block");
            try {
                Block got = unregBlockItem.getBlock();
                unregOut.addProperty("threw", false);
                unregOut.addProperty("sameRef", got == tempBlock);
            } catch (RuntimeException e) {
                unregOut.addProperty("threw", true);
                unregOut.addProperty("exception", e.getClass().getName());
            }
            ctx.recordReturn("BlockItem.getBlock", unregOut);

            // Case 4: After registering tempBlock, Forge delegate lookup succeeds and returns tempBlock.
            blockReg.register(tempBlockId, tempBlock);
            tempBlockRegistered = true;
            JsonObject afterRegOut = new JsonObject();
            afterRegOut.addProperty("case", "after_register_block");
            try {
                Block got = unregBlockItem.getBlock();
                afterRegOut.addProperty("threw", false);
                afterRegOut.addProperty("sameRef", got == tempBlock);
                afterRegOut.addProperty("keyMatches", tempBlockId.equals(BuiltInRegistries.BLOCK.getKey(got)));
            } catch (RuntimeException e) {
                afterRegOut.addProperty("threw", true);
                afterRegOut.addProperty("exception", e.getClass().getName());
            }
            ctx.recordReturn("BlockItem.getBlock", afterRegOut);
        } finally {
            if (tempBlock != null && !tempBlockRegistered) {
                blockReg.register(tempBlockId, tempBlock);
            }
            if (unregBlockItem != null) {
                itemReg.register(nextUnusedItemId("q1014_temp_block_item_"), unregBlockItem);
            }
            if (nullBlockItem != null) {
                itemReg.register(nextUnusedItemId("q1014_null_block_item_"), nullBlockItem);
            }
            Item.BY_BLOCK.remove(null);
            if (tempBlock != null) {
                Item.BY_BLOCK.remove(tempBlock);
            }
            blockReg.freeze();
            itemReg.freeze();
            builtinBlocks.freeze();
            builtinItems.freeze();
        }
    }

    private static ResourceLocation nextUnusedBlockId() {
        int i = 0;
        while (true) {
            ResourceLocation id = new ResourceLocation(TestMod.MOD_ID, "q1014_temp_block_" + i);
            if (!ForgeRegistries.BLOCKS.containsKey(id)) {
                return id;
            }
            i++;
        }
    }

    private static ResourceLocation nextUnusedItemId(String prefix) {
        int i = 0;
        while (true) {
            ResourceLocation id = new ResourceLocation(TestMod.MOD_ID, prefix + i);
            if (!ForgeRegistries.ITEMS.containsKey(id)) {
                return id;
            }
            i++;
        }
    }
}
