package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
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
 * Q1010: {@code net/minecraft/world/item/AxeItem#m_6225_} (useOn).
 *
 * <p>Covers {@code patches/net/minecraft/world/item/AxeItem.java.patch#1.1}:
 * dispatching strip, scrape, and wax-off through {@code BlockState#getToolModifiedState}.
 */
public final class Q1010Scenario implements QuestionScenario {
    private static final ResourceLocation STRIP_ID = new ResourceLocation(TestMod.MOD_ID, "q1010_strip_block");
    private static final ResourceLocation SCRAPE_ID = new ResourceLocation(TestMod.MOD_ID, "q1010_scrape_block");
    private static final ResourceLocation WAX_ID = new ResourceLocation(TestMod.MOD_ID, "q1010_wax_block");
    private static final BlockPos TARGET_POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1010";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Block stripBlock = getOrRegisterBlock(STRIP_ID, ToolActions.AXE_STRIP, Blocks.GOLD_BLOCK);
        Block scrapeBlock = getOrRegisterBlock(SCRAPE_ID, ToolActions.AXE_SCRAPE, Blocks.IRON_BLOCK);
        Block waxBlock = getOrRegisterBlock(WAX_ID, ToolActions.AXE_WAX_OFF, Blocks.DIAMOND_BLOCK);
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q1010Player", QuestionArena.ORIGIN.east(), GameType.SURVIVAL, ctx);
        try {
            runCase(ctx, level, player, stripBlock, "strip");
            runCase(ctx, level, player, scrapeBlock, "scrape");
            runCase(ctx, level, player, waxBlock, "wax_off");
            runCase(ctx, level, player, Blocks.STONE, "none");
        } finally {
            player.getInventory().clearContent();
            level.setBlock(TARGET_POS, Blocks.AIR.defaultBlockState(), 3);
        }
    }

    private static void runCase(ScenarioContext ctx, ServerLevel level, ServerPlayer player,
                                Block target, String caseName) {
        level.setBlock(TARGET_POS, target.defaultBlockState(), 3);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_AXE));
        BlockHitResult hit = new BlockHitResult(
                new Vec3(TARGET_POS.getX() + 0.5, TARGET_POS.getY() + 0.5, TARGET_POS.getZ() + 0.5),
                Direction.UP, TARGET_POS, false);
        InteractionResult res = Items.IRON_AXE.useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, hit));
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("result", res.name());
        out.addProperty("blockAfter", BuiltInRegistries.BLOCK.getKey(level.getBlockState(TARGET_POS).getBlock()).toString());
        ctx.recordReturn("AxeItem.useOn", out);
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterBlock(ResourceLocation id, ToolAction expectedAction, Block resultBlock) {
        Block existing = ForgeRegistries.BLOCKS.getValue(id);
        if (ForgeRegistries.BLOCKS.containsKey(id) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<Block> builtinBlocks = (MappedRegistry<Block>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            // Use Properties.of() instead of Properties.copy(Blocks.OAK_LOG), whose mapColor lambda reads RotatedPillarBlock.AXIS
            // and throws inside new Block(...), masking the failure behind NamespacedWrapper.freeze().
            Block block = new Block(BlockBehaviour.Properties.of()) {
                @Override
                public BlockState getToolModifiedState(BlockState state, UseOnContext context,
                                                       ToolAction toolAction, boolean simulate) {
                    return toolAction == expectedAction ? resultBlock.defaultBlockState() : null;
                }
            };
            Registry.register(builtinBlocks, id, block);
            return block;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }
}
