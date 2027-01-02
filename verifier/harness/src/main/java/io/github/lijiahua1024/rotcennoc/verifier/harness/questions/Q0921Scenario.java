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
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ShieldItem;
import net.minecraft.world.level.GameType;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q0921: {@code net/minecraft/world/entity/player/Player#m_36384_} (disableShield).
 *
 * <p>Covers {@code Player.java.patch#28.1}: adding cooldown to
 * {@code this.getUseItem().getItem()} instead of hardcoded {@link Items#SHIELD}.
 */
public final class Q0921Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_SHIELD_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0921_custom_shield");

    @Override
    public String questionId() {
        return "Q0921";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item customShield = getOrRegisterCustomShield();
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0921Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);

        try {
            // Case 1: Holding custom shield -> Forge cools down customShield, reverted vanilla cools down Items.SHIELD.
            player.getCooldowns().removeCooldown(customShield);
            player.getCooldowns().removeCooldown(Items.SHIELD);
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(customShield));
            player.startUsingItem(InteractionHand.MAIN_HAND);
            player.disableShield(true);
            recordCooldowns(ctx, "custom_shield_sprinting", player, customShield);

            // Case 2: Holding vanilla shield.
            player.stopUsingItem();
            player.getCooldowns().removeCooldown(customShield);
            player.getCooldowns().removeCooldown(Items.SHIELD);
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.SHIELD));
            player.startUsingItem(InteractionHand.MAIN_HAND);
            player.disableShield(true);
            recordCooldowns(ctx, "vanilla_shield_sprinting", player, customShield);
        } finally {
            player.stopUsingItem();
            player.getCooldowns().removeCooldown(customShield);
            player.getCooldowns().removeCooldown(Items.SHIELD);
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        }
    }

    private static void recordCooldowns(ScenarioContext ctx, String caseName, ServerPlayer player, Item customShield) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("customShieldOnCooldown", player.getCooldowns().isOnCooldown(customShield));
        out.addProperty("vanillaShieldOnCooldown", player.getCooldowns().isOnCooldown(Items.SHIELD));
        out.addProperty("stillUsing", player.isUsingItem());
        ctx.recordReturn("Player.disableShield", out);
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterCustomShield() {
        Item existing = ForgeRegistries.ITEMS.getValue(CUSTOM_SHIELD_ID);
        if (ForgeRegistries.ITEMS.containsKey(CUSTOM_SHIELD_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item shield = new ShieldItem(new Item.Properties().durability(100));
            itemReg.register(CUSTOM_SHIELD_ID, shield);
            return shield;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
