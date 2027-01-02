package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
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
 * Q1345: {@code net/minecraft/world/level/entity/PersistentEntitySectionManager#m_157552_}
 * (addLegacyChunkEntities).
 *
 * <p>Covers {@code PersistentEntitySectionManager.java.patch#2.1}: invoking
 * {@code entity.onAddedToWorld()} when {@code entity instanceof Entity}.
 */
public final class Q1345Scenario implements QuestionScenario {
    private static final UUID NON_ENTITY_UUID = UUID.fromString("00000000-0000-4000-8000-000000001345");

    @Override
    public String questionId() {
        return "Q1345";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        final int[] addedToWorldCalls = new int[]{0};
        final int[] createdCallbacks = new int[]{0};

        LevelCallback<EntityAccess> callback = new LevelCallback<>() {
            @Override
            public void onCreated(EntityAccess entity) {
                createdCallbacks[0]++;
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
        };

        PersistentEntitySectionManager<EntityAccess> manager = new PersistentEntitySectionManager<>(
                EntityAccess.class,
                callback,
                new NoopStorage()
        );

        Pig pig = new Pig(EntityType.PIG, level) {
            @Override
            public void onAddedToWorld() {
                super.onAddedToWorld();
                addedToWorldCalls[0]++;
            }
        };
        pig.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);

        EntityAccess nonEntity = new DummyEntityAccess();

        try {
            manager.addLegacyChunkEntities(Stream.of(pig, nonEntity));
            JsonObject out = new JsonObject();
            out.addProperty("addedToWorldCalls", addedToWorldCalls[0]);
            out.addProperty("createdCallbacks", createdCallbacks[0]);
            ctx.recordReturn("PersistentEntitySectionManager.addLegacyChunkEntities", out);
        } finally {
            pig.discard();
        }
    }

    private static final class NoopStorage implements EntityPersistentStorage<EntityAccess> {
        @Override
        public CompletableFuture<ChunkEntities<EntityAccess>> loadEntities(ChunkPos pos) {
            return CompletableFuture.completedFuture(new ChunkEntities<>(pos, List.of()));
        }

        @Override
        public void storeEntities(ChunkEntities<EntityAccess> entities) {
        }

        @Override
        public void flush(boolean synchronize) {
        }

        @Override
        public void close() {
        }
    }

    private static final class DummyEntityAccess implements EntityAccess {
        @Override
        public int getId() {
            return 999999;
        }

        @Override
        public UUID getUUID() {
            return NON_ENTITY_UUID;
        }

        @Override
        public BlockPos blockPosition() {
            return QuestionArena.ORIGIN;
        }

        @Override
        public AABB getBoundingBox() {
            return new AABB(QuestionArena.ORIGIN);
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
