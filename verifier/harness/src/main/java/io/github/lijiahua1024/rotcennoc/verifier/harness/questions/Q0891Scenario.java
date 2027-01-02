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
import net.minecraft.world.entity.monster.piglin.Piglin;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q0891: {@code net/minecraft/world/entity/monster/piglin/Piglin#m_6389_} (getArmPose).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/monster/piglin/Piglin.java.patch#1.1}:
 * checks {@code is.getItem() instanceof CrossbowItem} instead of strictly {@code Items.CROSSBOW}.
 */
public final class Q0891Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_CROSSBOW_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0891_custom_crossbow");

    @Override
    public String questionId() {
        return "Q0891";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        CrossbowItem customCrossbow = getOrRegisterCustomCrossbow();
        Piglin piglin = EntityType.PIGLIN.create(level);
        if (piglin == null) {
            throw new IllegalStateException("Failed to create Piglin");
        }
        try {
            piglin.setImmuneToZombification(true);

            // Case 1: aggressive + custom CrossbowItem -> Forge CROSSBOW_HOLD, reverted vanilla DEFAULT.
            runCase(ctx, piglin, "aggressive_custom_crossbow", true, false, new ItemStack(customCrossbow));

            // Case 2: aggressive + vanilla crossbow -> CROSSBOW_HOLD.
            runCase(ctx, piglin, "aggressive_vanilla_crossbow", true, false, new ItemStack(Items.CROSSBOW));

            // Case 3: aggressive + non-melee non-crossbow item -> reaches line 296 with lambda false (DEFAULT).
            runCase(ctx, piglin, "aggressive_stick", true, false, new ItemStack(Items.STICK));

            // Case 4: passive + custom crossbow -> DEFAULT (isAggressive false).
            runCase(ctx, piglin, "passive_custom_crossbow", false, false, new ItemStack(customCrossbow));

            // Case 5: charging -> CROSSBOW_CHARGE.
            runCase(ctx, piglin, "charging_crossbow", true, true, new ItemStack(customCrossbow));
        } finally {
            piglin.discard();
        }
    }

    private static void runCase(ScenarioContext ctx, Piglin piglin, String caseName,
                                boolean aggressive, boolean charging, ItemStack mainHand) {
        piglin.setAggressive(aggressive);
        piglin.setChargingCrossbow(charging);
        piglin.setItemInHand(InteractionHand.MAIN_HAND, mainHand);
        piglin.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("armPose", piglin.getArmPose().name());
        ctx.recordReturn("Piglin.getArmPose", out);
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
