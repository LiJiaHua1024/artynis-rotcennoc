package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Marker;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.entity.ChunkEntities;
import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.level.entity.EntityInLevelCallback;
import net.minecraft.world.level.entity.EntityPersistentStorage;
import net.minecraft.world.level.entity.LevelCallback;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import net.minecraft.world.phys.AABB;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

/**
 * Q1347: {@code net/minecraft/world/level/entity/PersistentEntitySectionManager#m_157582_} (processPendingLoads).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/entity/PersistentEntitySectionManager.java.patch#3.1}:
 * {@code if (entityAccess instanceof Entity entity) entity.onAddedToWorld();}.
 */
public final class Q1347Scenario implements QuestionScenario {
    private static final UUID MARKER_UUID = UUID.fromString("00000000-0000-4000-8000-000000001347");
    private static final UUID DUMMY_UUID = UUID.fromString("00000000-0000-4000-8000-000000001348");
    private static final BlockPos POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1347";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Marker marker = new Marker(EntityType.MARKER, level);
        marker.setUUID(MARKER_UUID);
        marker.setPos(POS.getX() + 0.5, POS.getY(), POS.getZ() + 0.5);

        DummyEntityAccess dummy = new DummyEntityAccess();
        ChunkPos chunkPos = new ChunkPos(POS);
        List<EntityAccess> loaded = List.of(marker, dummy);

        EntityPersistentStorage<EntityAccess> storage = new EntityPersistentStorage<>() {
            @Override
            public CompletableFuture<ChunkEntities<EntityAccess>> loadEntities(ChunkPos pos) {
                if (pos.equals(chunkPos)) {
                    return CompletableFuture.completedFuture(new ChunkEntities<>(pos, loaded));
                }
                return CompletableFuture.completedFuture(new ChunkEntities<>(pos, List.of()));
            }

            @Override
            public void storeEntities(ChunkEntities<EntityAccess> entities) {
            }

            @Override
            public void flush(boolean synchronize) {
            }
        };

        boolean addedBefore = marker.isAddedToWorld();
        PersistentEntitySectionManager<EntityAccess> manager =
                new PersistentEntitySectionManager<>(EntityAccess.class, new NoopLevelCallback(), storage);
        manager.updateChunkStatus(chunkPos, FullChunkStatus.ENTITY_TICKING);
        manager.tick();

        JsonObject out = new JsonObject();
        out.addProperty("addedBefore", addedBefore);
        out.addProperty("addedAfter", marker.isAddedToWorld());
        ctx.recordReturn("PersistentEntitySectionManager.processPendingLoads", out);
    }

    private static final class NoopLevelCallback implements LevelCallback<EntityAccess> {
        @Override
        public void onCreated(EntityAccess entity) {
        }

        @Override
        public void onDestroyed(EntityAccess entity) {
        }

        @Override
        public void onTickingStart(EntityAccess entity) {
        }

        @Override
        public void onTickingEnd(EntityAccess entity) {
        }

        @Override
        public void onTrackingStart(EntityAccess entity) {
        }

        @Override
        public void onTrackingEnd(EntityAccess entity) {
        }

        @Override
        public void onSectionChange(EntityAccess entity) {
        }
    }

    private static final class DummyEntityAccess implements EntityAccess {
        @Override
        public int getId() {
            return -1347;
        }

        @Override
        public UUID getUUID() {
            return DUMMY_UUID;
        }

        @Override
        public BlockPos blockPosition() {
            return POS;
        }

        @Override
        public AABB getBoundingBox() {
            return new AABB(POS);
        }

        @Override
        public void setLevelCallback(EntityInLevelCallback callback) {
        }

        @Override
        public Stream<? extends EntityAccess> getSelfAndPassengers() {
            return Stream.of(this);
        }

        @Override
        public Stream<? extends EntityAccess> getPassengersAndSelf() {
            return Stream.of(this);
        }

        @Override
        public void setRemoved(Entity.RemovalReason reason) {
        }

        @Override
        public boolean shouldBeSaved() {
            return false;
        }

        @Override
        public boolean isAlwaysTicking() {
            return false;
        }
    }
}
