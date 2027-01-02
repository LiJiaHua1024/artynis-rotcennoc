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
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q0919: {@code net/minecraft/world/entity/player/Player#m_36319_} (tryToStartFallFlying).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/player/Player.java.patch#32.1}:
 * checking {@code itemstack.canElytraFly(this)} instead of {@code is(Items.ELYTRA) && isFlyEnabled}.
 */
public final class Q0919Scenario implements QuestionScenario {
    private static final ResourceLocation WINGS_ID = new ResourceLocation(TestMod.MOD_ID, "q0919_custom_wings");

    @Override
    public String questionId() {
        return "Q0919";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item customWings = getOrRegisterCustomWings();
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0919Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        try {
            runCase(ctx, player, "custom_wings", new ItemStack(customWings));
            runCase(ctx, player, "vanilla_elytra", new ItemStack(Items.ELYTRA));
            runCase(ctx, player, "iron_chestplate", new ItemStack(Items.IRON_CHESTPLATE));
        } finally {
            player.stopFallFlying();
            player.setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY);
        }
    }

    private static void runCase(ScenarioContext ctx, ServerPlayer player, String caseName, ItemStack chest) {
        player.stopFallFlying();
        player.setOnGround(false);
        player.setItemSlot(EquipmentSlot.CHEST, chest);
        boolean started = player.tryToStartFallFlying();
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("started", started);
        out.addProperty("fallFlying", player.isFallFlying());
        ctx.recordReturn("Player.tryToStartFallFlying", out);
        player.stopFallFlying();
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterCustomWings() {
        Item existing = ForgeRegistries.ITEMS.getValue(WINGS_ID);
        if (ForgeRegistries.ITEMS.containsKey(WINGS_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item wings = new Item(new Item.Properties().stacksTo(1)) {
                @Override
                public boolean canElytraFly(ItemStack stack, LivingEntity entity) {
                    return true;
                }
            };
            itemReg.register(WINGS_ID, wings);
            return wings;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
