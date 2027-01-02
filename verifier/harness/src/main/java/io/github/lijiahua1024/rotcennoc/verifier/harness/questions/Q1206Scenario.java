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
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CactusBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.common.IPlantable;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1206: {@code net/minecraft/world/level/block/CactusBlock#m_7898_} (canSurvive).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/CactusBlock.java.patch#4.1}:
 * delegating soil check to {@code blockstate1.canSustainPlant(level, pos, Direction.UP, this)}.
 */
public final class Q1206Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_SOIL_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1206_cactus_soil");
    private static final BlockPos POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1206";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        QuestionArena.clearArena(level);
        Block customSoil = getOrRegisterCustomSoil();
        BlockState cactus = Blocks.CACTUS.defaultBlockState();
        try {
            runCase(level, "custom_soil", customSoil.defaultBlockState(), Blocks.AIR.defaultBlockState(), Blocks.AIR.defaultBlockState(), cactus, ctx);
            runCase(level, "sand_ok", Blocks.SAND.defaultBlockState(), Blocks.AIR.defaultBlockState(), Blocks.AIR.defaultBlockState(), cactus, ctx);
            runCase(level, "stone_fail", Blocks.STONE.defaultBlockState(), Blocks.AIR.defaultBlockState(), Blocks.AIR.defaultBlockState(), cactus, ctx);
            runCase(level, "sand_liquid_above", Blocks.SAND.defaultBlockState(), Blocks.WATER.defaultBlockState(), Blocks.AIR.defaultBlockState(), cactus, ctx);
            runCase(level, "sand_solid_side", Blocks.SAND.defaultBlockState(), Blocks.AIR.defaultBlockState(), Blocks.STONE.defaultBlockState(), cactus, ctx);
        } finally {
            level.setBlock(POS.below(), Blocks.STONE.defaultBlockState(), 3);
            level.setBlock(POS, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(POS.above(), Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(POS.east(), Blocks.AIR.defaultBlockState(), 3);
            QuestionArena.clearArena(level);
        }
    }

    private static void runCase(ServerLevel level, String caseName, BlockState below, BlockState above,
                                BlockState east, BlockState cactus, ScenarioContext ctx) {
        level.setBlock(POS.below(), below, 2);
        level.setBlock(POS, Blocks.AIR.defaultBlockState(), 2);
        level.setBlock(POS.above(), above, 2);
        level.setBlock(POS.east(), east, 2);
        boolean canSurvive = cactus.canSurvive(level, POS);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("canSurvive", canSurvive);
        ctx.recordReturn("CactusBlock.canSurvive", out);
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterCustomSoil() {
        Block existing = ForgeRegistries.BLOCKS.getValue(CUSTOM_SOIL_ID);
        if (ForgeRegistries.BLOCKS.containsKey(CUSTOM_SOIL_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block b = new Block(BlockBehaviour.Properties.copy(Blocks.STONE)) {
                @Override
                public boolean canSustainPlant(BlockState state, BlockGetter world, BlockPos pos,
                                               Direction facing, IPlantable plantable) {
                    return plantable instanceof CactusBlock;
                }
            };
            blockReg.register(CUSTOM_SOIL_ID, b);
            return b;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }
}
