package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.RecordingPacketListener;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

import java.util.UUID;

/**
 * Q0929: {@code net/minecraft/world/entity/player/Player#blockUsingShield}.
 *
 * <p>Covers {@code Player.java.patch#13.1}: calling
 * {@code attacker.getMainHandItem().canDisableShield(useItem, this, attacker)} instead of
 * {@code attacker.canDisableShield()}.
 */
public final class Q0929Scenario implements QuestionScenario {
    private static final ResourceLocation BREAKER_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0929_shield_breaker");

    @Override
    public String questionId() {
        return "Q0929";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item customBreaker = getOrRegisterBreaker();
        ServerPlayer player = new ServerPlayer(server, level,
                new GameProfile(UUID.fromString("00000000-0000-0000-0000-000000000929"), "Q0929Player")) {
            @Override
            public boolean isBlocking() {
                return true;
            }
        };
        RecordingPacketListener.attach(server, player, ctx, false);
        player.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
        player.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
        player.setYRot(0.0F);
        player.setXRot(0.0F);
        player.yHeadRot = 0.0F;
        player.yBodyRot = 0.0F;

        // Place zombie directly in front of player (facing south, +Z).
        runCase(ctx, level, player, "custom_breaker", new ItemStack(customBreaker));
        runCase(ctx, level, player, "vanilla_stick", new ItemStack(Items.STICK));
        runCase(ctx, level, player, "vanilla_iron_axe", new ItemStack(Items.IRON_AXE));
    }

    private static void runCase(ScenarioContext ctx, ServerLevel level, ServerPlayer player, String caseName, ItemStack weapon) {
        Zombie zombie = EntityType.ZOMBIE.create(level);
        if (zombie == null) {
            throw new IllegalStateException("Failed to create Zombie for Q0929");
        }
        try {
            zombie.setPos(player.getX(), player.getY(), player.getZ() + 1.0);
            zombie.setItemInHand(InteractionHand.MAIN_HAND, weapon);
            player.getCooldowns().removeCooldown(Items.SHIELD);
            player.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.SHIELD));
            player.startUsingItem(InteractionHand.OFF_HAND);
            // Force useItemRemaining low enough that isBlocking() returns true immediately.
            for (int i = 0; i < 6; i++) {
                player.tick();
            }
            player.invulnerableTime = 0;
            player.hurt(level.damageSources().mobAttack(zombie), 4.0F);
            boolean shieldOnCooldown = player.getCooldowns().isOnCooldown(Items.SHIELD);
            boolean stillUsing = player.isUsingItem();

            JsonObject out = new JsonObject();
            out.addProperty("case", caseName);
            out.addProperty("shieldOnCooldown", shieldOnCooldown);
            out.addProperty("stillUsing", stillUsing);
            ctx.recordReturn("Player.blockUsingShield", out);
        } finally {
            player.stopUsingItem();
            player.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
            player.getCooldowns().removeCooldown(Items.SHIELD);
            zombie.discard();
        }
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterBreaker() {
        Item existing = ForgeRegistries.ITEMS.getValue(BREAKER_ID);
        if (ForgeRegistries.ITEMS.containsKey(BREAKER_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item breaker = new Item(new Item.Properties()) {
                @Override
                public boolean canDisableShield(ItemStack stack, ItemStack shield, LivingEntity entity, LivingEntity attacker) {
                    return true;
                }
            };
            itemReg.register(BREAKER_ID, breaker);
            return breaker;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
