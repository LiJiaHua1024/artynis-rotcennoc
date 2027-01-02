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
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.goal.RangedCrossbowAttackGoal;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.monster.Pillager;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

import java.util.UUID;

/**
 * Q0798: {@code net/minecraft/world/entity/ai/goal/RangedCrossbowAttackGoal#m_25821_} (isHoldingCrossbow).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/ai/goal/RangedCrossbowAttackGoal.java.patch#1.1}:
 * {@code isHolding(is -> is.getItem() instanceof CrossbowItem)} instead of {@code isHolding(Items.CROSSBOW)}.
 */
public final class Q0798Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_CROSSBOW_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0798_custom_crossbow");
    private static final UUID PILLAGER_UUID = UUID.fromString("00000000-0000-4000-8000-000000000798");
    private static final UUID TARGET_UUID = UUID.fromString("00000000-0000-4000-8000-000000000799");

    @Override
    public String questionId() {
        return "Q0798";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item customCrossbow = getOrRegisterCustomCrossbow();
        Pillager pillager = new Pillager(EntityType.PILLAGER, level);
        pillager.setUUID(PILLAGER_UUID);
        pillager.setNoAi(true);
        pillager.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);

        Pig target = new Pig(EntityType.PIG, level);
        target.setUUID(TARGET_UUID);
        target.setNoAi(true);
        target.setPos(QuestionArena.ORIGIN.getX() + 3.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
        pillager.setTarget(target);

        RangedCrossbowAttackGoal<Pillager> goal = new RangedCrossbowAttackGoal<>(pillager, 1.0D, 8.0F);
        try {
            recordCase(ctx, pillager, goal, "custom_crossbow", new ItemStack(customCrossbow));
            recordCase(ctx, pillager, goal, "vanilla_crossbow", new ItemStack(Items.CROSSBOW));
            recordCase(ctx, pillager, goal, "stick", new ItemStack(Items.STICK));
        } finally {
            pillager.discard();
            target.discard();
        }
    }

    private static void recordCase(ScenarioContext ctx, Pillager pillager,
                                   RangedCrossbowAttackGoal<Pillager> goal,
                                   String caseName, ItemStack mainHand) {
        pillager.setItemSlot(EquipmentSlot.MAINHAND, mainHand);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("canUse", goal.canUse());
        ctx.recordReturn("RangedCrossbowAttackGoal.isHoldingCrossbow", out);
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterCustomCrossbow() {
        Item existing = ForgeRegistries.ITEMS.getValue(CUSTOM_CROSSBOW_ID);
        if (ForgeRegistries.ITEMS.containsKey(CUSTOM_CROSSBOW_ID) && existing instanceof CrossbowItem) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item custom = new CrossbowItem(new Item.Properties().stacksTo(1));
            itemReg.register(CUSTOM_CROSSBOW_ID, custom);
            return custom;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
