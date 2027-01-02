package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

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
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.PoweredRailBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.block.state.properties.RailShape;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1259: {@code net/minecraft/world/level/block/PoweredRailBlock#findPoweredRailSignal}.
 *
 * <p>Covers {@code PoweredRailBlock.java.patch#2.1}: reading {@code state.getValue(getShapeProperty())}
 * instead of the hardcoded {@code PoweredRailBlock.SHAPE} field. Uses
 * {@link BlockStateProperties#RAIL_SHAPE} (10-value property) instead of
 * {@link PoweredRailBlock#SHAPE} (6-value straight property) without adding mutable static fields.
 */
public final class Q1259Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_RAIL_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1259_custom_powered_rail");

    @Override
    public String questionId() {
        return "Q1259";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Block customRailBlock = getOrRegisterCustomRail();
        BlockPos pos = QuestionArena.ORIGIN;
        BlockPos nextPos = pos.south();
        BlockPos prevPos = pos.north();
        BlockPos torchPos = nextPos.below();
        BlockPos posBelow = pos.below();
        BlockPos prevBelow = prevPos.below();
        BlockState savedPos = level.getBlockState(pos);
        BlockState savedNext = level.getBlockState(nextPos);
        BlockState savedPrev = level.getBlockState(prevPos);
        BlockState savedTorch = level.getBlockState(torchPos);
        BlockState savedPosBelow = level.getBlockState(posBelow);
        BlockState savedPrevBelow = level.getBlockState(prevBelow);

        try {
            // Solid floor under all rail positions so neighborChanged never pops rails into air.
            level.setBlock(posBelow, Blocks.STONE.defaultBlockState(), 2);
            level.setBlock(prevBelow, Blocks.STONE.defaultBlockState(), 2);
            level.setBlock(torchPos, Blocks.REDSTONE_BLOCK.defaultBlockState(), 2);
            // Custom powered rail whose shape property is NOT PoweredRailBlock.SHAPE (catches #2.1).
            BlockState customState = customRailBlock.defaultBlockState()
                    .setValue(BlockStateProperties.RAIL_SHAPE, RailShape.NORTH_SOUTH)
                    .setValue(PoweredRailBlock.POWERED, true);
            level.setBlock(pos, customState, 2);
            level.setBlock(nextPos, customState, 2);
            level.setBlock(prevPos, Blocks.AIR.defaultBlockState(), 2);
            // Trigger updateState -> findPoweredRailSignal via neighborChanged.
            boolean customThrew = false;
            boolean customPowered = false;
            try {
                customRailBlock.neighborChanged(customState, level, pos, Blocks.REDSTONE_BLOCK, nextPos, false);
                BlockState afterCustom = level.getBlockState(pos);
                customPowered = afterCustom.hasProperty(PoweredRailBlock.POWERED)
                        && afterCustom.getValue(PoweredRailBlock.POWERED);
            } catch (IllegalArgumentException ex) {
                customThrew = true;
            }
            JsonObject customOut = new JsonObject();
            customOut.addProperty("case", "custom_shape_property");
            customOut.addProperty("threw", customThrew);
            customOut.addProperty("powered", customPowered);
            ctx.recordReturn("PoweredRailBlock.findPoweredRailSignal", customOut);

            // Exercise vanilla PoweredRailBlock across shapes for coverage.
            RailShape[] shapes = {
                    RailShape.NORTH_SOUTH,
                    RailShape.EAST_WEST,
                    RailShape.ASCENDING_EAST,
                    RailShape.ASCENDING_WEST,
                    RailShape.ASCENDING_NORTH,
                    RailShape.ASCENDING_SOUTH
            };
            for (RailShape shape : shapes) {
                BlockState vState = Blocks.POWERED_RAIL.defaultBlockState()
                        .setValue(PoweredRailBlock.SHAPE, shape)
                        .setValue(PoweredRailBlock.POWERED, false);
                level.setBlock(pos, vState, 2);
                Blocks.POWERED_RAIL.neighborChanged(vState, level, pos, Blocks.STONE, nextPos, false);
                BlockState afterVanilla = level.getBlockState(pos);
                JsonObject vOut = new JsonObject();
                vOut.addProperty("case", "vanilla_" + shape.name());
                vOut.addProperty("powered", afterVanilla.hasProperty(PoweredRailBlock.POWERED)
                        && afterVanilla.getValue(PoweredRailBlock.POWERED));
                ctx.recordReturn("PoweredRailBlock.findPoweredRailSignal", vOut);
            }
        } finally {
            level.setBlock(prevBelow, savedPrevBelow, 2);
            level.setBlock(posBelow, savedPosBelow, 2);
            level.setBlock(torchPos, savedTorch, 2);
            level.setBlock(prevPos, savedPrev, 2);
            level.setBlock(nextPos, savedNext, 2);
            level.setBlock(pos, savedPos, 2);
        }
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterCustomRail() {
        Block existing = ForgeRegistries.BLOCKS.getValue(CUSTOM_RAIL_ID);
        if (ForgeRegistries.BLOCKS.containsKey(CUSTOM_RAIL_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block custom = new PoweredRailBlock(BlockBehaviour.Properties.copy(Blocks.POWERED_RAIL), true) {
                @Override
                public Property<RailShape> getShapeProperty() {
                    return BlockStateProperties.RAIL_SHAPE;
                }

                @Override
                protected void registerDefaultState() {
                    this.registerDefaultState(this.stateDefinition.any()
                            .setValue(BlockStateProperties.RAIL_SHAPE, RailShape.NORTH_SOUTH)
                            .setValue(POWERED, Boolean.FALSE)
                            .setValue(WATERLOGGED, Boolean.FALSE));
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
