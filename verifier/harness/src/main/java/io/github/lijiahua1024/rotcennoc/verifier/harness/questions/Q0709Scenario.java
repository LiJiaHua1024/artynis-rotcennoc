package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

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
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.item.crafting.RecipeManager;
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

import java.util.List;
import java.util.UUID;

/**
 * Q0709: {@code net/minecraft/world/entity/ExperienceOrb#m_6469_} (hurt).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/ExperienceOrb.java.patch#2.1}:
 * {@code if (level.isClientSide || isRemoved()) return false;} (MC-53850).
 */
public final class Q0709Scenario implements QuestionScenario {
    private static final UUID REMOVED_UUID = UUID.fromString("00000000-0000-4000-8000-000000000709");
    private static final UUID ALIVE_UUID = UUID.fromString("00000000-0000-4000-8000-000000000710");
    private static final UUID CLIENT_UUID = UUID.fromString("00000000-0000-4000-8000-000000000711");

    @Override
    public String questionId() {
        return "Q0709";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ExperienceOrb removedOrb = new ExperienceOrb(
                level, QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5, 5);
        removedOrb.setUUID(REMOVED_UUID);
        removedOrb.discard();

        ExperienceOrb aliveOrb = new ExperienceOrb(
                level, QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5, 5);
        aliveOrb.setUUID(ALIVE_UUID);

        Level clientLevel = createClientFlagLevel(server, level);
        ExperienceOrb clientOrb = new ExperienceOrb(
                clientLevel, QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5, 5);
        clientOrb.setUUID(CLIENT_UUID);

        try {
            boolean hurtRemoved = removedOrb.hurt(level.damageSources().generic(), 1.0F);
            boolean hurtMarkedRemoved = removedOrb.hurtMarked;
            boolean hurtAlive = aliveOrb.hurt(level.damageSources().generic(), 1.0F);
            boolean hurtMarkedAlive = aliveOrb.hurtMarked;
            boolean hurtClient = clientOrb.hurt(level.damageSources().generic(), 1.0F);
            boolean hurtMarkedClient = clientOrb.hurtMarked;

            JsonObject out = new JsonObject();
            out.addProperty("hurtRemoved", hurtRemoved);
            out.addProperty("hurtMarkedRemoved", hurtMarkedRemoved);
            out.addProperty("hurtAlive", hurtAlive);
            out.addProperty("hurtMarkedAlive", hurtMarkedAlive);
            out.addProperty("hurtClient", hurtClient);
            out.addProperty("hurtMarkedClient", hurtMarkedClient);
            ctx.recordReturn("ExperienceOrb.hurt", out);
        } finally {
            removedOrb.discard();
            aliveOrb.discard();
            clientOrb.discard();
        }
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
