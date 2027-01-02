package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderSet;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkGenerator;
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

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Q1359: {@code net/minecraft/world/level/levelgen/structure/StructureStart#m_192660_} (createTag).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/levelgen/structure/StructureStart.java.patch#1.1}:
 * throws a descriptive {@link RuntimeException} when serializing an unregistered structure
 * instead of failing with a {@link NullPointerException}.
 */
public final class Q1359Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1359";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        StructurePieceSerializationContext serCtx = StructurePieceSerializationContext.fromLevel(level);
        ChunkPos chunkPos = new ChunkPos(10, 20);
        BoundingBox box = new BoundingBox(160, 64, 320, 164, 68, 324);
        PiecesContainer validPieces = new PiecesContainer(List.of(new DummyPiece(box)));

        // Case 1: Unregistered structure -> Forge throws RuntimeException with friendly message, vanilla throws NPE.
        StructureStart unregistered = new StructureStart(new UnregisteredStructure(), chunkPos, 0, validPieces);
        JsonObject unregOut = new JsonObject();
        unregOut.addProperty("case", "unregistered");
        try {
            unregistered.createTag(serCtx, chunkPos);
            unregOut.addProperty("threw", false);
        } catch (RuntimeException e) {
            String msg = e.getMessage();
            unregOut.addProperty("threw", true);
            unregOut.addProperty("isNpe", e instanceof NullPointerException);
            unregOut.addProperty("hasFriendlyMessage", msg != null && msg.contains("unregistered, serializing impossible"));
        }
        ctx.recordReturn("StructureStart.createTag", unregOut);

        // Case 2: Registered structure -> serializes normally.
        Structure registeredStructure = level.registryAccess().registryOrThrow(Registries.STRUCTURE)
                .stream().findFirst().orElseThrow();
        StructureStart registered = new StructureStart(registeredStructure, chunkPos, 0, validPieces);
        CompoundTag regTag = registered.createTag(serCtx, chunkPos);
        JsonObject regOut = new JsonObject();
        regOut.addProperty("case", "registered");
        regOut.addProperty("hasId", regTag.contains("id"));
        regOut.addProperty("chunkX", regTag.getInt("ChunkX"));
        regOut.addProperty("chunkZ", regTag.getInt("ChunkZ"));
        ctx.recordReturn("StructureStart.createTag", regOut);

        // Case 3: Invalid start (empty pieces) -> returns invalid tag.
        StructureStart invalid = new StructureStart(registeredStructure, chunkPos, 0, new PiecesContainer(List.of()));
        CompoundTag invalidTag = invalid.createTag(serCtx, chunkPos);
        JsonObject invOut = new JsonObject();
        invOut.addProperty("case", "invalid");
        invOut.addProperty("id", invalidTag.getString("id"));
        ctx.recordReturn("StructureStart.createTag", invOut);
    }

    private static final class UnregisteredStructure extends Structure {
        UnregisteredStructure() {
            super(new Structure.StructureSettings(
                    HolderSet.direct(), Map.of(), GenerationStep.Decoration.SURFACE_STRUCTURES, TerrainAdjustment.NONE));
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

    private static final class DummyPiece extends StructurePiece {
        DummyPiece(BoundingBox box) {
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
