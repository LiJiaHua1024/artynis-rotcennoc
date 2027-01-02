package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1046: {@code net/minecraft/world/item/Item#m_7203_} (use).
 *
 * <p>Covers {@code patches/net/minecraft/world/item/Item.java.patch#4.1}:
 * uses stack-aware {@code isEdible()} and {@code getFoodProperties(player)}.
 */
public final class Q1046Scenario implements QuestionScenario {
    private static final ResourceLocation ALWAYS_EAT_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1046_always_eat_food");

    @Override
    public String questionId() {
        return "Q1046";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item customFood = getOrRegisterAlwaysEatFood();
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q1046Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        int savedFood = player.getFoodData().getFoodLevel();
        try {
            player.getFoodData().setFoodLevel(20);

            // Case 1: full hunger + baseFood.canAlwaysEat=false, stack-aware=true -> Forge CONSUME, vanilla FAIL.
            player.stopUsingItem();
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(customFood));
            InteractionResultHolder<ItemStack> r1 = customFood.use(level, player, InteractionHand.MAIN_HAND);
            record(ctx, "custom_always_eat_full", r1.getResult().name(), player.isUsingItem());

            // Case 2: vanilla apple at full hunger -> FAIL.
            player.stopUsingItem();
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.APPLE));
            InteractionResultHolder<ItemStack> r2 = Items.APPLE.use(level, player, InteractionHand.MAIN_HAND);
            record(ctx, "apple_full", r2.getResult().name(), player.isUsingItem());

            // Case 3: non-food stick -> PASS.
            player.stopUsingItem();
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STICK));
            InteractionResultHolder<ItemStack> r3 = Items.STICK.use(level, player, InteractionHand.MAIN_HAND);
            record(ctx, "stick", r3.getResult().name(), player.isUsingItem());
        } finally {
            player.stopUsingItem();
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            player.getFoodData().setFoodLevel(savedFood);
        }
    }

    private static void record(ScenarioContext ctx, String caseName, String result, boolean using) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("result", result);
        out.addProperty("isUsing", using);
        ctx.recordReturn("Item.use", out);
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterAlwaysEatFood() {
        Item existing = ForgeRegistries.ITEMS.getValue(ALWAYS_EAT_ID);
        if (ForgeRegistries.ITEMS.containsKey(ALWAYS_EAT_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            FoodProperties baseFood = new FoodProperties.Builder().nutrition(1).saturationMod(0.1F).build();
            FoodProperties alwaysEat = new FoodProperties.Builder().nutrition(1).saturationMod(0.1F).alwaysEat().build();
            Item item = new Item(new Item.Properties().food(baseFood)) {
                @Override
                public FoodProperties getFoodProperties(ItemStack stack, LivingEntity entity) {
                    return alwaysEat;
                }
            };
            itemReg.register(ALWAYS_EAT_ID, item);
            return item;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
