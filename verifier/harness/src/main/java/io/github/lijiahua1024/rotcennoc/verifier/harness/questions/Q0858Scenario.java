package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.monster.Pillager;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

import java.util.List;
import java.util.UUID;

/**
 * Q0858: {@code net/minecraft/world/entity/monster/CrossbowAttackMob#m_32336_}
 * (performCrossbowAttack).
 *
 * <p>Covers {@code CrossbowAttackMob.java.patch#1.1} and {@code #1.2}: using
 * {@code ProjectileUtil.getWeaponHoldingHand(mob, item -> item instanceof CrossbowItem)} and
 * {@code mob.isHolding(is -> is.getItem() instanceof CrossbowItem)}.
 */
public final class Q0858Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_CROSSBOW_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0858_custom_crossbow");
    private static final UUID PILLAGER_UUID = UUID.fromString("00000000-0000-4000-8000-000000000858");
    private static final UUID TARGET_UUID = UUID.fromString("00000000-0000-4000-8000-000000000859");
    private static final BlockPos BASE = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q0858";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item customCrossbow = getOrRegisterCustomCrossbow();
        Pillager pillager = EntityType.PILLAGER.create(level);
        pillager.setUUID(PILLAGER_UUID);
        pillager.setNoAi(true);
        pillager.setNoGravity(true);
        pillager.moveTo(BASE.getX() + 0.5, BASE.getY(), BASE.getZ() + 0.5, 0.0F, 0.0F);
        level.addFreshEntity(pillager);

        Pig target = EntityType.PIG.create(level);
        target.setUUID(TARGET_UUID);
        target.setNoAi(true);
        target.setNoGravity(true);
        target.moveTo(BASE.getX() + 0.5, BASE.getY(), BASE.getZ() + 5.5, 0.0F, 0.0F);
        level.addFreshEntity(target);

        try {
            // Discriminates both #1.1 and #1.2: mainhand holds custom CrossbowItem, offhand holds STICK.
            runCase(ctx, level, pillager, target, "custom_mainhand_stick_offhand",
                    chargedCrossbow(customCrossbow), new ItemStack(Items.STICK));

            // Offhand custom crossbow with stick in mainhand.
            runCase(ctx, level, pillager, target, "stick_mainhand_custom_offhand",
                    new ItemStack(Items.STICK), chargedCrossbow(customCrossbow));

            // Vanilla crossbow baseline.
            runCase(ctx, level, pillager, target, "vanilla_mainhand",
                    chargedCrossbow(Items.CROSSBOW), ItemStack.EMPTY);

            // Neither hand holds a crossbow (covers false branch of isHolding check).
            runCase(ctx, level, pillager, target, "no_crossbow",
                    new ItemStack(Items.STICK), ItemStack.EMPTY);
        } finally {
            discardArrows(level);
            pillager.discard();
            target.discard();
        }
    }

    private static void runCase(ScenarioContext ctx, ServerLevel level, Pillager pillager, Pig target,
                                String caseName, ItemStack main, ItemStack off) {
        discardArrows(level);
        pillager.setTarget(target);
        pillager.setItemInHand(InteractionHand.MAIN_HAND, main);
        pillager.setItemInHand(InteractionHand.OFF_HAND, off);
        pillager.performCrossbowAttack(pillager, 1.0F);

        int arrowCount = level.getEntitiesOfClass(AbstractArrow.class, scanBox()).size();
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("mainChargedAfter", main.getItem() instanceof CrossbowItem && CrossbowItem.isCharged(main));
        out.addProperty("offChargedAfter", off.getItem() instanceof CrossbowItem && CrossbowItem.isCharged(off));
        out.addProperty("arrowsSpawned", arrowCount);
        ctx.recordReturn("CrossbowAttackMob.performCrossbowAttack", out);
        discardArrows(level);
    }

    private static ItemStack chargedCrossbow(Item item) {
        ItemStack stack = new ItemStack(item);
        CrossbowItem.setCharged(stack, true);
        ListTag list = new ListTag();
        list.add(new ItemStack(Items.ARROW).save(new CompoundTag()));
        stack.getOrCreateTag().put("ChargedProjectiles", list);
        return stack;
    }

    private static AABB scanBox() {
        return new AABB(BASE).inflate(24.0);
    }

    private static void discardArrows(ServerLevel level) {
        List<AbstractArrow> arrows = level.getEntitiesOfClass(AbstractArrow.class, scanBox());
        for (AbstractArrow arrow : arrows) {
            arrow.discard();
        }
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterCustomCrossbow() {
        Item existing = ForgeRegistries.ITEMS.getValue(CUSTOM_CROSSBOW_ID);
        if (ForgeRegistries.ITEMS.containsKey(CUSTOM_CROSSBOW_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item item = new CrossbowItem(new Item.Properties().stacksTo(1));
            itemReg.register(CUSTOM_CROSSBOW_ID, item);
            return item;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
