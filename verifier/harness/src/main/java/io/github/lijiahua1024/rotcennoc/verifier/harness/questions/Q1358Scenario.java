package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceSerializationContext;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceType;

/**
 * Question Q1358:
 * {@code net/minecraft/world/level/levelgen/structure/StructurePiece#m_192644_} (createTag).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/levelgen/structure/StructurePiece.java.patch#1.1}:
 * explicit {@link RuntimeException} when serializing a piece whose {@link StructurePieceType} is not
 * registered in {@code BuiltInRegistries.STRUCTURE_PIECE}, plus normal serialization when registered.
 */
public final class Q1358Scenario implements QuestionScenario {
    private static final class UnregisteredPieceType implements StructurePieceType {
        @Override
        public StructurePiece load(StructurePieceSerializationContext context, CompoundTag tag) {
            return null;
        }

        @Override
        public String toString() {
            return "q1358:unregistered_piece_type";
        }
    }

    private static final class DummyPiece extends StructurePiece {
        DummyPiece(StructurePieceType type, BoundingBox box) {
            super(type, 0, box);
        }

        @Override
        protected void addAdditionalSaveData(StructurePieceSerializationContext context, CompoundTag tag) {
            tag.putInt("Q1358Marker", 42);
        }

        @Override
        public void postProcess(WorldGenLevel level, StructureManager structureManager,
                                ChunkGenerator generator, RandomSource random,
                                BoundingBox box, ChunkPos chunkPos, BlockPos pos) {
        }
    }

    @Override
    public String questionId() {
        return "Q1358";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        StructurePieceSerializationContext serCtx = StructurePieceSerializationContext.fromLevel(level);
        BoundingBox box = new BoundingBox(0, 64, 0, 3, 67, 3);

        // Case 1 (notTaken branch): registered StructurePieceType serializes normally.
        DummyPiece registered = new DummyPiece(StructurePieceType.BURIED_TREASURE_PIECE, box);
        CompoundTag saved = registered.createTag(serCtx);
        JsonObject regOut = new JsonObject();
        regOut.addProperty("case", "registered_type");
        regOut.addProperty("id", saved.getString("id"));
        regOut.add("nbt", NbtJson.toJson(saved));
        ctx.recordReturn("StructurePiece.createTag", regOut);

        // Case 2 (taken branch): unregistered StructurePieceType throws Forge's friendly RuntimeException
        // instead of vanilla's NullPointerException on getKey(...).toString().
        DummyPiece unregistered = new DummyPiece(new UnregisteredPieceType(), box);
        JsonObject unregOut = new JsonObject();
        unregOut.addProperty("case", "unregistered_type");
        try {
            CompoundTag unexpected = unregistered.createTag(serCtx);
            unregOut.addProperty("threw", false);
            unregOut.add("nbt", NbtJson.toJson(unexpected));
        } catch (RuntimeException ex) {
            unregOut.addProperty("threw", true);
            unregOut.addProperty("exceptionClass", ex.getClass().getName());
            if (ex.getMessage() != null) {
                unregOut.addProperty("message", ex.getMessage());
            } else {
                unregOut.add("message", JsonNull.INSTANCE);
            }
        }
        ctx.recordReturn("StructurePiece.createTag", unregOut);
    }
}
