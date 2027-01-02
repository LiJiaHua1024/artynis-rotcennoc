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
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q0725: {@code net/minecraft/world/entity/LivingEntity#m_21063_} (addEatEffect).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/LivingEntity.java.patch#62.1}:
 * reads {@code stack.getFoodProperties(entity).getEffects()} instead of {@code item.getFoodProperties().getEffects()}.
 */
public final class Q0725Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_FOOD_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0725_dynamic_food");

    @Override
    public String questionId() {
        return "Q0725";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item customFood = getOrRegisterCustomFood();

        // Case 1: custom food whose stack-sensitive getFoodProperties grants REGENERATION.
        runCase(ctx, level, "custom_food_effect", new ItemStack(customFood));

        // Case 2: vanilla apple (edible, no effects).
        runCase(ctx, level, "vanilla_apple", new ItemStack(Items.APPLE));

        // Case 3: non-edible item.
        runCase(ctx, level, "non_edible_stone", new ItemStack(Items.STONE));
    }

    private static void runCase(ScenarioContext ctx, ServerLevel level, String caseName, ItemStack stack) {
        Pig pig = new Pig(EntityType.PIG, level);
        try {
            pig.eat(level, stack);
            JsonObject out = new JsonObject();
            out.addProperty("case", caseName);
            out.addProperty("hasRegen", pig.hasEffect(MobEffects.REGENERATION));
            out.addProperty("effectCount", pig.getActiveEffects().size());
            ctx.recordReturn("LivingEntity.addEatEffect", out);
        } finally {
            pig.discard();
        }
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
            FoodProperties baseFood = new FoodProperties.Builder()
                    .nutrition(2).saturationMod(0.2F).build();
            FoodProperties dynamicFood = new FoodProperties.Builder()
                    .nutrition(2).saturationMod(0.2F)
                    .effect(() -> new MobEffectInstance(MobEffects.REGENERATION, 100, 0), 1.0F)
                    .build();
            Item item = new Item(new Item.Properties().food(baseFood)) {
                @Override
                public FoodProperties getFoodProperties(ItemStack stack, LivingEntity entity) {
                    return dynamicFood;
                }
            };
            itemReg.register(CUSTOM_FOOD_ID, item);
            return item;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
