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
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.SpawnEggItem;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1086: {@code net/minecraft/world/item/SpawnEggItem#requiredFeatures}.
 *
 * <p>Covers {@code SpawnEggItem.java.patch#3.3}: calling {@code this.getDefaultType().requiredFeatures()}
 * instead of {@code this.defaultType.requiredFeatures()}.
 */
public final class Q1086Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_EGG_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1086_custom_spawn_egg");

    @Override
    public String questionId() {
        return "Q1086";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        SpawnEggItem customEgg = getOrRegisterCustomEgg();
        SpawnEggItem vanillaEgg = (SpawnEggItem) Items.COW_SPAWN_EGG;

        JsonObject customOut = new JsonObject();
        customOut.addProperty("case", "custom_null_field_default_type");
        customOut.addProperty("matchesPig", customEgg.requiredFeatures().equals(EntityType.PIG.requiredFeatures()));
        ctx.recordReturn("SpawnEggItem.requiredFeatures", customOut);

        JsonObject vanillaOut = new JsonObject();
        vanillaOut.addProperty("case", "vanilla_cow_egg");
        vanillaOut.addProperty("matchesCow", vanillaEgg.requiredFeatures().equals(EntityType.COW.requiredFeatures()));
        ctx.recordReturn("SpawnEggItem.requiredFeatures", vanillaOut);
    }

    @SuppressWarnings("unchecked")
    private static SpawnEggItem getOrRegisterCustomEgg() {
        Item existing = ForgeRegistries.ITEMS.getValue(CUSTOM_EGG_ID);
        if (ForgeRegistries.ITEMS.containsKey(CUSTOM_EGG_ID) && existing instanceof SpawnEggItem egg) {
            return egg;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            SpawnEggItem custom = new SpawnEggItem(null, 0x223344, 0x556677, new Item.Properties()) {
                @Override
                protected EntityType<?> getDefaultType() {
                    return EntityType.PIG;
                }
            };
            itemReg.register(CUSTOM_EGG_ID, custom);
            return custom;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
