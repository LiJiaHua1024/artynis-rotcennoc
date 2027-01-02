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
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.common.ToolAction;
import net.minecraftforge.common.ToolActions;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q0734: {@code net/minecraft/world/entity/LivingEntity#m_21254_} (isBlocking).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/LivingEntity.java.patch#57.1}:
 * checks {@code canPerformAction(ToolActions.SHIELD_BLOCK)} instead of {@code UseAnim.BLOCK}.
 */
public final class Q0734Scenario implements QuestionScenario {
    private static final ResourceLocation SHIELD_ITEM_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0734_custom_shield");

    @Override
    public String questionId() {
        return "Q0734";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item customShield = getOrRegisterCustomShield();
        Pig pig = new Pig(EntityType.PIG, level);
        pig.setPos(QuestionArena.ORIGIN.getX() + 0.5D, QuestionArena.ORIGIN.getY(),
                QuestionArena.ORIGIN.getZ() + 0.5D);
        try {
            // Case 1: custom item with SHIELD_BLOCK action (UseAnim.NONE) held >= 5 ticks -> Forge true, vanilla false.
            pig.stopUsingItem();
            pig.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(customShield));
            pig.startUsingItem(InteractionHand.MAIN_HAND);
            boolean early = pig.isBlocking();
            for (int i = 0; i < 6; i++) {
                pig.tick();
            }
            record(ctx, "custom_shield_early", early);
            record(ctx, "custom_shield_after_ticks", pig.isBlocking());

            // Case 2: usable non-shield item (BOW) held >= 5 ticks -> canPerformAction(SHIELD_BLOCK) returns false.
            pig.stopUsingItem();
            pig.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.BOW));
            pig.startUsingItem(InteractionHand.MAIN_HAND);
            for (int i = 0; i < 6; i++) {
                pig.tick();
            }
            record(ctx, "bow_after_ticks", pig.isBlocking());
        } finally {
            pig.discard();
        }
    }

    private static void record(ScenarioContext ctx, String caseName, boolean blocking) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("isBlocking", blocking);
        ctx.recordReturn("LivingEntity.isBlocking", out);
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterCustomShield() {
        Item existing = ForgeRegistries.ITEMS.getValue(SHIELD_ITEM_ID);
        if (ForgeRegistries.ITEMS.containsKey(SHIELD_ITEM_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item item = new Item(new Item.Properties().stacksTo(1)) {
                @Override
                public int getUseDuration(ItemStack stack) {
                    return 40;
                }

                @Override
                public boolean canPerformAction(ItemStack stack, ToolAction toolAction) {
                    return toolAction == ToolActions.SHIELD_BLOCK;
                }
            };
            itemReg.register(SHIELD_ITEM_ID, item);
            return item;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
