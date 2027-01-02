package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestHooks;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.entity.ChunkEntities;
import net.minecraft.world.level.entity.EntityPersistentStorage;
import net.minecraft.world.level.entity.LevelCallback;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

/**
 * Q1346: {@code net/minecraft/world/level/entity/PersistentEntitySectionManager#m_157559_} (addWorldGenChunkEntities).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/entity/PersistentEntitySectionManager.java.patch#2.2}:
 * {@code if (entity instanceof Entity e) e.onAddedToWorld();}.
 */
public final class Q1346Scenario implements QuestionScenario {
    private static final class ProbePig extends Pig {
        ProbePig(ServerLevel level) {
            super(EntityType.PIG, level);
        }

        @Override
        public void onAddedToWorld() {
            super.onAddedToWorld();
            TestHooks.emit("Q1346.onAddedToWorld", "added", this.isAddedToWorld());
        }
    }

    @Override
    public String questionId() {
        return "Q1346";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        LevelCallback<Entity> callback = new LevelCallback<>() {
            @Override
            public void onCreated(Entity entity) {}

            @Override
            public void onDestroyed(Entity entity) {}

            @Override
            public void onTickingStart(Entity entity) {}

            @Override
            public void onTickingEnd(Entity entity) {}

            @Override
            public void onTrackingStart(Entity entity) {}

            @Override
            public void onTrackingEnd(Entity entity) {}

            @Override
            public void onSectionChange(Entity entity) {}
        };
        EntityPersistentStorage<Entity> storage = new EntityPersistentStorage<>() {
            @Override
            public CompletableFuture<ChunkEntities<Entity>> loadEntities(ChunkPos pos) {
                return CompletableFuture.completedFuture(new ChunkEntities<>(pos, List.of()));
            }

            @Override
            public void storeEntities(ChunkEntities<Entity> entities) {}

            @Override
            public void flush(boolean synchronize) {}

            @Override
            public void close() {}
        };

        PersistentEntitySectionManager<Entity> manager =
                new PersistentEntitySectionManager<>(Entity.class, callback, storage);
        ProbePig pig = new ProbePig(level);
        pig.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);

        final String[] currentCase = new String[]{"add_worldgen_pig"};
        try (QuestionArena.TestHookScope hooks = QuestionArena.testHooks(ctx, () -> currentCase[0])) {
            manager.addWorldGenChunkEntities(Stream.of(pig));
            JsonObject out = new JsonObject();
            out.addProperty("isAddedToWorld", pig.isAddedToWorld());
            out.addProperty("entityLoaded", manager.isLoaded(pig.getUUID()));
            ctx.recordReturn("PersistentEntitySectionManager.addWorldGenChunkEntities", out);
        } finally {
            pig.discard();
        }
    }
}
