package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderSet;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Beardifier;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.StructureType;
import net.minecraft.world.level.levelgen.structure.TerrainAdjustment;
import net.minecraft.world.level.levelgen.structure.pieces.PiecesContainer;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceSerializationContext;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceType;
import net.minecraftforge.common.world.PieceBeardifierModifier;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Q1350: {@code net/minecraft/world/level/levelgen/Beardifier#m_223937_} (forStructuresInChunk).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/levelgen/Beardifier.java.patch#1.1}:
 * handles {@link PieceBeardifierModifier} structure pieces whose {@code TerrainAdjustment} is not {@code NONE}.
 */
public final class Q1350Scenario implements QuestionScenario {
    private static final int CHUNK_X = 142;
    private static final int CHUNK_Z = 142;
    private static final int BASE_X = CHUNK_X * 16;
    private static final int BASE_Z = CHUNK_Z * 16;

    @Override
    public String questionId() {
        return "Q1350";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ChunkPos chunkPos = new ChunkPos(CHUNK_X, CHUNK_Z);
        ChunkAccess chunk = level.getChunk(CHUNK_X, CHUNK_Z);
        Map<Structure, StructureStart> savedStarts = new HashMap<>(chunk.getAllStarts());
        Map<Structure, it.unimi.dsi.fastutil.longs.LongSet> savedRefs = new HashMap<>(chunk.getAllReferences());
        BoundingBox box = new BoundingBox(BASE_X, 64, BASE_Z, BASE_X + 8, 72, BASE_Z + 8);
        Structure dummyStructure = new DummyStructure();

        try {
            // Case 1: PieceBeardifierModifier with BEARD_THIN -> Forge adds rigid box, vanilla ignores it.
            runCase(ctx, level, chunk, chunkPos, dummyStructure, "modifier_beard_thin",
                    new BeardThinPiece(box));

            // Case 2: PieceBeardifierModifier with NONE -> no rigid box added (false branch).
            runCase(ctx, level, chunk, chunkPos, dummyStructure, "modifier_none",
                    new BeardNonePiece(box));

            // Case 3: Plain StructurePiece -> enters else branch.
            runCase(ctx, level, chunk, chunkPos, dummyStructure, "plain_piece",
                    new PlainPiece(box));
        } finally {
            chunk.setAllStarts(savedStarts);
            chunk.setAllReferences(savedRefs);
        }
    }

    private static void runCase(ScenarioContext ctx, ServerLevel level, ChunkAccess chunk,
                                ChunkPos chunkPos, Structure structure, String caseName, StructurePiece piece) {
        chunk.setAllStarts(new HashMap<>());
        chunk.setAllReferences(new HashMap<>());
        StructureStart start = new StructureStart(structure, chunkPos, 0, new PiecesContainer(List.of(piece)));
        chunk.setStartForStructure(structure, start);
        chunk.addReferenceForStructure(structure, chunkPos.toLong());

        Beardifier beardifier = Beardifier.forStructuresInChunk(level.structureManager(), chunkPos);
        double densityBelow = beardifier.compute(new DensityFunction.SinglePointContext(BASE_X + 4, 64, BASE_Z + 4));
        double densityAbove = beardifier.compute(new DensityFunction.SinglePointContext(BASE_X + 4, 69, BASE_Z + 4));
        double densityOutside = beardifier.compute(new DensityFunction.SinglePointContext(BASE_X + 100, 66, BASE_Z + 100));

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("densityBelow", NbtJson.d(densityBelow));
        out.addProperty("densityAbove", NbtJson.d(densityAbove));
        out.addProperty("densityOutside", NbtJson.d(densityOutside));
        ctx.recordReturn("Beardifier.forStructuresInChunk", out);
    }

    private static final class DummyStructure extends Structure {
        DummyStructure() {
            super(new Structure.StructureSettings(
                    HolderSet.direct(), Map.of(), GenerationStep.Decoration.SURFACE_STRUCTURES, TerrainAdjustment.BEARD_THIN));
        }

        @Override
        protected Optional<Structure.GenerationStub> findGenerationPoint(Structure.GenerationContext context) {
            return Optional.empty();
        }

        @Override
        public StructureType<?> type() {
            return StructureType.JIGSAW;
        }
    }

    private static final class BeardThinPiece extends StructurePiece implements PieceBeardifierModifier {
        BeardThinPiece(BoundingBox box) {
            super(StructurePieceType.JIGSAW, 0, box);
        }

        @Override
        public BoundingBox getBeardifierBox() {
            return this.getBoundingBox();
        }

        @Override
        public TerrainAdjustment getTerrainAdjustment() {
            return TerrainAdjustment.BEARD_THIN;
        }

        @Override
        public int getGroundLevelDelta() {
            return 2;
        }

        @Override
        protected void addAdditionalSaveData(StructurePieceSerializationContext context, CompoundTag tag) {
        }

        @Override
        public void postProcess(WorldGenLevel level, StructureManager manager, ChunkGenerator generator,
                                RandomSource random, BoundingBox box, ChunkPos chunkPos, BlockPos pos) {
        }
    }

    private static final class BeardNonePiece extends StructurePiece implements PieceBeardifierModifier {
        BeardNonePiece(BoundingBox box) {
            super(StructurePieceType.JIGSAW, 0, box);
        }

        @Override
        public BoundingBox getBeardifierBox() {
            return this.getBoundingBox();
        }

        @Override
        public TerrainAdjustment getTerrainAdjustment() {
            return TerrainAdjustment.NONE;
        }

        @Override
        public int getGroundLevelDelta() {
            return 2;
        }

        @Override
        protected void addAdditionalSaveData(StructurePieceSerializationContext context, CompoundTag tag) {
        }

        @Override
        public void postProcess(WorldGenLevel level, StructureManager manager, ChunkGenerator generator,
                                RandomSource random, BoundingBox box, ChunkPos chunkPos, BlockPos pos) {
        }
    }

    private static final class PlainPiece extends StructurePiece {
        PlainPiece(BoundingBox box) {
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
