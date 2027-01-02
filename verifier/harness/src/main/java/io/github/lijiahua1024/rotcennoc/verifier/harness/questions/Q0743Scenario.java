package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.food.Foods;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.UseAnim;
import net.minecraft.world.level.Level;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Q0743: {@code net/minecraft/world/entity/LivingEntity#m_21332_} (shouldTriggerItemUseEffects).
 *
 * <p>Covers {@code LivingEntity.java.patch#51.1}:
 * {@code FoodProperties foodproperties = this.useItem.getFoodProperties(this);}
 * instead of {@code this.useItem.getItem().getFoodProperties()}.
 */
public final class Q0743Scenario implements QuestionScenario {
    private static final ResourceLocation FAST_FOOD_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0743_dynamic_fast_food");

    @Override
    public String questionId() {
        return "Q0743";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item dynamicFastFood = getOrRegisterDynamicFastFood();
        final List<String> sounds = new ArrayList<>();
        SoundCapturePig pig = new SoundCapturePig(level) {
            @Override
            public void playSound(SoundEvent sound, float volume, float pitch) {
                sounds.add(sound.getLocation().toString());
            }
        };
        pig.setNoAi(true);
        pig.setNoGravity(true);

        try {
            // Case 1: Dynamic fast food (base Item#getFoodProperties() is null, Forge override returns DRIED_KELP).
            // At remaining=32 (> 32-7=25) and 32%4==0: Forge triggers eating sound, reverted vanilla does not.
            runCase(ctx, pig, sounds, "dynamic_fast_food_start", new ItemStack(dynamicFastFood), 1);

            // Case 2: Vanilla apple (non-fast food) -> silent at remaining=32, triggers sound once remaining<=24.
            runCase(ctx, pig, sounds, "vanilla_apple_tick_1", new ItemStack(Items.APPLE), 1);
            runCase(ctx, pig, sounds, "vanilla_apple_tick_10", new ItemStack(Items.APPLE), 10);
        } finally {
            pig.stopUsingItem();
            pig.discard();
        }
    }

    private static void runCase(ScenarioContext ctx, SoundCapturePig pig, List<String> sounds,
                                String caseName, ItemStack stack, int ticks) {
        sounds.clear();
        pig.stopUsingItem();
        pig.setItemSlot(EquipmentSlot.MAINHAND, stack);
        pig.startUsingItem(InteractionHand.MAIN_HAND);
        for (int i = 0; i < ticks; i++) {
            pig.stepUsingItem(pig.getUseItem());
        }
        JsonArray soundArr = new JsonArray();
        for (String s : sounds) {
            soundArr.add(s);
        }
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("soundCount", sounds.size());
        out.add("sounds", soundArr);
        out.addProperty("remainingAfter", pig.getUseItemRemainingTicks());
        ctx.recordReturn("LivingEntity.shouldTriggerItemUseEffects", out);
        pig.stopUsingItem();
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterDynamicFastFood() {
        Item existing = ForgeRegistries.ITEMS.getValue(FAST_FOOD_ID);
        if (ForgeRegistries.ITEMS.containsKey(FAST_FOOD_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item item = new Item(new Item.Properties()) {
                @Override
                public @Nullable FoodProperties getFoodProperties(ItemStack stack, @Nullable LivingEntity entity) {
                    return Foods.DRIED_KELP;
                }

                @Override
                public int getUseDuration(ItemStack stack) {
                    return 32;
                }

                @Override
                public UseAnim getUseAnimation(ItemStack stack) {
                    return UseAnim.EAT;
                }
            };
            itemReg.register(FAST_FOOD_ID, item);
            return item;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }

    private static class SoundCapturePig extends Pig {
        SoundCapturePig(Level level) {
            super(EntityType.PIG, level);
        }

        void stepUsingItem(ItemStack stack) {
            this.updateUsingItem(stack);
        }
    }
}
