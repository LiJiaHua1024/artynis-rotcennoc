package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestHooks;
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
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.behavior.CrossbowAttack;
import net.minecraft.world.entity.monster.piglin.Piglin;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q0781: {@code net/minecraft/world/entity/ai/behavior/CrossbowAttack#m_6732_} (stop).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/ai/behavior/CrossbowAttack.java.patch#2.1}:
 * {@code if (mob.isHolding(is -> is.getItem() instanceof CrossbowItem))}.
 */
public final class Q0781Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_CROSSBOW_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0781_custom_crossbow");

    @Override
    public String questionId() {
        return "Q0781";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item customCrossbow = getOrRegisterCustomCrossbow();
        CrossbowAttack<Piglin, LivingEntity> behavior = new CrossbowAttack<>();
        final String[] currentCase = new String[]{""};
        try (QuestionArena.TestHookScope hooks = QuestionArena.testHooks(ctx, () -> currentCase[0])) {
            runCase(level, behavior, "custom_crossbow", new ItemStack(customCrossbow), true, currentCase, ctx);
            runCase(level, behavior, "vanilla_crossbow", new ItemStack(Items.CROSSBOW), true, currentCase, ctx);
            runCase(level, behavior, "stick", new ItemStack(Items.STICK), false, currentCase, ctx);
        }
    }

    private static void runCase(ServerLevel level, CrossbowAttack<Piglin, LivingEntity> behavior,
                                String caseName, ItemStack held, boolean charge,
                                String[] currentCase, ScenarioContext ctx) {
        currentCase[0] = caseName;
        Piglin piglin = new Piglin(EntityType.PIGLIN, level) {
            @Override
            public void setChargingCrossbow(boolean charging) {
                TestHooks.emit("Q0781.setChargingCrossbow", "charging", charging);
                super.setChargingCrossbow(charging);
            }
        };
        try {
            if (charge) {
                CrossbowItem.setCharged(held, true);
            }
            piglin.setItemInHand(InteractionHand.MAIN_HAND, held);
            if (charge) {
                piglin.startUsingItem(InteractionHand.MAIN_HAND);
            }
            behavior.doStop(level, piglin, 0L);

            JsonObject out = new JsonObject();
            out.addProperty("case", caseName);
            out.addProperty("isUsingAfter", piglin.isUsingItem());
            ctx.recordReturn("CrossbowAttack.stop", out);
        } finally {
            piglin.discard();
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
