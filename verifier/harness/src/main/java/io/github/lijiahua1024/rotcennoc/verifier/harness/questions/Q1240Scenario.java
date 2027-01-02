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
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1240: {@code net/minecraft/world/level/block/FireBlock#m_53485_} (isValidFireLocation).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/FireBlock.java.patch#6.1}:
 * calling {@code canCatchFire(level, neighborPos, face.getOpposite())} instead of vanilla {@code canBurn}.
 */
public final class Q1240Scenario implements QuestionScenario {
    private static final ResourceLocation FLAMMABLE_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1240_flammable_block");
    private static final BlockPos FIRE_POS = QuestionArena.ORIGIN.above();
    private static final BlockPos SIDE_POS = FIRE_POS.west();

    @Override
    public String questionId() {
        return "Q1240";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Block flammable = getOrRegisterFlammableBlock();
        try {
            level.setBlock(FIRE_POS.below(), Blocks.AIR.defaultBlockState(), 2);
            level.setBlock(SIDE_POS, flammable.defaultBlockState(), 2);
            boolean customSurvive = Blocks.FIRE.canSurvive(Blocks.FIRE.defaultBlockState(), level, FIRE_POS);

            level.setBlock(SIDE_POS, Blocks.STONE.defaultBlockState(), 2);
            boolean stoneSurvive = Blocks.FIRE.canSurvive(Blocks.FIRE.defaultBlockState(), level, FIRE_POS);

            JsonObject out = new JsonObject();
            out.addProperty("customFlammableCanSurvive", customSurvive);
            out.addProperty("stoneCanSurvive", stoneSurvive);
            ctx.recordReturn("FireBlock.isValidFireLocation", out);
        } finally {
            level.setBlock(SIDE_POS, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(FIRE_POS.below(), Blocks.AIR.defaultBlockState(), 3);
        }
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterFlammableBlock() {
        Block existing = ForgeRegistries.BLOCKS.getValue(FLAMMABLE_ID);
        if (ForgeRegistries.BLOCKS.containsKey(FLAMMABLE_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<Block> builtinBlocks = (MappedRegistry<Block>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block block = new Block(BlockBehaviour.Properties.copy(Blocks.STONE)) {
                @Override
                public boolean isFlammable(BlockState state, BlockGetter level, BlockPos pos, Direction direction) {
                    return true;
                }

                @Override
                public int getFlammability(BlockState state, BlockGetter level, BlockPos pos, Direction direction) {
                    return 60;
                }
            };
            Registry.register(builtinBlocks, FLAMMABLE_ID, block);
            return block;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }
}
