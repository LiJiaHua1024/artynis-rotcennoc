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
import net.minecraft.world.level.GameType;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q0741: {@code net/minecraft/world/entity/LivingEntity#m_21323_} (updateFallFlying).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/LivingEntity.java.patch#48.1}:
 * calling {@code itemstack.canElytraFly(this) && itemstack.elytraFlightTick(this, fallFlyTicks)}.
 */
public final class Q0741Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_ELYTRA_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0741_custom_elytra");
    private static final ResourceLocation STOP_ELYTRA_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0741_stop_elytra");

    @Override
    public String questionId() {
        return "Q0741";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item customElytra = getOrRegisterElytra(CUSTOM_ELYTRA_ID, true);
        Item stopElytra = getOrRegisterElytra(STOP_ELYTRA_ID, false);
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0741Player", QuestionArena.ORIGIN.above(10), GameType.SURVIVAL, ctx);
        player.setNoGravity(true);
        try {
            runCase(ctx, player, "custom_elytra_flies", new ItemStack(customElytra));
            runCase(ctx, player, "custom_elytra_stops", new ItemStack(stopElytra));
            runCase(ctx, player, "plain_empty_chest", ItemStack.EMPTY);
        } finally {
            player.discard();
        }
    }

    private static void runCase(ScenarioContext ctx, ServerPlayer player, String caseName, ItemStack chest) {
        player.setItemSlot(EquipmentSlot.CHEST, chest);
        player.setOnGround(false);
        player.startFallFlying();
        player.aiStep();

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("stillFallFlying", player.isFallFlying());
        out.addProperty("damageAfter", chest.isEmpty() ? -1 : chest.getDamageValue());
        ctx.recordReturn("LivingEntity.updateFallFlying", out);
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterElytra(ResourceLocation id, boolean allowFlightTick) {
        Item existing = ForgeRegistries.ITEMS.getValue(id);
        if (ForgeRegistries.ITEMS.containsKey(id) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item custom = new Item(new Item.Properties().durability(100)) {
                @Override
                public boolean canElytraFly(ItemStack stack, LivingEntity entity) {
                    return true;
                }

                @Override
                public boolean elytraFlightTick(ItemStack stack, LivingEntity entity, int flightTicks) {
                    if (allowFlightTick) {
                        stack.setDamageValue(stack.getDamageValue() + 1);
                    }
                    return allowFlightTick;
                }
            };
            itemReg.register(id, custom);
            return custom;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
