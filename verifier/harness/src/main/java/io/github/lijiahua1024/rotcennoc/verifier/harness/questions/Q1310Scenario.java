package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ConduitBlockEntity;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ServerLevelData;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1310: {@code net/minecraft/world/level/block/entity/ConduitBlockEntity#m_155414_} (updateShape).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/entity/ConduitBlockEntity.java.patch#1.1}:
 * checking {@code blockstate.isConduitFrame(level, pos, conduitPos)} instead of vanilla block list.
 */
public final class Q1310Scenario implements QuestionScenario {
    private static final ResourceLocation FRAME_ID = new ResourceLocation(TestMod.MOD_ID, "q1310_conduit_frame");
    private static final BlockPos CENTER = QuestionArena.ORIGIN.above(2);

    @Override
    public String questionId() {
        return "Q1310";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Block frame = getOrRegisterFrameBlock();
        long origGameTime = level.getGameTime();
        try {
            // Fill 3x3x3 water volume around conduit.
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        level.setBlock(CENTER.offset(dx, dy, dz), Blocks.WATER.defaultBlockState(), 2);
                    }
                }
            }
            // Place 16-block vertical XY ring at radius 2 using custom conduit frame block.
            for (int d = -2; d <= 2; d++) {
                level.setBlock(CENTER.offset(d, -2, 0), frame.defaultBlockState(), 2);
                level.setBlock(CENTER.offset(d, 2, 0), frame.defaultBlockState(), 2);
                level.setBlock(CENTER.offset(-2, d, 0), frame.defaultBlockState(), 2);
                level.setBlock(CENTER.offset(2, d, 0), frame.defaultBlockState(), 2);
            }
            level.setBlock(CENTER, Blocks.CONDUIT.defaultBlockState(), 2);
            ConduitBlockEntity be = new ConduitBlockEntity(CENTER, Blocks.CONDUIT.defaultBlockState());
            if (level.getLevelData() instanceof ServerLevelData sld) {
                sld.setGameTime(40L);
            }
            ConduitBlockEntity.serverTick(level, CENTER, Blocks.CONDUIT.defaultBlockState(), be);
            JsonObject out = new JsonObject();
            out.addProperty("active", be.isActive());
            ctx.recordReturn("ConduitBlockEntity.updateShape", out);
        } finally {
            if (level.getLevelData() instanceof ServerLevelData sld) {
                sld.setGameTime(origGameTime);
            }
            for (int dx = -2; dx <= 2; dx++) {
                for (int dy = -2; dy <= 2; dy++) {
                    for (int dz = -2; dz <= 2; dz++) {
                        level.setBlock(CENTER.offset(dx, dy, dz), Blocks.AIR.defaultBlockState(), 2);
                    }
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterFrameBlock() {
        Block existing = ForgeRegistries.BLOCKS.getValue(FRAME_ID);
        if (ForgeRegistries.BLOCKS.containsKey(FRAME_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<Block> builtinBlocks = (MappedRegistry<Block>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block block = new Block(BlockBehaviour.Properties.copy(Blocks.STONE)) {
                @Override
                public boolean isConduitFrame(BlockState state, LevelReader level, BlockPos pos, BlockPos conduit) {
                    return true;
                }
            };
            Registry.register(builtinBlocks, FRAME_ID, block);
            return block;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }
}
