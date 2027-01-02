package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DetectorRailBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.block.state.properties.RailShape;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1224: {@code net/minecraft/world/level/block/DetectorRailBlock#m_7926_} (createBlockStateDefinition).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/DetectorRailBlock.java.patch#3.1}:
 * adding {@code getShapeProperty()} instead of {@code SHAPE} directly.
 */
public final class Q1224Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_RAIL_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1224_custom_detector_rail");

    @Override
    public String questionId() {
        return "Q1224";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        DetectorRailBlock customRail = getOrRegisterCustomDetectorRail();
        BlockState defaultState = customRail.defaultBlockState();
        JsonObject out = new JsonObject();
        out.addProperty("hasCustomShapeProp", customRail.getStateDefinition().getProperty("custom_shape") != null);
        out.addProperty("hasVanillaShapeProp", customRail.getStateDefinition().getProperty("shape") != null);
        out.addProperty("hasPoweredProp", defaultState.hasProperty(DetectorRailBlock.POWERED));
        out.addProperty("hasWaterloggedProp", defaultState.hasProperty(DetectorRailBlock.WATERLOGGED));
        ctx.recordReturn("DetectorRailBlock.createBlockStateDefinition", out);
    }

    private static EnumProperty<RailShape> customShapeProp() {
        return EnumProperty.create("custom_shape", RailShape.class);
    }

    @SuppressWarnings("unchecked")
    private static DetectorRailBlock getOrRegisterCustomDetectorRail() {
        Block existing = ForgeRegistries.BLOCKS.getValue(CUSTOM_RAIL_ID);
        if (ForgeRegistries.BLOCKS.containsKey(CUSTOM_RAIL_ID) && existing instanceof DetectorRailBlock rail) {
            return rail;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            DetectorRailBlock custom = new DetectorRailBlock(BlockBehaviour.Properties.copy(Blocks.DETECTOR_RAIL)) {
                @Override
                public Property<RailShape> getShapeProperty() {
                    return customShapeProp();
                }

                @Override
                protected void registerDefaultState() {
                    if (this.stateDefinition.getProperty("custom_shape") != null) {
                        this.registerDefaultState(this.stateDefinition.any()
                                .setValue(customShapeProp(), RailShape.NORTH_SOUTH)
                                .setValue(DetectorRailBlock.POWERED, Boolean.FALSE)
                                .setValue(DetectorRailBlock.WATERLOGGED, Boolean.FALSE));
                    }
                }
            };
            blockReg.register(CUSTOM_RAIL_ID, custom);
            return custom;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }
}
