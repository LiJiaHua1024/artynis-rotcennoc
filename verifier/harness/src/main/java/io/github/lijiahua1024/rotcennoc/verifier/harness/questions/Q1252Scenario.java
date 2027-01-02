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
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.common.IPlantable;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1252: {@code net/minecraft/world/level/block/MushroomBlock#m_7898_} (canSurvive).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/MushroomBlock.java.patch#1.1}:
 * {@code return level.getRawBrightness(pos, 0) < 13 && blockstate.canSustainPlant(level, below, Direction.UP, this);}.
 */
public final class Q1252Scenario implements QuestionScenario {
    private static final ResourceLocation SOIL_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1252_non_solid_mushroom_soil");
    private static final ResourceLocation ANTI_STONE_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1252_solid_anti_mushroom");
    private static final BlockPos TARGET_POS = QuestionArena.ORIGIN.above(1);
    private static final BlockPos BELOW_POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1252";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        QuestionArena.clearArena(level);
        Block customSoil = getOrRegisterBlock(SOIL_ID, true);
        Block antiStone = getOrRegisterBlock(ANTI_STONE_ID, false);
        BlockState mushroom = Blocks.BROWN_MUSHROOM.defaultBlockState();

        // Build an enclosed dark shell around TARGET_POS so raw brightness is < 13.
        buildRoofAndWalls(level, Blocks.STONE.defaultBlockState());
        flushLight(level);
        try {
            record(level, mushroom, "custom_soil_dark", customSoil.defaultBlockState(), ctx);
            record(level, mushroom, "anti_stone_dark", antiStone.defaultBlockState(), ctx);
            record(level, mushroom, "mycelium_dark", Blocks.MYCELIUM.defaultBlockState(), ctx);

            // Brighten with glowstone next to TARGET_POS (raw brightness >= 13).
            level.setBlock(TARGET_POS.east(), Blocks.GLOWSTONE.defaultBlockState(), 3);
            flushLight(level);
            record(level, mushroom, "custom_soil_bright", customSoil.defaultBlockState(), ctx);
        } finally {
            buildRoofAndWalls(level, Blocks.AIR.defaultBlockState());
            level.setBlock(TARGET_POS.east(), Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(BELOW_POS, Blocks.AIR.defaultBlockState(), 3);
            flushLight(level);
            QuestionArena.clearArena(level);
        }
    }

    private static void flushLight(ServerLevel level) {
        level.getChunkSource().getLightEngine().checkBlock(TARGET_POS);
        for (int i = 0; i < 64 && level.getChunkSource().getLightEngine().hasLightWork(); i++) {
            level.getChunkSource().getLightEngine().runLightUpdates();
        }
    }

    private static void buildRoofAndWalls(ServerLevel level, BlockState mat) {
        for (int dx = -3; dx <= 3; dx++) {
            for (int dy = -2; dy <= 3; dy++) {
                for (int dz = -3; dz <= 3; dz++) {
                    if (dx == 0 && dz == 0 && (dy == 0 || dy == -1)) {
                        continue;
                    }
                    if (Math.abs(dx) == 3 || Math.abs(dz) == 3 || dy == 3 || dy == -2) {
                        level.setBlock(TARGET_POS.offset(dx, dy, dz), mat, 3);
                    } else if (mat.is(Blocks.STONE) && (Math.abs(dx) == 2 || Math.abs(dz) == 2 || dy == 2)) {
                        level.setBlock(TARGET_POS.offset(dx, dy, dz), mat, 3);
                    } else if (mat.isAir()) {
                        level.setBlock(TARGET_POS.offset(dx, dy, dz), mat, 3);
                    }
                }
            }
        }
    }

    private static void record(ServerLevel level, BlockState mushroom, String caseName,
                               BlockState belowState, ScenarioContext ctx) {
        level.setBlock(BELOW_POS, belowState, 3);
        flushLight(level);
        int rawBrightness = level.getRawBrightness(TARGET_POS, 0);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("canSurvive", mushroom.canSurvive(level, TARGET_POS));
        out.addProperty("brightnessUnder13", rawBrightness < 13);
        out.addProperty("rawBrightness", rawBrightness);
        ctx.recordReturn("MushroomBlock.canSurvive", out);
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterBlock(ResourceLocation id, boolean sustainsPlant) {
        Block existing = ForgeRegistries.BLOCKS.getValue(id);
        if (ForgeRegistries.BLOCKS.containsKey(id) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            BlockBehaviour.Properties props = sustainsPlant
                    ? BlockBehaviour.Properties.copy(Blocks.GLASS).noOcclusion()
                    : BlockBehaviour.Properties.copy(Blocks.STONE);
            Block block = new Block(props) {
                @Override
                public boolean canSustainPlant(BlockState state, BlockGetter world, BlockPos pos,
                                               Direction facing, IPlantable plantable) {
                    return sustainsPlant;
                }
            };
            blockReg.register(id, block);
            return block;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }
}
