package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.ToolAction;
import net.minecraftforge.common.ToolActions;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1037: {@code net/minecraft/world/item/HoeItem#useOn}.
 *
 * <p>Covers {@code HoeItem.java.patch#2.1}: resolving tilled state via
 * {@code state.getToolModifiedState(ctx, ToolActions.HOE_TILL, false)} instead of
 * {@code HoeItem.TILLABLES}.
 */
public final class Q1037Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_TILL_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1037_custom_tillable");

    @Override
    public String questionId() {
        return "Q1037";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Block customTillable = getOrRegisterCustomTillable();
        BlockPos pos = QuestionArena.ORIGIN;
        BlockPos above = pos.above();
        BlockState prevPos = level.getBlockState(pos);
        BlockState prevAbove = level.getBlockState(above);
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q1037Player", above, GameType.SURVIVAL, ctx);

        String[] currentCase = {""};
        boolean[] cancelEvent = {false};
        BlockState[] overrideState = {null};
        int[] eventCount = {0};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((BlockEvent.BlockToolModificationEvent event) -> {
                if (event.getPos().equals(pos) && event.getToolAction() == ToolActions.HOE_TILL) {
                    eventCount[0]++;
                    if (cancelEvent[0]) {
                        event.setCanceled(true);
                    } else if (overrideState[0] != null) {
                        event.setFinalState(overrideState[0]);
                    }
                    JsonObject out = new JsonObject();
                    out.addProperty("case", currentCase[0]);
                    out.addProperty("canceled", cancelEvent[0]);
                    ctx.recordEvent("BlockToolModificationEvent", out);
                }
            });

            // Case 1: custom block overriding getToolModifiedState (catches #2.1 directly).
            runCase(ctx, level, player, pos, above, customTillable.defaultBlockState(), Blocks.AIR.defaultBlockState(),
                    Direction.UP, currentCase, cancelEvent, overrideState, eventCount, "custom_tillable", false, null);

            // Case 2: vanilla dirt, event canceled -> stays dirt.
            runCase(ctx, level, player, pos, above, Blocks.DIRT.defaultBlockState(), Blocks.AIR.defaultBlockState(),
                    Direction.UP, currentCase, cancelEvent, overrideState, eventCount, "dirt_cancel_event", true, null);

            // Case 3: vanilla dirt, event overrides final state to SAND.
            runCase(ctx, level, player, pos, above, Blocks.DIRT.defaultBlockState(), Blocks.AIR.defaultBlockState(),
                    Direction.UP, currentCase, cancelEvent, overrideState, eventCount, "dirt_override_sand", false, Blocks.SAND.defaultBlockState());

            // Case 4: vanilla dirt, default -> farmland.
            runCase(ctx, level, player, pos, above, Blocks.DIRT.defaultBlockState(), Blocks.AIR.defaultBlockState(),
                    Direction.UP, currentCase, cancelEvent, overrideState, eventCount, "dirt_default", false, null);

            // Case 5: stone -> PASS.
            runCase(ctx, level, player, pos, above, Blocks.STONE.defaultBlockState(), Blocks.AIR.defaultBlockState(),
                    Direction.UP, currentCase, cancelEvent, overrideState, eventCount, "stone_pass", false, null);
        } finally {
            level.setBlock(above, prevAbove, 2);
            level.setBlock(pos, prevPos, 2);
        }
    }

    private static void runCase(
            ScenarioContext ctx,
            ServerLevel level,
            ServerPlayer player,
            BlockPos pos,
            BlockPos above,
            BlockState targetState,
            BlockState aboveState,
            Direction face,
            String[] currentCase,
            boolean[] cancelEvent,
            BlockState[] overrideState,
            int[] eventCount,
            String caseName,
            boolean cancel,
            BlockState override) {
        currentCase[0] = caseName;
        cancelEvent[0] = cancel;
        overrideState[0] = override;
        eventCount[0] = 0;
        level.setBlock(pos, targetState, 2);
        level.setBlock(above, aboveState, 2);
        ItemStack hoe = new ItemStack(Items.IRON_HOE);
        player.setItemInHand(InteractionHand.MAIN_HAND, hoe);
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(pos), face, pos, false);
        InteractionResult res = hoe.useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, hit));
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("result", res.name());
        out.addProperty("eventCount", eventCount[0]);
        out.addProperty("afterBlock", BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock()).toString());
        ctx.recordReturn("HoeItem.useOn", out);
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterCustomTillable() {
        Block existing = ForgeRegistries.BLOCKS.getValue(CUSTOM_TILL_ID);
        if (ForgeRegistries.BLOCKS.containsKey(CUSTOM_TILL_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block custom = new Block(BlockBehaviour.Properties.copy(Blocks.STONE)) {
                @Override
                public BlockState getToolModifiedState(BlockState state, UseOnContext context, ToolAction toolAction, boolean simulate) {
                    if (toolAction == ToolActions.HOE_TILL) {
                        return Blocks.GOLD_BLOCK.defaultBlockState();
                    }
                    return null;
                }
            };
            blockReg.register(CUSTOM_TILL_ID, custom);
            return custom;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }
}
