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
import net.minecraft.world.entity.ai.goal.MeleeAttackGoal;
import net.minecraft.world.entity.ai.goal.RangedBowAttackGoal;
import net.minecraft.world.entity.ai.goal.WrappedGoal;
import net.minecraft.world.entity.monster.Skeleton;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

import java.util.UUID;

/**
 * Q0856: {@code net/minecraft/world/entity/monster/AbstractSkeleton#m_32164_} (reassessWeaponGoal).
 *
 * <p>Covers {@code AbstractSkeleton.java.patch#1.1}: calling
 * {@code ProjectileUtil.getWeaponHoldingHand(this, item -> item instanceof BowItem)} instead of
 * {@code ProjectileUtil.getWeaponHoldingHand(this, Items.BOW)}.
 */
public final class Q0856Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_BOW_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0856_custom_bow");
    private static final UUID SKEL_UUID = UUID.fromString("00000000-0000-4000-8000-000000000856");

    @Override
    public String questionId() {
        return "Q0856";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item customBow = getOrRegisterCustomBow();
        Skeleton skeleton = EntityType.SKELETON.create(level);
        skeleton.setUUID(SKEL_UUID);
        skeleton.setNoAi(true);
        level.addFreshEntity(skeleton);

        try {
            // Key discriminator: custom BowItem in mainhand, vanilla BOW in offhand.
            // Forge selects mainhand -> !is(Items.BOW) -> melee goal.
            // Reverted vanilla selects offhand -> is(Items.BOW) -> ranged bow goal.
            runCase(ctx, skeleton, "custom_main_vanilla_off",
                    new ItemStack(customBow), new ItemStack(Items.BOW));
            runCase(ctx, skeleton, "vanilla_main_empty_off",
                    new ItemStack(Items.BOW), ItemStack.EMPTY);
            runCase(ctx, skeleton, "stick_both",
                    new ItemStack(Items.STICK), ItemStack.EMPTY);
        } finally {
            skeleton.discard();
        }
    }

    private static void runCase(ScenarioContext ctx, Skeleton skeleton, String caseName,
                                ItemStack main, ItemStack off) {
        skeleton.setItemInHand(InteractionHand.MAIN_HAND, main);
        skeleton.setItemInHand(InteractionHand.OFF_HAND, off);
        skeleton.reassessWeaponGoal();

        boolean hasBowGoal = false;
        boolean hasMeleeGoal = false;
        int goalCount = 0;
        for (WrappedGoal wg : skeleton.goalSelector.getAvailableGoals()) {
            goalCount++;
            if (wg.getGoal() instanceof RangedBowAttackGoal) {
                hasBowGoal = true;
            }
            if (wg.getGoal() instanceof MeleeAttackGoal) {
                hasMeleeGoal = true;
            }
        }
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("hasBowGoal", hasBowGoal);
        out.addProperty("hasMeleeGoal", hasMeleeGoal);
        out.addProperty("goalCount", goalCount);
        ctx.recordReturn("AbstractSkeleton.reassessWeaponGoal", out);
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterCustomBow() {
        Item existing = ForgeRegistries.ITEMS.getValue(CUSTOM_BOW_ID);
        if (ForgeRegistries.ITEMS.containsKey(CUSTOM_BOW_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item item = new BowItem(new Item.Properties().durability(100));
            itemReg.register(CUSTOM_BOW_ID, item);
            return item;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
