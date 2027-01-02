package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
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
import net.minecraft.util.RandomSource;
import net.minecraft.util.valueproviders.ConstantInt;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.LevelSimulatedReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.feature.configurations.TreeConfiguration;
import net.minecraft.world.level.levelgen.feature.featuresize.TwoLayersFeatureSize;
import net.minecraft.world.level.levelgen.feature.foliageplacers.BlobFoliagePlacer;
import net.minecraft.world.level.levelgen.feature.stateproviders.BlockStateProvider;
import net.minecraft.world.level.levelgen.feature.trunkplacers.StraightTrunkPlacer;
import net.minecraft.world.level.levelgen.feature.trunkplacers.TrunkPlacer;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;

/**
 * Q1355: {@code net/minecraft/world/level/levelgen/feature/trunkplacers/TrunkPlacer#m_226169_}
 * (setDirtAt).
 *
 * <p>Covers {@code TrunkPlacer.java.patch#1.1}: checking
 * {@code state.onTreeGrow(level, setter, random, pos, config)} before falling back to
 * {@code config.forceDirt || !isDirt(level, pos)}.
 */
public final class Q1355Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_SOIL_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1355_tree_grow_soil");
    private static final BlockPos POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1355";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Block customSoil = getOrRegisterCustomSoil();
        TreeConfiguration configNoForce = baseBuilder().build();
        TreeConfiguration configForce = baseBuilder().forceDirt().build();

        try {
            // Key discriminator: onTreeGrow returns true and emits GOLD_BLOCK; vanilla emits DIRT.
            probe(ctx, level, "custom_soil_force_dirt", customSoil.defaultBlockState(), configForce);
            probe(ctx, level, "custom_soil_no_force", customSoil.defaultBlockState(), configNoForce);
            probe(ctx, level, "stone_force_dirt", Blocks.STONE.defaultBlockState(), configForce);
            probe(ctx, level, "stone_no_force", Blocks.STONE.defaultBlockState(), configNoForce);
            probe(ctx, level, "grass_no_force", Blocks.GRASS_BLOCK.defaultBlockState(), configNoForce);
        } finally {
            level.setBlock(POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    private static void probe(ScenarioContext ctx, ServerLevel level, String caseName,
                              BlockState ground, TreeConfiguration config) {
        level.setBlock(POS, ground, Block.UPDATE_CLIENTS);
        List<String> placed = new ArrayList<>();
        ExposedTrunkPlacer.callSetDirtAt(
                level,
                (p, s) -> placed.add(BuiltInRegistries.BLOCK.getKey(s.getBlock()).toString()),
                RandomSource.create(1355L),
                POS,
                config
        );
        JsonArray arr = new JsonArray();
        for (String b : placed) {
            arr.add(b);
        }
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.add("placed", arr);
        ctx.recordReturn("TrunkPlacer.setDirtAt", out);
    }

    private static TreeConfiguration.TreeConfigurationBuilder baseBuilder() {
        return new TreeConfiguration.TreeConfigurationBuilder(
                BlockStateProvider.simple(Blocks.OAK_LOG),
                new StraightTrunkPlacer(4, 2, 0),
                BlockStateProvider.simple(Blocks.OAK_LEAVES),
                new BlobFoliagePlacer(ConstantInt.of(2), ConstantInt.of(0), 3),
                new TwoLayersFeatureSize(1, 0, 1)
        );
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
            Block soil = new Block(BlockBehaviour.Properties.copy(Blocks.STONE)) {
                @Override
                public boolean onTreeGrow(BlockState state, LevelReader level,
                                          BiConsumer<BlockPos, BlockState> placeFunction,
                                          RandomSource randomSource, BlockPos pos, TreeConfiguration config) {
                    placeFunction.accept(pos, Blocks.GOLD_BLOCK.defaultBlockState());
                    return true;
                }
            };
            blockReg.register(CUSTOM_SOIL_ID, soil);
            return soil;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }

    private static final class ExposedTrunkPlacer extends StraightTrunkPlacer {
        private ExposedTrunkPlacer() {
            super(1, 0, 0);
        }

        static void callSetDirtAt(LevelSimulatedReader level, BiConsumer<BlockPos, BlockState> setter,
                                  RandomSource random, BlockPos pos, TreeConfiguration config) {
            TrunkPlacer.setDirtAt(level, setter, random, pos, config);
        }
    }
}
