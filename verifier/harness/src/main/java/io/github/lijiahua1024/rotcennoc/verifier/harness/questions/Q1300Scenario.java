package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StainedGlassBlock;
import net.minecraft.world.level.block.entity.BeaconBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ServerLevelData;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

import java.util.List;

/**
 * Q1300: {@code net/minecraft/world/level/block/entity/BeaconBlockEntity#m_155107_} (tick).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/entity/BeaconBlockEntity.java.patch#1.1}:
 * {@code float[] afloat = blockstate.getBeaconColorMultiplier(level, blockpos, pos); if (afloat != null)}.
 */
public final class Q1300Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_COLOR_BLOCK_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1300_custom_beam_block");
    private static final ResourceLocation SUPPRESSED_GLASS_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1300_suppressed_glass");
    private static final BlockPos BEACON_POS =
            new BlockPos(QuestionArena.ORIGIN.getX(), 260, QuestionArena.ORIGIN.getZ());

    @Override
    public String questionId() {
        return "Q1300";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Block customColorBlock = getOrRegisterCustomColorBlock();
        Block suppressedGlass = getOrRegisterSuppressedGlass();

        ServerLevelData levelData = (ServerLevelData) level.getLevelData();
        long prevGameTime = level.getGameTime();
        BlockPos filterPos = BEACON_POS.above();
        try {
            levelData.setGameTime(80L);
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    level.setBlock(BEACON_POS.offset(dx, -1, dz), Blocks.IRON_BLOCK.defaultBlockState(), 3);
                }
            }
            for (int dy = 0; dy <= 3; dy++) {
                level.setBlock(BEACON_POS.above(dy), Blocks.AIR.defaultBlockState(), 3);
            }

            runCase(level, ctx, "custom_non_beam_block", customColorBlock.defaultBlockState(), filterPos);
            runCase(level, ctx, "suppressed_stained_glass", suppressedGlass.defaultBlockState(), filterPos);
            runCase(level, ctx, "vanilla_blue_glass", Blocks.BLUE_STAINED_GLASS.defaultBlockState(), filterPos);
            runCase(level, ctx, "air_only", Blocks.AIR.defaultBlockState(), filterPos);
        } finally {
            levelData.setGameTime(prevGameTime);
            for (int dy = 0; dy <= 3; dy++) {
                level.setBlock(BEACON_POS.above(dy), Blocks.AIR.defaultBlockState(), 3);
            }
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    level.setBlock(BEACON_POS.offset(dx, -1, dz), Blocks.AIR.defaultBlockState(), 3);
                }
            }
        }
    }

    private static void runCase(ServerLevel level, ScenarioContext ctx, String caseName,
                                BlockState aboveState, BlockPos filterPos) {
        level.setBlock(BEACON_POS, Blocks.AIR.defaultBlockState(), 3);
        level.setBlock(filterPos, Blocks.AIR.defaultBlockState(), 3);
        level.setBlock(BEACON_POS, Blocks.BEACON.defaultBlockState(), 3);
        level.setBlock(filterPos, aboveState, Block.UPDATE_INVISIBLE);

        BlockEntity be = level.getBlockEntity(BEACON_POS);
        BeaconBlockEntity beacon = (BeaconBlockEntity) be;
        BlockState beaconState = level.getBlockState(BEACON_POS);
        BeaconBlockEntity.tick(level, BEACON_POS, beaconState, beacon);
        BeaconBlockEntity.tick(level, BEACON_POS, beaconState, beacon);

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        List<BeaconBlockEntity.BeaconBeamSection> sections = beacon.getBeamSections();
        out.addProperty("sectionCount", sections.size());
        JsonArray arr = new JsonArray();
        for (BeaconBlockEntity.BeaconBeamSection sec : sections) {
            JsonObject sObj = new JsonObject();
            sObj.addProperty("height", sec.getHeight());
            float[] c = sec.getColor();
            JsonArray rgb = new JsonArray();
            for (float v : c) {
                rgb.add(NbtJson.f(v));
            }
            sObj.add("color", rgb);
            arr.add(sObj);
        }
        out.add("sections", arr);
        ctx.recordReturn("BeaconBlockEntity.tick", out);
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterCustomColorBlock() {
        Block existing = ForgeRegistries.BLOCKS.getValue(CUSTOM_COLOR_BLOCK_ID);
        if (ForgeRegistries.BLOCKS.containsKey(CUSTOM_COLOR_BLOCK_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block custom = new Block(BlockBehaviour.Properties.copy(Blocks.GLASS)) {
                @Override
                public float[] getBeaconColorMultiplier(BlockState state, LevelReader level, BlockPos pos, BlockPos beaconPos) {
                    return new float[]{0.25F, 0.50F, 0.75F};
                }
            };
            blockReg.register(CUSTOM_COLOR_BLOCK_ID, custom);
            return custom;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterSuppressedGlass() {
        Block existing = ForgeRegistries.BLOCKS.getValue(SUPPRESSED_GLASS_ID);
        if (ForgeRegistries.BLOCKS.containsKey(SUPPRESSED_GLASS_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block suppressed = new StainedGlassBlock(DyeColor.RED, BlockBehaviour.Properties.copy(Blocks.RED_STAINED_GLASS)) {
                @Override
                public float[] getBeaconColorMultiplier(BlockState state, LevelReader level, BlockPos pos, BlockPos beaconPos) {
                    return null;
                }
            };
            blockReg.register(SUPPRESSED_GLASS_ID, suppressed);
            return suppressed;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }
}
