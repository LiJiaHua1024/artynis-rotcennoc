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
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

import java.util.UUID;

/**
 * Q0723: {@code net/minecraft/world/entity/LivingEntity#m_21011_} (swing).
 *
 * <p>Covers {@code LivingEntity.java.patch#36.1}: aborting swing when
 * {@code !stack.isEmpty() && stack.onEntitySwing(this)} returns true.
 */
public final class Q0723Scenario implements QuestionScenario {
    private static final ResourceLocation SWING_ITEM_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0723_swing_hook_item");
    private static final UUID PIG_UUID = UUID.fromString("00000000-0000-4000-8000-000000000723");

    @Override
    public String questionId() {
        return "Q0723";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item swingItem = getOrRegisterSwingItem();
        Pig pig = EntityType.PIG.create(level);
        pig.setUUID(PIG_UUID);
        pig.setNoAi(true);
        level.addFreshEntity(pig);

        try {
            ItemStack cancelStack = new ItemStack(swingItem);
            cancelStack.getOrCreateTag().putBoolean("cancel", true);
            runCase(ctx, pig, "cancel_swing", cancelStack);

            ItemStack allowStack = new ItemStack(swingItem);
            runCase(ctx, pig, "allow_swing", allowStack);

            runCase(ctx, pig, "empty_hand", ItemStack.EMPTY);
        } finally {
            pig.discard();
        }
    }

    private static void runCase(ScenarioContext ctx, Pig pig, String caseName, ItemStack stack) {
        pig.swinging = false;
        pig.swingTime = 0;
        pig.setItemInHand(InteractionHand.MAIN_HAND, stack);
        pig.swing(InteractionHand.MAIN_HAND, false);

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("swingingAfter", pig.swinging);
        out.addProperty("swingTimeAfter", pig.swingTime);
        ctx.recordReturn("LivingEntity.swing", out);
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterSwingItem() {
        Item existing = ForgeRegistries.ITEMS.getValue(SWING_ITEM_ID);
        if (ForgeRegistries.ITEMS.containsKey(SWING_ITEM_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item item = new Item(new Item.Properties()) {
                @Override
                public boolean onEntitySwing(ItemStack stack, LivingEntity entity) {
                    return stack.hasTag() && stack.getTag().getBoolean("cancel");
                }
            };
            itemReg.register(SWING_ITEM_ID, item);
            return item;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
