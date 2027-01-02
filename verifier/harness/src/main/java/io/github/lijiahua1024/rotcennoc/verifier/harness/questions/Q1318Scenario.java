package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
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
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.piston.MovingPistonBlock;
import net.minecraft.world.level.block.piston.PistonMovingBlockEntity;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.PistonType;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

import java.util.UUID;

/**
 * Q1318: {@code net/minecraft/world/level/block/piston/PistonMovingBlockEntity#m_155910_} (moveCollidedEntities).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/piston/PistonMovingBlockEntity.java.patch#1.1}:
 * {@code boolean flag = blockEntity.movedState.isSlimeBlock();}.
 */
public final class Q1318Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_SLIME_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1318_custom_slime_block");
    private static final UUID STAND_UUID = UUID.fromString("00000000-0000-4000-8000-000000001318");
    private static final BlockPos PISTON_POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1318";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Block customSlime = getOrRegisterCustomSlimeBlock();
        ArmorStand stand = new ArmorStand(level,
                PISTON_POS.getX() + 0.6, PISTON_POS.getY(), PISTON_POS.getZ() + 0.5);
        stand.setUUID(STAND_UUID);
        stand.setNoGravity(true);
        level.addFreshEntity(stand);
        try {
            runCase(level, ctx, stand, "custom_slime_block", customSlime.defaultBlockState());
            runCase(level, ctx, stand, "vanilla_slime_block", Blocks.SLIME_BLOCK.defaultBlockState());
            runCase(level, ctx, stand, "stone_block", Blocks.STONE.defaultBlockState());
        } finally {
            stand.discard();
            level.setBlock(PISTON_POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    private static void runCase(ServerLevel level, ScenarioContext ctx, ArmorStand stand,
                                String caseName, BlockState movedState) {
        stand.setPos(PISTON_POS.getX() + 0.6, PISTON_POS.getY(), PISTON_POS.getZ() + 0.5);
        stand.setDeltaMovement(Vec3.ZERO);
        BlockState movingState = Blocks.MOVING_PISTON.defaultBlockState()
                .setValue(MovingPistonBlock.FACING, Direction.EAST)
                .setValue(MovingPistonBlock.TYPE, PistonType.DEFAULT);
        level.setBlock(PISTON_POS, movingState, Block.UPDATE_CLIENTS);
        PistonMovingBlockEntity be = new PistonMovingBlockEntity(
                PISTON_POS, movingState, movedState, Direction.EAST, true, false);
        level.setBlockEntity(be);
        PistonMovingBlockEntity.tick(level, PISTON_POS, movingState, be);

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.add("motionAfter", NbtJson.vec3(stand.getDeltaMovement()));
        out.add("posAfter", NbtJson.vec3(stand.position()));
        ctx.recordReturn("PistonMovingBlockEntity.moveCollidedEntities", out);
        level.setBlock(PISTON_POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterCustomSlimeBlock() {
        Block existing = ForgeRegistries.BLOCKS.getValue(CUSTOM_SLIME_ID);
        if (ForgeRegistries.BLOCKS.containsKey(CUSTOM_SLIME_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block custom = new Block(BlockBehaviour.Properties.copy(Blocks.STONE)) {
                @Override
                public boolean isSlimeBlock(BlockState state) {
                    return true;
                }
            };
            blockReg.register(CUSTOM_SLIME_ID, custom);
            return custom;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }
}
