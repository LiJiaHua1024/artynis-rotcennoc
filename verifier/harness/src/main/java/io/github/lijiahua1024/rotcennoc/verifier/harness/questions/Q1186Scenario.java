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
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RailBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.RailShape;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1186: {@code net/minecraft/world/level/block/BaseRailBlock#m_5940_} (getShape).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/BaseRailBlock.java.patch#2.1}:
 * invoking {@code getRailDirection(state, level, pos, null)} when {@code state.is(this)}.
 */
public final class Q1186Scenario implements QuestionScenario {
    private static final ResourceLocation RAIL_ID = new ResourceLocation(TestMod.MOD_ID, "q1186_custom_rail");
    private static final BlockPos RAIL_POS = QuestionArena.ORIGIN;
    private static final BlockPos MARKER_POS = RAIL_POS.above();

    @Override
    public String questionId() {
        return "Q1186";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Block rail = getOrRegisterRail();
        try {
            level.setBlock(MARKER_POS, Blocks.AIR.defaultBlockState(), 2);
            rail.getShape(rail.defaultBlockState(), level, RAIL_POS, CollisionContext.empty());
            boolean calledOnMatch = level.getBlockState(MARKER_POS).is(Blocks.GOLD_BLOCK);

            level.setBlock(MARKER_POS, Blocks.AIR.defaultBlockState(), 2);
            rail.getShape(Blocks.STONE.defaultBlockState(), level, RAIL_POS, CollisionContext.empty());
            boolean calledOnMismatch = level.getBlockState(MARKER_POS).is(Blocks.GOLD_BLOCK);

            level.setBlock(MARKER_POS, Blocks.AIR.defaultBlockState(), 2);
            rail.getShape(rail.defaultBlockState().setValue(RailBlock.SHAPE, RailShape.ASCENDING_EAST),
                    level, RAIL_POS, CollisionContext.empty());
            boolean calledOnAscending = level.getBlockState(MARKER_POS).is(Blocks.GOLD_BLOCK);

            JsonObject out = new JsonObject();
            out.addProperty("calledOnMatch", calledOnMatch);
            out.addProperty("calledOnMismatch", calledOnMismatch);
            out.addProperty("calledOnAscending", calledOnAscending);
            ctx.recordReturn("BaseRailBlock.getShape", out);
        } finally {
            level.setBlock(MARKER_POS, Blocks.AIR.defaultBlockState(), 3);
        }
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterRail() {
        Block existing = ForgeRegistries.BLOCKS.getValue(RAIL_ID);
        if (ForgeRegistries.BLOCKS.containsKey(RAIL_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<Block> builtinBlocks = (MappedRegistry<Block>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block block = new RailBlock(BlockBehaviour.Properties.copy(Blocks.RAIL)) {
                @Override
                public RailShape getRailDirection(BlockState state, BlockGetter world, BlockPos pos,
                                                  AbstractMinecart cart) {
                    if (world instanceof ServerLevel sl) {
                        sl.setBlock(pos.above(), Blocks.GOLD_BLOCK.defaultBlockState(), 2);
                    }
                    return super.getRailDirection(state, world, pos, cart);
                }
            };
            Registry.register(builtinBlocks, RAIL_ID, block);
            return block;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }
}
