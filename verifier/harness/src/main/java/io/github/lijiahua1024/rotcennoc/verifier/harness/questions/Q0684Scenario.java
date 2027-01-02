package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Marker;
import net.minecraft.world.level.ChunkPos;

import java.util.UUID;

/**
 * Q0684: {@code net/minecraft/world/entity/Entity#m_20343_} (setPosRaw).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/Entity.java.patch#40.1}:
 * {@code if (isAddedToWorld() && !level.isClientSide && !isRemoved()) level.getChunk(...);}.
 */
public final class Q0684Scenario implements QuestionScenario {
    private static final UUID ADDED_UUID = UUID.fromString("00000000-0000-4000-8000-000000000684");
    private static final UUID UNADDED_UUID = UUID.fromString("00000000-0000-4000-8000-000000000685");
    private static final UUID REMOVED_UUID = UUID.fromString("00000000-0000-4000-8000-000000000686");
    private static final ChunkPos CHUNK_ADDED = new ChunkPos(5000, 5000);
    private static final ChunkPos CHUNK_UNADDED = new ChunkPos(5001, 5001);
    private static final ChunkPos CHUNK_REMOVED = new ChunkPos(5002, 5002);

    @Override
    public String questionId() {
        return "Q0684";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Marker added = new Marker(EntityType.MARKER, level);
        added.setUUID(ADDED_UUID);
        added.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
        level.addFreshEntity(added);

        Marker unadded = new Marker(EntityType.MARKER, level);
        unadded.setUUID(UNADDED_UUID);

        Marker removed = new Marker(EntityType.MARKER, level);
        removed.setUUID(REMOVED_UUID);
        removed.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
        level.addFreshEntity(removed);
        removed.discard();

        try {
            runCase(level, ctx, "added_loads_chunk", added, CHUNK_ADDED);
            runCase(level, ctx, "unadded_skips_chunk", unadded, CHUNK_UNADDED);
            runCase(level, ctx, "removed_skips_chunk", removed, CHUNK_REMOVED);
        } finally {
            added.discard();
            removed.discard();
        }
    }

    private static void runCase(ServerLevel level, ScenarioContext ctx, String caseName,
                                Marker entity, ChunkPos target) {
        boolean before = level.hasChunk(target.x, target.z);
        entity.setPosRaw(target.getMinBlockX() + 8.5, 100.0, target.getMinBlockZ() + 8.5);
        boolean after = level.hasChunk(target.x, target.z);

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("isAddedToWorld", entity.isAddedToWorld());
        out.addProperty("isRemoved", entity.isRemoved());
        out.addProperty("hasChunkBefore", before);
        out.addProperty("hasChunkAfter", after);
        ctx.recordReturn("Entity.setPosRaw", out);
    }
}
