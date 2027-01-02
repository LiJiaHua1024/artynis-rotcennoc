package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Marker;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkSource;
import net.minecraft.world.level.entity.LevelEntityGetter;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import net.minecraft.world.level.storage.WritableLevelData;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.ticks.LevelTickAccess;
import net.minecraftforge.event.level.ChunkEvent;

import java.util.ArrayList;
import java.util.List;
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
    private static final UUID CLIENT_UUID = UUID.fromString("00000000-0000-4000-8000-000000000687");
    private static final UUID DIRECT_UUID = UUID.fromString("00000000-0000-4000-8000-000000000688");
    private static final ChunkPos CHUNK_ADDED = new ChunkPos(5000, 5000);
    private static final ChunkPos CHUNK_UNADDED = new ChunkPos(5001, 5001);
    private static final ChunkPos CHUNK_REMOVED = new ChunkPos(5002, 5002);
    private static final ChunkPos CHUNK_CLIENT = new ChunkPos(5003, 5003);
    private static final ChunkPos CHUNK_DIRECT = new ChunkPos(5120, 5120);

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

        // Set removed while levelCallback is NULL, then mark added so isAddedToWorld() && isRemoved() holds for branch#10.
        Marker removed = new Marker(EntityType.MARKER, level);
        removed.setUUID(REMOVED_UUID);
        removed.setRemoved(Entity.RemovalReason.DISCARDED);
        removed.onAddedToWorld();

        // Added flag without levelCallback so only Entity#setPosRaw line 3280 can load CHUNK_DIRECT.
        Marker directAdded = new Marker(EntityType.MARKER, level);
        directAdded.setUUID(DIRECT_UUID);
        directAdded.onAddedToWorld();

        Level clientLevel = createClientFlagLevel(server, level);
        Marker clientEntity = new Marker(EntityType.MARKER, clientLevel);
        clientEntity.setUUID(CLIENT_UUID);
        clientEntity.onAddedToWorld();

        final List<String> loadedChunks = new ArrayList<>();
        final String[] currentCase = new String[]{""};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((ChunkEvent.Load event) -> {
                if (currentCase[0].isEmpty() || event.getLevel() != level) {
                    return;
                }
                ChunkPos cp = event.getChunk().getPos();
                loadedChunks.add(cp.x + "," + cp.z);
            });

            runCase(level, ctx, currentCase, loadedChunks, "added_loads_chunk", added, CHUNK_ADDED);
            runCase(level, ctx, currentCase, loadedChunks, "direct_added_loads_chunk", directAdded, CHUNK_DIRECT);
            runCase(level, ctx, currentCase, loadedChunks, "unadded_skips_chunk", unadded, CHUNK_UNADDED);
            runCase(level, ctx, currentCase, loadedChunks, "removed_skips_chunk", removed, CHUNK_REMOVED);
            runCase(level, ctx, currentCase, loadedChunks, "client_skips_chunk", clientEntity, CHUNK_CLIENT);
        } finally {
            added.discard();
            directAdded.onRemovedFromWorld();
            directAdded.discard();
            removed.revive();
            removed.discard();
        }
    }

    private static void runCase(ServerLevel level, ScenarioContext ctx, String[] currentCase,
                                List<String> loadedChunks, String caseName,
                                Marker entity, ChunkPos target) {
        loadedChunks.clear();
        boolean before = level.getChunkSource().getChunkNow(target.x, target.z) != null;
        boolean sourceBefore = level.getChunkSource().hasChunk(target.x, target.z);
        currentCase[0] = caseName;
        entity.setPosRaw(target.getMinBlockX() + 8.5, 100.0, target.getMinBlockZ() + 8.5);
        currentCase[0] = "";
        boolean after = level.getChunkSource().getChunkNow(target.x, target.z) != null;
        boolean sourceAfter = level.getChunkSource().hasChunk(target.x, target.z);

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("isAddedToWorld", entity.isAddedToWorld());
        out.addProperty("isClientSide", entity.level().isClientSide);
        out.addProperty("isRemoved", entity.isRemoved());
        out.addProperty("hasChunkBefore", before);
        out.addProperty("hasChunkAfter", after);
        out.addProperty("sourceHasChunkBefore", sourceBefore);
        out.addProperty("sourceHasChunkAfter", sourceAfter);
        JsonArray arr = new JsonArray();
        for (String c : loadedChunks) {
            arr.add(c);
        }
        out.add("loadedChunks", arr);
        ctx.recordReturn("Entity.setPosRaw", out);
    }

    private static Level createClientFlagLevel(MinecraftServer server, ServerLevel level) {
        return new Level(
                (WritableLevelData) level.getLevelData(),
                level.dimension(),
                level.registryAccess(),
                level.dimensionTypeRegistration(),
                server::getProfiler,
                true,
                false,
                0L,
                1
        ) {
            @Override
            public void sendBlockUpdated(BlockPos pos, BlockState oldState, BlockState newState, int flags) {
            }

            @Override
            public void playSeededSound(Player player, double x, double y, double z, Holder<SoundEvent> sound,
                                        SoundSource source, float volume, float pitch, long seed) {
            }

            @Override
            public void playSeededSound(Player player, Entity entity, Holder<SoundEvent> sound,
                                        SoundSource source, float volume, float pitch, long seed) {
            }

            @Override
            public String gatherChunkSourceStats() {
                return "";
            }

            @Override
            public Entity getEntity(int id) {
                return null;
            }

            @Override
            public MapItemSavedData getMapData(String mapName) {
                return null;
            }

            @Override
            public void setMapData(String mapName, MapItemSavedData data) {
            }

            @Override
            public int getFreeMapId() {
                return 0;
            }

            @Override
            public void destroyBlockProgress(int breakerId, BlockPos pos, int progress) {
            }

            @Override
            public Scoreboard getScoreboard() {
                return level.getScoreboard();
            }

            @Override
            public RecipeManager getRecipeManager() {
                return level.getRecipeManager();
            }

            @Override
            protected LevelEntityGetter<Entity> getEntities() {
                return null;
            }

            @Override
            public LevelTickAccess<Block> getBlockTicks() {
                return level.getBlockTicks();
            }

            @Override
            public LevelTickAccess<Fluid> getFluidTicks() {
                return level.getFluidTicks();
            }

            @Override
            public ChunkSource getChunkSource() {
                return null;
            }

            @Override
            public void levelEvent(Player player, int type, BlockPos pos, int data) {
            }

            @Override
            public void gameEvent(GameEvent event, Vec3 position, GameEvent.Context context) {
            }

            @Override
            public FeatureFlagSet enabledFeatures() {
                return level.enabledFeatures();
            }

            @Override
            public float getShade(Direction direction, boolean shade) {
                return 1.0F;
            }

            @Override
            public List<? extends Player> players() {
                return List.of();
            }

            @Override
            public Holder<Biome> getUncachedNoiseBiome(int x, int y, int z) {
                return level.getUncachedNoiseBiome(x, y, z);
            }
        };
    }
}
