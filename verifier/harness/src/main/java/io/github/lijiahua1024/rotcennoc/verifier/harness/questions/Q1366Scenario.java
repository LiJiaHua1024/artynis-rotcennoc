package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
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
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1366: {@code net/minecraft/world/level/material/LavaFluid#randomTick}.
 *
 * <p>Covers both Forge edits in {@code LavaFluid.java.patch}:
 * <ul>
 *   <li>#1.1: {@code ForgeEventFactory.fireFluidPlaceBlockEvent} when spreading fire into air above lava</li>
 *   <li>#2.1: {@code isFlammable(level, pos, Direction.UP)} and {@code fireFluidPlaceBlockEvent} beside lava</li>
 * </ul>
 */
public final class Q1366Scenario implements QuestionScenario {
    private static final ResourceLocation NON_FLAMMABLE_IGNITABLE_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1366_ignitable_not_flammable");

    @Override
    public String questionId() {
        return "Q1366";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Block nonFlammableBlock = getOrRegisterNonFlammableBlock();
        BlockPos lavaPos = QuestionArena.ORIGIN;
        GameRules.BooleanValue fireTickRule = level.getGameRules().getRule(GameRules.RULE_DOFIRETICK);
        boolean origDoFireTick = fireTickRule.get();
        final String[] currentCase = new String[]{""};
        final int[] eventCount = new int[]{0};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            fireTickRule.set(true, server);

            events.on((BlockEvent.FluidPlaceBlockEvent event) -> {
                if (!lavaPos.equals(event.getLiquidPos())) {
                    return;
                }
                eventCount[0]++;
                event.setNewState(Blocks.GLOWSTONE.defaultBlockState());
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.add("pos", NbtJson.pos(event.getPos()));
                ev.add("liquidPos", NbtJson.pos(event.getLiquidPos()));
                ev.addProperty("origBlock",
                        BuiltInRegistries.BLOCK.getKey(event.getOriginalState().getBlock()).toString());
                ctx.recordEvent("FluidPlaceBlockEvent", ev);
            });

            // Seeds 0..23: flammable planks around lava at y=100, open air at y=101 (hits both #1.1 and #2.1).
            for (int s = 0; s < 24; s++) {
                currentCase[0] = "flammable_seed_" + s;
                setupRing(level, lavaPos, Blocks.OAK_PLANKS, s == 22 || s == 23);
                eventCount[0] = 0;
                Fluids.LAVA.defaultFluidState().randomTick(level, lavaPos, RandomSource.create(s));
                recordChanges(ctx, currentCase[0], level, lavaPos, eventCount[0]);
            }

            // Seeds 24..29: non-flammable stone around lava (hits ignitedByLava == false).
            for (int s = 24; s < 30; s++) {
                currentCase[0] = "stone_seed_" + s;
                setupRing(level, lavaPos, Blocks.STONE, false);
                eventCount[0] = 0;
                Fluids.LAVA.defaultFluidState().randomTick(level, lavaPos, RandomSource.create(s));
                recordChanges(ctx, currentCase[0], level, lavaPos, eventCount[0]);
            }

            // Seeds 30..39: ignitedByLava == true but isFlammable(...) == false (hits isFlammable branch#4 taken).
            for (int s = 30; s < 40; s++) {
                currentCase[0] = "ignitable_not_flammable_" + s;
                setupRing(level, lavaPos, nonFlammableBlock, false);
                eventCount[0] = 0;
                Fluids.LAVA.defaultFluidState().randomTick(level, lavaPos, RandomSource.create(s));
                recordChanges(ctx, currentCase[0], level, lavaPos, eventCount[0]);
            }

            // Cover out-of-bounds Y edges in LavaFluid#isFlammable:
            // LavaFluid#randomTick checks isLoaded(pos.offset(..., 1, ...)) before calling hasFlammableNeighbours,
            // so start at minBuildHeight - 1 (offsets to minBuildHeight, checks DOWN -> minBuildHeight - 1)
            // and maxBuildHeight - 2 (offsets to maxBuildHeight - 1, checks UP -> maxBuildHeight).
            int minY = level.getMinBuildHeight();
            int maxY = level.getMaxBuildHeight();
            BlockState[] savedMin = new BlockState[9];
            BlockPos belowMinStart = new BlockPos(lavaPos.getX(), minY - 1, lavaPos.getZ());
            BlockPos aboveMaxStart = new BlockPos(lavaPos.getX(), maxY - 2, lavaPos.getZ());
            try {
                int idx = 0;
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        BlockPos p = new BlockPos(lavaPos.getX() + dx, minY, lavaPos.getZ() + dz);
                        savedMin[idx++] = level.getBlockState(p);
                        level.setBlock(p, Blocks.AIR.defaultBlockState(), 2);
                    }
                }
                for (int s = 0; s < 32; s++) {
                    Fluids.LAVA.defaultFluidState().randomTick(level, belowMinStart, RandomSource.create(s));
                    Fluids.LAVA.defaultFluidState().randomTick(level, aboveMaxStart, RandomSource.create(s));
                }
            } finally {
                int idx = 0;
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        BlockPos p = new BlockPos(lavaPos.getX() + dx, minY, lavaPos.getZ() + dz);
                        level.setBlock(p, savedMin[idx++], 2);
                    }
                }
            }

            // Cover !level.hasChunkAt(pos) edge by ticking beside the first loaded/unloaded chunk border.
            int baseChunkX = lavaPos.getX() >> 4;
            int borderX = -1;
            for (int cx = baseChunkX; cx <= baseChunkX + 16; cx++) {
                boolean loaded = level.hasChunkAt(new BlockPos(cx * 16 + 15, lavaPos.getY(), lavaPos.getZ()));
                boolean neighborLoaded = level.hasChunkAt(new BlockPos((cx + 1) * 16, lavaPos.getY(), lavaPos.getZ()));
                if (loaded && !neighborLoaded) {
                    borderX = cx * 16 + 14;
                    break;
                }
            }
            if (borderX >= 0) {
                BlockPos borderPos = new BlockPos(borderX, lavaPos.getY(), lavaPos.getZ());
                for (int s = 0; s < 24; s++) {
                    Fluids.LAVA.defaultFluidState().randomTick(level, borderPos, RandomSource.create(s));
                }
            }
            JsonObject covOut = new JsonObject();
            covOut.addProperty("case", "boundary_coverage");
            covOut.addProperty("foundBorder", borderX >= 0);
            ctx.recordReturn("LavaFluid.randomTick", covOut);
        } finally {
            fireTickRule.set(origDoFireTick, server);
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    for (int dy = 0; dy <= 1; dy++) {
                        level.setBlock(lavaPos.offset(dx, dy, dz), Blocks.AIR.defaultBlockState(), 3);
                    }
                }
            }
        }
    }

    private static void setupRing(ServerLevel level, BlockPos lavaPos, Block ringBlock, boolean blockAbove) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                BlockPos base = lavaPos.offset(dx, 0, dz);
                if (dx == 0 && dz == 0) {
                    level.setBlock(base, Blocks.LAVA.defaultBlockState(), 3);
                } else {
                    level.setBlock(base, ringBlock.defaultBlockState(), 3);
                }
                BlockPos above = lavaPos.offset(dx, 1, dz);
                if (blockAbove && (dx != 0 || dz != 0)) {
                    level.setBlock(above, Blocks.STONE.defaultBlockState(), 3);
                } else {
                    level.setBlock(above, Blocks.AIR.defaultBlockState(), 3);
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterNonFlammableBlock() {
        Block existing = ForgeRegistries.BLOCKS.getValue(NON_FLAMMABLE_IGNITABLE_ID);
        if (ForgeRegistries.BLOCKS.containsKey(NON_FLAMMABLE_IGNITABLE_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block custom = new Block(BlockBehaviour.Properties.copy(Blocks.OAK_PLANKS).ignitedByLava()) {
                @Override
                public boolean isFlammable(BlockState state, BlockGetter level, BlockPos pos, Direction direction) {
                    return false;
                }
            };
            blockReg.register(NON_FLAMMABLE_IGNITABLE_ID, custom);
            return custom;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }

    private static void recordChanges(ScenarioContext ctx, String caseName, ServerLevel level,
                                      BlockPos lavaPos, int eventsFired) {
        JsonArray placed = new JsonArray();
        for (int dy = 0; dy <= 1; dy++) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (dy == 0 && dx == 0 && dz == 0) {
                        continue;
                    }
                    BlockPos p = lavaPos.offset(dx, dy, dz);
                    String id = BuiltInRegistries.BLOCK.getKey(level.getBlockState(p).getBlock()).toString();
                    if ("minecraft:glowstone".equals(id) || "minecraft:fire".equals(id)) {
                        JsonObject item = new JsonObject();
                        item.addProperty("dx", dx);
                        item.addProperty("dy", dy);
                        item.addProperty("dz", dz);
                        item.addProperty("block", id);
                        placed.add(item);
                    }
                }
            }
        }
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("eventsFired", eventsFired);
        out.add("placed", placed);
        ctx.recordReturn("LavaFluid.randomTick", out);
    }
}
