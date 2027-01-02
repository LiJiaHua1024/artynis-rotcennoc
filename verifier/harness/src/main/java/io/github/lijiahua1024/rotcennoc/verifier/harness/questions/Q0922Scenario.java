package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q0922: {@code net/minecraft/world/entity/player/Player#m_5584_} (eat).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/player/Player.java.patch#38.4}:
 * calls {@code foodData.eat(item, stack, this)} so stack/entity-sensitive food properties apply.
 */
public final class Q0922Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_FOOD_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0922_dynamic_food");

    @Override
    public String questionId() {
        return "Q0922";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item customFood = getOrRegisterCustomFood();
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0922Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        int savedFood = player.getFoodData().getFoodLevel();
        float savedSat = player.getFoodData().getSaturationLevel();
        try {
            player.getFoodData().setFoodLevel(1);
            player.getFoodData().setSaturation(0.0F);
            player.eat(level, new ItemStack(customFood));

            JsonObject out = new JsonObject();
            out.addProperty("foodLevel", player.getFoodData().getFoodLevel());
            out.addProperty("saturation", NbtJson.f(player.getFoodData().getSaturationLevel()));
            ctx.recordReturn("Player.eat", out);
        } finally {
            player.getFoodData().setFoodLevel(savedFood);
            player.getFoodData().setSaturation(savedSat);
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
                    .nutrition(1).saturationMod(0.0F).build();
            FoodProperties dynamicFood = new FoodProperties.Builder()
                    .nutrition(10).saturationMod(1.0F).build();
            Item item = new Item(new Item.Properties().food(baseFood)) {
                @Override
                public FoodProperties getFoodProperties(ItemStack stack, LivingEntity entity) {
                    return entity != null ? dynamicFood : baseFood;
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
