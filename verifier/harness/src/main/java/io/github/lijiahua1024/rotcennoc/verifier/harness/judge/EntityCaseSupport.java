package io.github.lijiahua1024.rotcennoc.verifier.harness.judge;

import io.github.lijiahua1024.rotcennoc.testmod.TestBedBlock;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;

/** Shared helpers for the entity / bed / dimension random cases. */
final class EntityCaseSupport {
    private EntityCaseSupport() {
    }

    static Entity create(ServerLevel level, String id) {
        return switch (id) {
            case "minecraft:pig" -> EntityType.PIG.create(level);
            case "minecraft:cow" -> EntityType.COW.create(level);
            case "minecraft:sheep" -> EntityType.SHEEP.create(level);
            case "minecraft:chicken" -> EntityType.CHICKEN.create(level);
            default -> throw new IllegalArgumentException("Unknown entity " + id);
        };
    }

    static Direction facing(String name) {
        return switch (name) {
            case "north" -> Direction.NORTH;
            case "south" -> Direction.SOUTH;
            case "east" -> Direction.EAST;
            case "west" -> Direction.WEST;
            default -> throw new IllegalArgumentException("Unknown facing " + name);
        };
    }

    static void placeBed(ServerLevel level, BlockPos head, Direction facing) {
        BlockPos foot = head.relative(facing.getOpposite());
        level.setBlock(foot, Blocks.RED_BED.defaultBlockState()
                .setValue(BedBlock.FACING, facing).setValue(BedBlock.PART, BedPart.FOOT)
                .setValue(BedBlock.OCCUPIED, false), 3);
        level.setBlock(head, Blocks.RED_BED.defaultBlockState()
                .setValue(BedBlock.FACING, facing).setValue(BedBlock.PART, BedPart.HEAD)
                .setValue(BedBlock.OCCUPIED, false), 3);
    }

    static void placeKind(ServerLevel level, BlockPos pos, String kind, Direction facing) {
        switch (kind) {
            case "vanilla_bed" -> placeBed(level, pos, facing);
            case "custom_bed" -> level.setBlock(pos, TestMod.TEST_BED_BLOCK.get().defaultBlockState()
                    .setValue(TestBedBlock.FACING, facing).setValue(TestBedBlock.OCCUPIED, false), 3);
            case "stone" -> level.setBlock(pos, Blocks.STONE.defaultBlockState(), 3);
            case "air" -> level.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
            default -> {
                // "none": no block is needed
            }
        }
    }

    static void clearKind(ServerLevel level, BlockPos pos, String kind, Direction facing) {
        level.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
        if ("vanilla_bed".equals(kind)) {
            level.setBlock(pos.relative(facing.getOpposite()), Blocks.AIR.defaultBlockState(), 3);
        }
    }

    static Boolean occupied(BlockState state) {
        return state.hasProperty(BedBlock.OCCUPIED) ? state.getValue(BedBlock.OCCUPIED) : null;
    }

    static String dirName(Direction direction) {
        return direction == null ? "null" : direction.getName();
    }
}
