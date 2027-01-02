package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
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
import net.minecraft.world.item.SwordItem;
import net.minecraft.world.item.Tiers;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.common.ToolAction;
import net.minecraftforge.common.ToolActions;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1183: {@code net/minecraft/world/level/block/BambooStalkBlock#m_5880_} (getDestroyProgress).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/BambooStalkBlock.java.patch#3.1}:
 * {@code return player.getMainHandItem().canPerformAction(ToolActions.SWORD_DIG) ? 1.0F : super.getDestroyProgress(...);}.
 */
public final class Q1183Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_TOOL_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1183_sword_dig_tool");
    private static final ResourceLocation NO_DIG_SWORD_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1183_no_dig_sword");

    @Override
    public String questionId() {
        return "Q1183";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        QuestionArena.clearArena(level);
        Item customTool = getOrRegisterCustomTool();
        Item noDigSword = getOrRegisterNoDigSword();

        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q1183Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        BlockState bamboo = Blocks.BAMBOO.defaultBlockState();
        level.setBlock(QuestionArena.ORIGIN, bamboo, 3);

        try {
            recordProgress(ctx, "stick", bamboo, player, level, new ItemStack(Items.STICK));
            recordProgress(ctx, "iron_sword", bamboo, player, level, new ItemStack(Items.IRON_SWORD));
            recordProgress(ctx, "non_sword_with_sword_dig", bamboo, player, level, new ItemStack(customTool));
            recordProgress(ctx, "sword_without_sword_dig", bamboo, player, level, new ItemStack(noDigSword));
        } finally {
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            level.setBlock(QuestionArena.ORIGIN, Blocks.AIR.defaultBlockState(), 3);
            QuestionArena.clearArena(level);
        }
    }

    private static void recordProgress(ScenarioContext ctx, String caseName, BlockState state,
                                       ServerPlayer player, ServerLevel level, ItemStack stack) {
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        float progress = state.getDestroyProgress(player, level, QuestionArena.ORIGIN);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("progress", NbtJson.f(progress));
        ctx.recordReturn("BambooStalkBlock.getDestroyProgress", out);
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterCustomTool() {
        Item existing = ForgeRegistries.ITEMS.getValue(CUSTOM_TOOL_ID);
        if (ForgeRegistries.ITEMS.containsKey(CUSTOM_TOOL_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item item = new Item(new Item.Properties()) {
                @Override
                public boolean canPerformAction(ItemStack stack, ToolAction toolAction) {
                    return ToolActions.SWORD_DIG.equals(toolAction);
                }
            };
            itemReg.register(CUSTOM_TOOL_ID, item);
            return item;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterNoDigSword() {
        Item existing = ForgeRegistries.ITEMS.getValue(NO_DIG_SWORD_ID);
        if (ForgeRegistries.ITEMS.containsKey(NO_DIG_SWORD_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item item = new SwordItem(Tiers.IRON, 3, -2.4F, new Item.Properties()) {
                @Override
                public boolean canPerformAction(ItemStack stack, ToolAction toolAction) {
                    return false;
                }
            };
            itemReg.register(NO_DIG_SWORD_ID, item);
            return item;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
