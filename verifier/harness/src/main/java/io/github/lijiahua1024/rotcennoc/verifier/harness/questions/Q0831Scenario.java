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
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.Wolf;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

import java.util.UUID;

/**
 * Q0831: {@code net/minecraft/world/entity/animal/Wolf#m_6898_} (isFood).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/animal/Wolf.java.patch#3.1}:
 * calling context-sensitive {@code ItemStack#getFoodProperties(LivingEntity)}.
 */
public final class Q0831Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_FOOD_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0831_custom_wolf_food");
    private static final UUID WOLF_UUID = UUID.fromString("00000000-0000-4000-8000-000000000831");

    @Override
    public String questionId() {
        return "Q0831";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item customFood = getOrRegisterCustomFood();
        Wolf wolf = new Wolf(EntityType.WOLF, level);
        wolf.setUUID(WOLF_UUID);
        try {
            recordCase(ctx, "custom_dynamic_meat", wolf.isFood(new ItemStack(customFood)));
            recordCase(ctx, "vanilla_beef", wolf.isFood(new ItemStack(Items.BEEF)));
            recordCase(ctx, "vanilla_apple", wolf.isFood(new ItemStack(Items.APPLE)));
            recordCase(ctx, "non_food_stick", wolf.isFood(new ItemStack(Items.STICK)));
        } finally {
            wolf.discard();
        }
    }

    private static void recordCase(ScenarioContext ctx, String caseName, boolean isFood) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("isFood", isFood);
        ctx.recordReturn("Wolf.isFood", out);
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterCustomFood() {
        Item existing = ForgeRegistries.ITEMS.getValue(CUSTOM_FOOD_ID);
        if (ForgeRegistries.ITEMS.containsKey(CUSTOM_FOOD_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            FoodProperties nonMeat = new FoodProperties.Builder().nutrition(2).saturationMod(0.2F).build();
            FoodProperties meat = new FoodProperties.Builder().nutrition(2).saturationMod(0.2F).meat().build();
            Item custom = new Item(new Item.Properties().food(nonMeat)) {
                @Override
                public FoodProperties getFoodProperties(ItemStack stack, LivingEntity entity) {
                    return meat;
                }
            };
            itemReg.register(CUSTOM_FOOD_ID, custom);
            return custom;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
