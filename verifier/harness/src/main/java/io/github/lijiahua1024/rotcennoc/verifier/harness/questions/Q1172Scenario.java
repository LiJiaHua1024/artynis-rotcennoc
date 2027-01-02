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
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.SignalGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1172: {@code net/minecraft/world/level/SignalGetter#m_277185_} (getSignal).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/SignalGetter.java.patch#1.1}:
 * checks {@code state.shouldCheckWeakPower(this, pos, dir)} instead of {@code isRedstoneConductor}.
 */
public final class Q1172Scenario implements QuestionScenario {
    private static final ResourceLocation WEAK_POWER_BLOCK_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1172_weak_power_block");
    private static final BlockPos TEST_POS = QuestionArena.ORIGIN.above();
    private static final BlockPos TORCH_POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1172";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Block weakPowerBlock = getOrRegisterWeakPowerBlock();
        try {
            level.setBlock(TORCH_POS.below(), Blocks.STONE.defaultBlockState(), 3);
            level.setBlock(TORCH_POS, Blocks.REDSTONE_TORCH.defaultBlockState(), 3);

            // Case 1: non-conductor block returning shouldCheckWeakPower=true -> Forge 15, vanilla 0.
            runCase(ctx, level, "custom_should_check_weak_power", weakPowerBlock);

            // Case 2: vanilla glass (shouldCheckWeakPower=false, conductor=false) -> 0.
            runCase(ctx, level, "vanilla_glass", Blocks.GLASS);

            // Case 3: vanilla stone (conductor=true) -> 15.
            runCase(ctx, level, "vanilla_stone", Blocks.STONE);
        } finally {
            level.setBlock(TEST_POS, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(TORCH_POS, Blocks.AIR.defaultBlockState(), 3);
        }
    }

    private static void runCase(ScenarioContext ctx, ServerLevel level, String caseName, Block block) {
        level.setBlock(TEST_POS, block.defaultBlockState(), 3);
        int signal = level.getSignal(TEST_POS, Direction.NORTH);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("signal", signal);
        ctx.recordReturn("SignalGetter.getSignal", out);
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterWeakPowerBlock() {
        Block existing = ForgeRegistries.BLOCKS.getValue(WEAK_POWER_BLOCK_ID);
        if (ForgeRegistries.BLOCKS.containsKey(WEAK_POWER_BLOCK_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block block = new Block(BlockBehaviour.Properties.copy(Blocks.GLASS)) {
                @Override
                public boolean isRedstoneConductor(BlockState state, BlockGetter getter, BlockPos pos) {
                    return false;
                }

                @Override
                public boolean shouldCheckWeakPower(BlockState state, SignalGetter level, BlockPos pos, Direction side) {
                    return true;
                }
            };
            blockReg.register(WEAK_POWER_BLOCK_ID, block);
            return block;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }
}
