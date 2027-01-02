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
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ConcretePowderBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

import java.util.UUID;

/**
 * Q0849: {@code net/minecraft/world/entity/item/FallingBlockEntity#m_8119_} (tick).
 *
 * <p>Covers {@code FallingBlockEntity.java.patch#1.1} and {@code #1.2}: checking
 * {@code blockState.canBeHydrated(...)} instead of {@code FluidTags.WATER} both at the entity's
 * current position and along high-velocity raycasts.
 */
public final class Q0849Scenario implements QuestionScenario {
    private static final ResourceLocation LAVA_POWDER_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0849_lava_powder");
    private static final BlockPos BASE = QuestionArena.ORIGIN;
    private static final UUID FBE1_UUID = UUID.fromString("00000000-0000-4000-8000-000000000849");
    private static final UUID FBE2_UUID = UUID.fromString("00000000-0000-4000-8000-00000000084a");

    @Override
    public String questionId() {
        return "Q0849";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Block powder = getOrRegisterPowder();
        BlockPos pos1 = BASE.above();
        BlockPos pos2Start = BASE.offset(4, 3, 0);
        BlockPos pos2Lava = BASE.offset(4, 1, 0);
        BlockPos pos3Start = BASE.offset(-4, 3, 0);

        BlockState origPos1Below = level.getBlockState(pos1.below());
        try {
            // Case 1 (#1.1): powder falling entity inside LAVA at its current position.
            // Keep gravity disabled and fill pos1.below() with lava so the entity stays in lava during tick().
            level.setBlock(pos1, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(pos1.below(), Blocks.LAVA.defaultBlockState(), Block.UPDATE_CLIENTS);
            FallingBlockEntity fbe1 = FallingBlockEntity.fall(level, pos1, powder.defaultBlockState());
            fbe1.setUUID(FBE1_UUID);
            fbe1.setNoGravity(true);
            fbe1.setDeltaMovement(0.0, 0.0, 0.0);
            level.setBlock(pos1, Blocks.LAVA.defaultBlockState(), Block.UPDATE_CLIENTS);
            try {
                fbe1.tick();
                recordCase(ctx, "in_place_lava", level.getBlockState(pos1).getBlock(), fbe1.isRemoved());
            } finally {
                fbe1.discard();
            }

            // Case 2 (#1.2): fast-moving powder entity (d0 > 1.0) raycasting into LAVA source block below.
            level.setBlock(pos2Start, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(pos2Start.below(), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(pos2Lava, Blocks.LAVA.defaultBlockState(), Block.UPDATE_CLIENTS);
            FallingBlockEntity fbe2 = FallingBlockEntity.fall(level, pos2Start, powder.defaultBlockState());
            fbe2.setUUID(FBE2_UUID);
            fbe2.xo = pos2Start.getX() + 0.5;
            fbe2.yo = pos2Start.getY();
            fbe2.zo = pos2Start.getZ() + 0.5;
            fbe2.setDeltaMovement(0.0, -2.0, 0.0);
            try {
                fbe2.tick();
                recordCase(ctx, "raycast_lava", level.getBlockState(pos2Lava).getBlock(), fbe2.isRemoved());
            } finally {
                fbe2.discard();
            }

            // Case 3: fast-moving powder entity over open air (raycast misses).
            level.setBlock(pos3Start, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(pos3Start.below(), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(pos3Start.below(2), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            FallingBlockEntity fbe3 = FallingBlockEntity.fall(level, pos3Start, powder.defaultBlockState());
            fbe3.setUUID(UUID.fromString("00000000-0000-4000-8000-00000000084b"));
            fbe3.xo = pos3Start.getX() + 0.5;
            fbe3.yo = pos3Start.getY();
            fbe3.zo = pos3Start.getZ() + 0.5;
            fbe3.setDeltaMovement(0.0, -2.0, 0.0);
            try {
                fbe3.tick();
                recordCase(ctx, "raycast_air", level.getBlockState(pos3Start.below(2)).getBlock(), fbe3.isRemoved());
            } finally {
                fbe3.discard();
            }

            // Case 4: fast-moving powder entity raycasting into WATER (non-hydrating for custom powder; covers branch#8 taken).
            level.setBlock(pos3Start, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(pos3Start.below(), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(pos3Start.below(2), Blocks.WATER.defaultBlockState(), Block.UPDATE_CLIENTS);
            FallingBlockEntity fbe4 = FallingBlockEntity.fall(level, pos3Start, powder.defaultBlockState());
            fbe4.setUUID(UUID.fromString("00000000-0000-4000-8000-00000000084c"));
            fbe4.xo = pos3Start.getX() + 0.5;
            fbe4.yo = pos3Start.getY();
            fbe4.zo = pos3Start.getZ() + 0.5;
            fbe4.setDeltaMovement(0.0, -2.0, 0.0);
            try {
                fbe4.tick();
                recordCase(ctx, "raycast_water", level.getBlockState(pos3Start.below(2)).getBlock(), fbe4.isRemoved());
            } finally {
                fbe4.discard();
            }
        } finally {
            level.setBlock(pos1, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(pos1.below(), origPos1Below, Block.UPDATE_CLIENTS);
            level.setBlock(pos2Start, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(pos2Start.below(), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(pos2Lava, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(pos3Start, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(pos3Start.below(), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(pos3Start.below(2), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    private static void recordCase(ScenarioContext ctx, String caseName, Block blockAtTarget, boolean entityRemoved) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("blockAtTarget", BuiltInRegistries.BLOCK.getKey(blockAtTarget).toString());
        out.addProperty("entityRemoved", entityRemoved);
        ctx.recordReturn("FallingBlockEntity.tick", out);
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterPowder() {
        Block existing = ForgeRegistries.BLOCKS.getValue(LAVA_POWDER_ID);
        if (ForgeRegistries.BLOCKS.containsKey(LAVA_POWDER_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block b = new ConcretePowderBlock(Blocks.GOLD_BLOCK, BlockBehaviour.Properties.copy(Blocks.SAND)) {
                @Override
                public boolean canBeHydrated(BlockState state, BlockGetter level, BlockPos pos,
                                             FluidState fluid, BlockPos fluidPos) {
                    return fluid.is(FluidTags.LAVA);
                }
            };
            blockReg.register(LAVA_POWDER_ID, b);
            return b;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }
}
