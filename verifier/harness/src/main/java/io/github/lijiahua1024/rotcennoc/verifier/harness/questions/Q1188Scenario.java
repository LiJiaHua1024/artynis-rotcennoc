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
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.PoweredRailBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.RailShape;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1188: {@code net/minecraft/world/level/block/BaseRailBlock#m_6861_} (neighborChanged).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/BaseRailBlock.java.patch#3.1}:
 * calling {@code getRailDirection(state, level, pos, null)} instead of reading {@code getShapeProperty()}.
 */
public final class Q1188Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_RAIL_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1188_custom_rail");
    private static final BlockPos RAIL_POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1188";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        PoweredRailBlock customRail = getOrRegisterCustomRail();
        try {
            level.setBlock(RAIL_POS.below(), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(RAIL_POS.north(), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            BlockState state = customRail.defaultBlockState().setValue(PoweredRailBlock.SHAPE, RailShape.NORTH_SOUTH);
            level.setBlock(RAIL_POS, state, Block.UPDATE_CLIENTS);

            customRail.neighborChanged(state, level, RAIL_POS, Blocks.STONE, RAIL_POS.below(), false);
            BlockState after = level.getBlockState(RAIL_POS);

            JsonObject out = new JsonObject();
            out.addProperty("railRemained", after.is(customRail));
            out.addProperty("blockAfter", BuiltInRegistries.BLOCK.getKey(after.getBlock()).toString());
            ctx.recordReturn("BaseRailBlock.neighborChanged", out);
        } finally {
            level.setBlock(RAIL_POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(RAIL_POS.below(), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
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
                public RailShape getRailDirection(BlockState state, BlockGetter world, BlockPos pos, AbstractMinecart cart) {
                    return RailShape.ASCENDING_NORTH;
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
