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
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.food.Foods;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1047: {@code net/minecraft/world/item/Item#m_8105_} (getUseDuration).
 *
 * <p>Covers {@code Item.java.patch#8.1}: calling {@code stack.getFoodProperties(null).isFastFood()}
 * instead of {@code this.getFoodProperties().isFastFood()}.
 */
public final class Q1047Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_FOOD_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1047_dynamic_food");

    @Override
    public String questionId() {
        return "Q1047";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item customFood = getOrRegisterCustomFood();

        ItemStack fastStack = new ItemStack(customFood);
        fastStack.getOrCreateTag().putBoolean("fast", true);

        ItemStack slowStack = new ItemStack(customFood);
        slowStack.getOrCreateTag().putBoolean("fast", false);

        ItemStack stickStack = new ItemStack(Items.STICK);

        JsonObject out = new JsonObject();
        out.addProperty("dynamicFast", customFood.getUseDuration(fastStack));
        out.addProperty("dynamicSlow", customFood.getUseDuration(slowStack));
        out.addProperty("nonFood", Items.STICK.getUseDuration(stickStack));
        ctx.recordReturn("Item.getUseDuration", out);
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
            // Base FoodProperties is APPLE (fastFood=false -> vanilla returns 32).
            Item item = new Item(new Item.Properties().food(Foods.APPLE)) {
                @Override
                public FoodProperties getFoodProperties(ItemStack stack, LivingEntity entity) {
                    boolean fast = stack.hasTag() && stack.getTag().getBoolean("fast");
                    return fast ? Foods.DRIED_KELP : Foods.APPLE;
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
