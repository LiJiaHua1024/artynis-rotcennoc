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
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1084: {@code net/minecraft/world/item/ShovelItem#m_6225_} (useOn).
 *
 * <p>Covers {@code ShovelItem.java.patch#1.1} ({@code getToolModifiedState(context, SHOVEL_FLATTEN, false)})
 * and {@code #1.2} ({@code level.isEmptyBlock(pos.above())}).
 */
public final class Q1084Scenario implements QuestionScenario {
    private static final ResourceLocation FLATTEN_BLOCK_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1084_flattenable_block");
    private static final BlockPos TARGET_POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1084";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Block customBlock = getOrRegisterCustomBlock();
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q1084Player", TARGET_POS.offset(0, 0, 2), GameType.SURVIVAL, ctx);

        try {
            // Case 1 (#1.1): custom block flattened via getToolModifiedState hook.
            runCase(ctx, level, player, customBlock.defaultBlockState(), Blocks.AIR.defaultBlockState(), "custom_flatten_air_above");
            // Case 2 (#1.2): blocked above by stone.
            runCase(ctx, level, player, customBlock.defaultBlockState(), Blocks.STONE.defaultBlockState(), "custom_flatten_stone_above");
            // Case 3: vanilla grass block.
            runCase(ctx, level, player, Blocks.GRASS_BLOCK.defaultBlockState(), Blocks.AIR.defaultBlockState(), "grass_air_above");
            // Case 4: non-flattenable stone.
            runCase(ctx, level, player, Blocks.STONE.defaultBlockState(), Blocks.AIR.defaultBlockState(), "stone_pass");
        } finally {
            level.setBlock(TARGET_POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(TARGET_POS.above(), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    private static void runCase(ScenarioContext ctx, ServerLevel level, ServerPlayer player,
                                BlockState ground, BlockState above, String caseName) {
        level.setBlock(TARGET_POS, ground, Block.UPDATE_CLIENTS);
        level.setBlock(TARGET_POS.above(), above, Block.UPDATE_CLIENTS);
        ItemStack shovel = new ItemStack(Items.IRON_SHOVEL);
        player.setItemInHand(InteractionHand.MAIN_HAND, shovel);
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(TARGET_POS), Direction.UP, TARGET_POS, false);
        InteractionResult res = Items.IRON_SHOVEL.useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, hit));

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("result", res.name());
        out.addProperty("blockAfter", BuiltInRegistries.BLOCK.getKey(level.getBlockState(TARGET_POS).getBlock()).toString());
        ctx.recordReturn("ShovelItem.useOn", out);
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterCustomBlock() {
        Block existing = ForgeRegistries.BLOCKS.getValue(FLATTEN_BLOCK_ID);
        if (ForgeRegistries.BLOCKS.containsKey(FLATTEN_BLOCK_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block b = new Block(BlockBehaviour.Properties.copy(Blocks.STONE)) {
                @Override
                public BlockState getToolModifiedState(BlockState state, UseOnContext context,
                                                       ToolAction toolAction, boolean simulate) {
                    if (toolAction == ToolActions.SHOVEL_FLATTEN) {
                        return Blocks.GOLD_BLOCK.defaultBlockState();
                    }
                    return null;
                }
            };
            blockReg.register(FLATTEN_BLOCK_ID, b);
            return b;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }
}
