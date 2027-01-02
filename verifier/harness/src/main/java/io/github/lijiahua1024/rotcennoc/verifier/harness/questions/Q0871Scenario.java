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
import net.minecraft.world.entity.monster.Pillager;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q0871: {@code net/minecraft/world/entity/monster/Pillager#m_6768_} (getArmPose).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/monster/Pillager.java.patch#1.1}:
 * checks {@code is.getItem() instanceof CrossbowItem} instead of strictly {@code Items.CROSSBOW}.
 */
public final class Q0871Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_CROSSBOW_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0871_custom_crossbow");

    @Override
    public String questionId() {
        return "Q0871";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        CrossbowItem customCrossbow = getOrRegisterCustomCrossbow();
        Pillager pillager = EntityType.PILLAGER.create(level);
        if (pillager == null) {
            throw new IllegalStateException("Failed to create Pillager");
        }
        try {
            // Case 1: custom CrossbowItem -> Forge CROSSBOW_HOLD, reverted vanilla NEUTRAL.
            runCase(ctx, pillager, "custom_crossbow", false, false, new ItemStack(customCrossbow));

            // Case 2: vanilla crossbow -> CROSSBOW_HOLD.
            runCase(ctx, pillager, "vanilla_crossbow", false, false, new ItemStack(Items.CROSSBOW));

            // Case 3: non-crossbow neutral -> NEUTRAL (covers false branch).
            runCase(ctx, pillager, "stick_neutral", false, false, new ItemStack(Items.STICK));

            // Case 4: non-crossbow aggressive -> ATTACKING.
            runCase(ctx, pillager, "stick_aggressive", true, false, new ItemStack(Items.STICK));

            // Case 5: charging -> CROSSBOW_CHARGE.
            runCase(ctx, pillager, "charging", false, true, new ItemStack(customCrossbow));
        } finally {
            pillager.discard();
        }
    }

    private static void runCase(ScenarioContext ctx, Pillager pillager, String caseName,
                                boolean aggressive, boolean charging, ItemStack mainHand) {
        pillager.setAggressive(aggressive);
        pillager.setChargingCrossbow(charging);
        pillager.setItemInHand(InteractionHand.MAIN_HAND, mainHand);
        pillager.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("armPose", pillager.getArmPose().name());
        ctx.recordReturn("Pillager.getArmPose", out);
    }

    @SuppressWarnings("unchecked")
    private static CrossbowItem getOrRegisterCustomCrossbow() {
        Item existing = ForgeRegistries.ITEMS.getValue(CUSTOM_CROSSBOW_ID);
        if (ForgeRegistries.ITEMS.containsKey(CUSTOM_CROSSBOW_ID) && existing instanceof CrossbowItem cb) {
            return cb;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            CrossbowItem custom = new CrossbowItem(new Item.Properties().stacksTo(1));
            itemReg.register(CUSTOM_CROSSBOW_ID, custom);
            return custom;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
