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
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.Cat;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraftforge.event.entity.living.AnimalTameEvent;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

import java.util.function.Consumer;

/**
 * Q0813: {@code net/minecraft/world/entity/animal/Cat#m_6071_} (mobInteract).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/animal/Cat.java.patch#1.1}, {@code #1.2}
 * (heal uses {@code itemstack.getFoodProperties(this).getNutrition()} before {@code usePlayerItem}),
 * and {@code #2.1} ({@code ForgeEventFactory.onAnimalTame}).
 */
public final class Q0813Scenario implements QuestionScenario {
    private static final ResourceLocation CAT_FOOD_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0813_cat_food");

    @Override
    public String questionId() {
        return "Q0813";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item catFood = getOrRegisterCatFood();
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0813Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        level.addNewPlayer(player);

        try {
            // Case 1 (#1.1 & #1.2): tamed damaged cat fed custom food (vanilla nutrition=1, stack-aware=6).
            // Forge heals 6 (2->8); reverting #1.1 heals 0 (2->2); reverting #1.2 heals 7 (2->9).
            TestableCat healedCat = new TestableCat(level);
            try {
                healedCat.tame(player);
                healedCat.setHealth(2.0F);
                player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(catFood));
                boolean ownedBefore = healedCat.isOwnedBy(player);
                InteractionResult res = healedCat.mobInteract(player, InteractionHand.MAIN_HAND);
                JsonObject out = new JsonObject();
                out.addProperty("case", "tamed_heal_custom_food");
                out.addProperty("ownedBefore", ownedBefore);
                out.addProperty("result", res.name());
                out.addProperty("healthAfter", NbtJson.f(healedCat.getHealth()));
                out.addProperty("remainingCount", player.getMainHandItem().getCount());
                ctx.recordReturn("Cat.mobInteract", out);
            } finally {
                player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                healedCat.discard();
            }

            try (QuestionArena.EventScope events = QuestionArena.events()) {
                final boolean[] cancelTame = new boolean[]{true};
                final boolean[] tameFired = new boolean[]{false};
                events.on((Consumer<AnimalTameEvent>) event -> {
                    if (event.getAnimal() instanceof TestableCat) {
                        tameFired[0] = true;
                        if (cancelTame[0]) {
                            event.setCanceled(true);
                        }
                    }
                });

                // Case 2 (#2.1 canceled): untamed cat fed cod, AnimalTameEvent canceled -> stays untamed.
                TestableCat cancelCat = new TestableCat(level);
                try {
                    cancelTame[0] = true;
                    tameFired[0] = false;
                    for (int i = 0; i < 40 && !tameFired[0] && !cancelCat.isTame(); i++) {
                        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.COD));
                        cancelCat.mobInteract(player, InteractionHand.MAIN_HAND);
                    }
                    JsonObject out = new JsonObject();
                    out.addProperty("case", "untamed_cancel_tame");
                    out.addProperty("tameEventFired", tameFired[0]);
                    out.addProperty("isTameAfter", cancelCat.isTame());
                    ctx.recordReturn("Cat.mobInteract", out);
                } finally {
                    player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                    cancelCat.discard();
                }

                // Case 3 (#2.1 allowed): untamed cat fed cod, AnimalTameEvent allowed -> becomes tamed.
                TestableCat allowCat = new TestableCat(level);
                try {
                    cancelTame[0] = false;
                    tameFired[0] = false;
                    for (int i = 0; i < 40 && !allowCat.isTame(); i++) {
                        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.COD));
                        allowCat.mobInteract(player, InteractionHand.MAIN_HAND);
                    }
                    JsonObject out = new JsonObject();
                    out.addProperty("case", "untamed_allow_tame");
                    out.addProperty("tameEventFired", tameFired[0]);
                    out.addProperty("isTameAfter", allowCat.isTame());
                    ctx.recordReturn("Cat.mobInteract", out);
                } finally {
                    player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                    allowCat.discard();
                }
            }
        } finally {
            level.removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
        }
    }

    private static final class TestableCat extends Cat {
        TestableCat(ServerLevel level) {
            super(EntityType.CAT, level);
        }

        @Override
        public boolean isFood(ItemStack stack) {
            Item custom = ForgeRegistries.ITEMS.getValue(CAT_FOOD_ID);
            return (custom != null && stack.is(custom)) || super.isFood(stack);
        }
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterCatFood() {
        Item existing = ForgeRegistries.ITEMS.getValue(CAT_FOOD_ID);
        if (ForgeRegistries.ITEMS.containsKey(CAT_FOOD_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            FoodProperties baseFood = new FoodProperties.Builder().nutrition(1).saturationMod(0.1F).build();
            FoodProperties forgeFood = new FoodProperties.Builder().nutrition(6).saturationMod(0.1F).build();
            Item item = new Item(new Item.Properties().food(baseFood)) {
                @Override
                public FoodProperties getFoodProperties(ItemStack stack, LivingEntity entity) {
                    return forgeFood;
                }
            };
            itemReg.register(CAT_FOOD_ID, item);
            return item;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
