package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.BuiltinStructures;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.pieces.PiecesContainer;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceSerializationContext;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceType;
import net.minecraftforge.event.entity.living.MobSpawnEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.eventbus.api.Event;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Q1167: {@code net/minecraft/world/level/NaturalSpawner#m_220443_} (mobsAt).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/NaturalSpawner.java.patch#5.1}:
 * passes the candidate spawn list through {@code ForgeEventFactory.getPotentialSpawns}
 * and looks up the Nether Fortress monster spawn override when inside fortress bounds.
 */
public final class Q1167Scenario implements QuestionScenario {
    private static final BlockPos SPAWN_POS = new BlockPos(2008, 150, 2008);
    private static final BlockPos PLAYER_POS = new BlockPos(2038, 150, 2008);

    @Override
    public String questionId() {
        return "Q1167";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q1167Player", PLAYER_POS, GameType.SURVIVAL, ctx);
        level.addNewPlayer(player);
        buildPlatform(level, Blocks.STONE);
        LevelChunk centerChunk = level.getChunkAt(SPAWN_POS);

        List<LevelChunk> touchedChunks = new ArrayList<>();
        List<Map<Structure, StructureStart>> savedStarts = new ArrayList<>();
        List<Map<Structure, LongSet>> savedRefs = new ArrayList<>();

        final boolean[] potentialFired = new boolean[]{false};
        final boolean[] cancelSpawns = new boolean[]{true};
        final boolean[] checkFortress = new boolean[]{false};
        final boolean[] fortressHasSpawns = new boolean[]{false};
        final int[] spawned = new int[]{0};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((MobSpawnEvent.PositionCheck event) -> {
                if (event.getLevel().getLevel() == level) {
                    event.setResult(Event.Result.ALLOW);
                }
            });
            events.on((LevelEvent.PotentialSpawns event) -> {
                if (event.getLevel() == level) {
                    if (!checkFortress[0]) {
                        potentialFired[0] = true;
                        if (cancelSpawns[0]) {
                            event.setCanceled(true);
                        }
                    } else if (event.getMobCategory() == MobCategory.MONSTER
                            && NaturalSpawner.isInNetherFortressBounds(
                                    event.getPos(), level, event.getMobCategory(), level.structureManager())) {
                        potentialFired[0] = true;
                        fortressHasSpawns[0] = !event.getList().isEmpty();
                        event.setCanceled(true);
                    }
                }
            });

            // Case 1: cancel PotentialSpawns -> Forge prevents spawn, reverted vanilla still spawns.
            cancelSpawns[0] = true;
            checkFortress[0] = false;
            potentialFired[0] = false;
            spawned[0] = 0;
            for (int i = 0; i < 60 && !potentialFired[0] && spawned[0] == 0; i++) {
                NaturalSpawner.spawnCategoryForPosition(
                        MobCategory.CREATURE, level, centerChunk, SPAWN_POS,
                        (type, pos, c) -> true,
                        (mob, c) -> {
                            spawned[0]++;
                            mob.discard();
                        });
            }
            boolean case1Fired = potentialFired[0];
            boolean case1Blocked = spawned[0] == 0;

            // Case 2: Nether Fortress bounds + MONSTER category -> covers isInNetherFortressBounds true branch.
            buildPlatform(level, Blocks.NETHER_BRICKS);
            Structure fortress = level.registryAccess()
                    .registryOrThrow(Registries.STRUCTURE)
                    .getOrThrow(BuiltinStructures.FORTRESS);
            BoundingBox box = new BoundingBox(
                    SPAWN_POS.getX() - 24, SPAWN_POS.getY() - 2, SPAWN_POS.getZ() - 24,
                    SPAWN_POS.getX() + 24, SPAWN_POS.getY() + 4, SPAWN_POS.getZ() + 24);
            ChunkPos centerPos = centerChunk.getPos();
            StructureStart start = new StructureStart(
                    fortress, centerPos, 0, new PiecesContainer(List.of(new FortressDummyPiece(box))));
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    LevelChunk chunk = level.getChunk(centerPos.x + dx, centerPos.z + dz);
                    touchedChunks.add(chunk);
                    savedStarts.add(new HashMap<>(chunk.getAllStarts()));
                    savedRefs.add(new HashMap<>(chunk.getAllReferences()));
                    chunk.setStartForStructure(fortress, start);
                    chunk.addReferenceForStructure(fortress, centerPos.toLong());
                }
            }
            boolean inBounds = NaturalSpawner.isInNetherFortressBounds(
                    SPAWN_POS, level, MobCategory.MONSTER, level.structureManager());
            checkFortress[0] = true;
            cancelSpawns[0] = true;
            potentialFired[0] = false;
            fortressHasSpawns[0] = false;
            for (int i = 0; i < 60 && !potentialFired[0]; i++) {
                NaturalSpawner.spawnCategoryForPosition(
                        MobCategory.MONSTER, level, centerChunk, SPAWN_POS,
                        (type, pos, c) -> true,
                        (mob, c) -> mob.discard());
            }

            JsonObject out = new JsonObject();
            out.addProperty("potentialSpawnsFired", case1Fired);
            out.addProperty("blockedWhenCanceled", case1Blocked);
            out.addProperty("fortressInBounds", inBounds);
            out.addProperty("fortressPotentialSpawnsFired", potentialFired[0]);
            out.addProperty("fortressHasSpawns", fortressHasSpawns[0]);
            ctx.recordReturn("NaturalSpawner.mobsAt", out);
        } finally {
            for (int i = 0; i < touchedChunks.size(); i++) {
                LevelChunk chunk = touchedChunks.get(i);
                chunk.setAllStarts(savedStarts.get(i));
                chunk.setAllReferences(savedRefs.get(i));
            }
            buildPlatform(level, Blocks.AIR);
            level.removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
        }
    }

    private static void buildPlatform(ServerLevel level, Block floorBlock) {
        for (int dx = -16; dx <= 16; dx++) {
            for (int dz = -16; dz <= 16; dz++) {
                level.setBlock(SPAWN_POS.offset(dx, -1, dz), floorBlock.defaultBlockState(), 3);
                level.setBlock(SPAWN_POS.offset(dx, 0, dz), Blocks.AIR.defaultBlockState(), 3);
                level.setBlock(SPAWN_POS.offset(dx, 1, dz), Blocks.AIR.defaultBlockState(), 3);
            }
        }
    }

    private static final class FortressDummyPiece extends StructurePiece {
        FortressDummyPiece(BoundingBox box) {
            super(StructurePieceType.JIGSAW, 0, box);
        }

        @Override
        protected void addAdditionalSaveData(StructurePieceSerializationContext context, CompoundTag tag) {
        }

        @Override
        public void postProcess(WorldGenLevel level, StructureManager manager, ChunkGenerator generator,
                                RandomSource random, BoundingBox box, ChunkPos chunkPos, BlockPos pos) {
        }
    }
}
