package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.Direction;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1313: {@code net/minecraft/world/level/block/entity/ShulkerBoxBlockEntity#m_7155_}
 * (canPlaceItemThroughFace).
 *
 * <p>Covers {@code ShulkerBoxBlockEntity.java.patch#1.1}: checking
 * {@code stack.getItem().canFitInsideContainerItems()} in addition to excluding shulker boxes.
 */
public final class Q1313Scenario implements QuestionScenario {
    private static final ResourceLocation NO_FIT_ITEM_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1313_no_fit_item");

    @Override
    public String questionId() {
        return "Q1313";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item noFit = getOrRegisterNoFitItem();
        ShulkerBoxBlockEntity be = new ShulkerBoxBlockEntity(
                QuestionArena.ORIGIN, Blocks.SHULKER_BOX.defaultBlockState());

        JsonObject out = new JsonObject();
        out.addProperty("customNoFit", be.canPlaceItemThroughFace(0, new ItemStack(noFit), Direction.UP));
        out.addProperty("diamond", be.canPlaceItemThroughFace(0, new ItemStack(Items.DIAMOND), Direction.UP));
        out.addProperty("shulkerBox", be.canPlaceItemThroughFace(0, new ItemStack(Items.SHULKER_BOX), Direction.UP));
        ctx.recordReturn("ShulkerBoxBlockEntity.canPlaceItemThroughFace", out);
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterNoFitItem() {
        Item existing = ForgeRegistries.ITEMS.getValue(NO_FIT_ITEM_ID);
        if (ForgeRegistries.ITEMS.containsKey(NO_FIT_ITEM_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item item = new Item(new Item.Properties()) {
                @Override
                public boolean canFitInsideContainerItems() {
                    return false;
                }
            };
            itemReg.register(NO_FIT_ITEM_ID, item);
            return item;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
