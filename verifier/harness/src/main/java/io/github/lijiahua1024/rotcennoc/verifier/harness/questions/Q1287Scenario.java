package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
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
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.TripWireBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.common.ToolAction;
import net.minecraftforge.common.ToolActions;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1287: {@code net/minecraft/world/level/block/TripWireBlock#playerWillDestroy}.
 *
 * <p>Covers {@code TripWireBlock.java.patch#1.1}: checking
 * {@code canPerformAction(ToolActions.SHEARS_DISARM)} instead of {@code is(Items.SHEARS)}.
 */
public final class Q1287Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_SHEARS_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1287_custom_disarm_tool");

    @Override
    public String questionId() {
        return "Q1287";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item customDisarm = getOrRegisterCustomTool();
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q1287Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        BlockPos pos = QuestionArena.ORIGIN;

        try {
            runCase(ctx, level, player, pos, "custom_shears_disarm", new ItemStack(customDisarm));
            runCase(ctx, level, player, pos, "vanilla_shears", new ItemStack(Items.SHEARS));
            runCase(ctx, level, player, pos, "stick_no_action", new ItemStack(Items.STICK));
            runCase(ctx, level, player, pos, "empty_hand", ItemStack.EMPTY);
        } finally {
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
        }
    }

    private static void runCase(ScenarioContext ctx, ServerLevel level, ServerPlayer player,
                                BlockPos pos, String caseName, ItemStack tool) {
        BlockState initial = Blocks.TRIPWIRE.defaultBlockState().setValue(TripWireBlock.DISARMED, false);
        level.setBlock(pos, initial, 3);
        player.setItemInHand(InteractionHand.MAIN_HAND, tool);
        Blocks.TRIPWIRE.playerWillDestroy(level, pos, initial, player);
        BlockState after = level.getBlockState(pos);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("disarmedAfter", after.is(Blocks.TRIPWIRE) && after.getValue(TripWireBlock.DISARMED));
        ctx.recordReturn("TripWireBlock.playerWillDestroy", out);
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterCustomTool() {
        Item existing = ForgeRegistries.ITEMS.getValue(CUSTOM_SHEARS_ID);
        if (ForgeRegistries.ITEMS.containsKey(CUSTOM_SHEARS_ID) && existing != null) {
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
                    return ToolActions.SHEARS_DISARM.equals(toolAction);
                }
            };
            itemReg.register(CUSTOM_SHEARS_ID, custom);
            return custom;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
