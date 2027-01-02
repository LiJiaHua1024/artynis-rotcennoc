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
import net.minecraft.world.entity.projectile.FishingHook;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraftforge.common.ToolAction;
import net.minecraftforge.common.ToolActions;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

import java.util.UUID;

/**
 * Q0940: {@code net/minecraft/world/entity/projectile/FishingHook#m_37136_} (shouldStopFishing).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/projectile/FishingHook.java.patch#1.1}:
 * checking {@code ToolActions.FISHING_ROD_CAST} on main/off hand instead of {@code Items.FISHING_ROD}.
 */
public final class Q0940Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_ROD_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0940_custom_fishing_rod");
    private static final UUID HOOK_UUID_PREFIX = UUID.fromString("00000000-0000-4000-8000-000000000940");

    @Override
    public String questionId() {
        return "Q0940";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item customRod = getOrRegisterCustomRod();
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0940Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        FishingHook prevFishing = player.fishing;
        ItemStack prevMain = player.getMainHandItem().copy();
        ItemStack prevOff = player.getOffhandItem().copy();
        try {
            runCase(level, ctx, player, "custom_rod_main_hand", new ItemStack(customRod), ItemStack.EMPTY, 1L);
            runCase(level, ctx, player, "custom_rod_off_hand", ItemStack.EMPTY, new ItemStack(customRod), 2L);
            runCase(level, ctx, player, "vanilla_rod_main_hand", new ItemStack(Items.FISHING_ROD), ItemStack.EMPTY, 3L);
            runCase(level, ctx, player, "empty_both_hands", ItemStack.EMPTY, ItemStack.EMPTY, 4L);
        } finally {
            player.setItemInHand(InteractionHand.MAIN_HAND, prevMain);
            player.setItemInHand(InteractionHand.OFF_HAND, prevOff);
            player.fishing = prevFishing;
        }
    }

    private static void runCase(ServerLevel level, ScenarioContext ctx, ServerPlayer player,
                                String caseName, ItemStack mainHand, ItemStack offHand, long uuidSuffix) {
        player.setItemInHand(InteractionHand.MAIN_HAND, mainHand);
        player.setItemInHand(InteractionHand.OFF_HAND, offHand);
        FishingHook hook = new FishingHook(player, level, 0, 0);
        hook.setUUID(new UUID(HOOK_UUID_PREFIX.getMostSignificantBits(),
                HOOK_UUID_PREFIX.getLeastSignificantBits() + uuidSuffix));
        hook.setPos(player.getX(), player.getY() + 1.0, player.getZ());
        level.addFreshEntity(hook);
        try {
            hook.tick();
            JsonObject out = new JsonObject();
            out.addProperty("case", caseName);
            out.addProperty("hookRemoved", hook.isRemoved());
            ctx.recordReturn("FishingHook.shouldStopFishing", out);
        } finally {
            hook.discard();
            player.fishing = null;
        }
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterCustomRod() {
        Item existing = ForgeRegistries.ITEMS.getValue(CUSTOM_ROD_ID);
        if (ForgeRegistries.ITEMS.containsKey(CUSTOM_ROD_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item custom = new Item(new Item.Properties().stacksTo(1)) {
                @Override
                public boolean canPerformAction(ItemStack stack, ToolAction toolAction) {
                    return toolAction == ToolActions.FISHING_ROD_CAST;
                }
            };
            itemReg.register(CUSTOM_ROD_ID, custom);
            return custom;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
