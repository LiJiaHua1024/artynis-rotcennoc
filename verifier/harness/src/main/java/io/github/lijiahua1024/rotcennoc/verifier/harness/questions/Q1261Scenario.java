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
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.PoweredRailBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.block.state.properties.RailShape;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Q1261: {@code net/minecraft/world/level/block/PoweredRailBlock#m_6360_} (updateState).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/PoweredRailBlock.java.patch#4.1}:
 * {@code if (state.getValue(getShapeProperty()).isAscending())} instead of reading {@code SHAPE} directly.
 */
public final class Q1261Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_RAIL_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1261_custom_powered_rail");
    private static final BlockPos RAIL_POS = QuestionArena.ORIGIN;
    private static final BlockPos POWER_POS = RAIL_POS.east();
    private static final BlockPos NORTH_POS = RAIL_POS.north();

    @Override
    public String questionId() {
        return "Q1261";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        PoweredRailBlock customRail = getOrRegisterCustomRail();
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            final List<Integer> notifiedDy = new ArrayList<>();
            final String[] currentCase = new String[]{""};
            events.on((BlockEvent.NeighborNotifyEvent event) -> {
                if (currentCase[0].isEmpty()) {
                    return;
                }
                BlockPos pos = event.getPos();
                if (pos.getX() == RAIL_POS.getX() && pos.getZ() == RAIL_POS.getZ()) {
                    notifiedDy.add(pos.getY() - RAIL_POS.getY());
                }
            });

            level.setBlock(RAIL_POS.below(), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(NORTH_POS, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(POWER_POS, Blocks.REDSTONE_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS);

            // Case 1: getShapeProperty() (custom_shape) is ASCENDING_NORTH, while SHAPE is NORTH_SOUTH.
            // Forge calls updateNeighborsAt(pos.above(), this); reverted vanilla skips pos.above().
            BlockState ascendingCustom = customRail.defaultBlockState()
                    .setValue(customShapeProp(), RailShape.ASCENDING_NORTH)
                    .setValue(PoweredRailBlock.SHAPE, RailShape.NORTH_SOUTH)
                    .setValue(PoweredRailBlock.POWERED, false);
            runCase(level, ctx, currentCase, notifiedDy, customRail, "ascending_turn_on", ascendingCustom);

            // Case 2: getShapeProperty() (custom_shape) is NORTH_SOUTH, while SHAPE is ASCENDING_NORTH.
            // Covers the isAscending() == false branch on Forge.
            BlockState flatCustom = customRail.defaultBlockState()
                    .setValue(customShapeProp(), RailShape.NORTH_SOUTH)
                    .setValue(PoweredRailBlock.SHAPE, RailShape.ASCENDING_NORTH)
                    .setValue(PoweredRailBlock.POWERED, false);
            runCase(level, ctx, currentCase, notifiedDy, customRail, "flat_turn_on", flatCustom);

            // Case 3: already powered -> flag1 == flag, no state change or neighbor notify.
            BlockState alreadyPowered = customRail.defaultBlockState()
                    .setValue(customShapeProp(), RailShape.ASCENDING_NORTH)
                    .setValue(PoweredRailBlock.SHAPE, RailShape.NORTH_SOUTH)
                    .setValue(PoweredRailBlock.POWERED, true);
            runCase(level, ctx, currentCase, notifiedDy, customRail, "ascending_already_powered", alreadyPowered);
        } finally {
            level.setBlock(RAIL_POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(POWER_POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(NORTH_POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    private static void runCase(ServerLevel level, ScenarioContext ctx, String[] currentCase,
                                List<Integer> notifiedDy, PoweredRailBlock rail,
                                String caseName, BlockState initialState) {
        currentCase[0] = "";
        level.setBlock(RAIL_POS, initialState, Block.UPDATE_CLIENTS);
        notifiedDy.clear();

        currentCase[0] = caseName;
        rail.neighborChanged(level.getBlockState(RAIL_POS), level, RAIL_POS, Blocks.REDSTONE_BLOCK, POWER_POS, false);
        currentCase[0] = "";

        BlockState after = level.getBlockState(RAIL_POS);
        Collections.sort(notifiedDy);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("poweredAfter", after.getBlock() == rail && after.getValue(PoweredRailBlock.POWERED));
        JsonArray dyArr = new JsonArray();
        for (int dy : notifiedDy) {
            dyArr.add(dy);
        }
        out.add("notifiedDy", dyArr);
        ctx.recordReturn("PoweredRailBlock.updateState", out);
    }

    private static EnumProperty<RailShape> customShapeProp() {
        return EnumProperty.create("custom_shape", RailShape.class);
    }

    @SuppressWarnings("unchecked")
    private static PoweredRailBlock getOrRegisterCustomRail() {
        Block existing = ForgeRegistries.BLOCKS.getValue(CUSTOM_RAIL_ID);
        if (ForgeRegistries.BLOCKS.containsKey(CUSTOM_RAIL_ID) && existing instanceof PoweredRailBlock rail) {
            return rail;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            PoweredRailBlock custom = new PoweredRailBlock(BlockBehaviour.Properties.copy(Blocks.POWERED_RAIL)) {
                @Override
                public Property<RailShape> getShapeProperty() {
                    return customShapeProp();
                }

                @Override
                protected void registerDefaultState() {
                    this.registerDefaultState(this.stateDefinition.any()
                            .setValue(customShapeProp(), RailShape.NORTH_SOUTH)
                            .setValue(PoweredRailBlock.SHAPE, RailShape.NORTH_SOUTH)
                            .setValue(PoweredRailBlock.POWERED, Boolean.FALSE)
                            .setValue(PoweredRailBlock.WATERLOGGED, Boolean.FALSE));
                }

                @Override
                protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
                    builder.add(customShapeProp(), PoweredRailBlock.SHAPE,
                            PoweredRailBlock.POWERED, PoweredRailBlock.WATERLOGGED);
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
