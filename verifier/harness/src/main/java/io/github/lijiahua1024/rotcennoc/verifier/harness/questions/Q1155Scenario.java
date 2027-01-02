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
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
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
import net.minecraftforge.event.level.BlockEvent;

import java.util.List;

/**
 * Q1155: {@code net/minecraft/world/level/Level#m_46672_} (updateNeighborsAt).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/Level.java.patch#5.1}:
 * firing {@code ForgeEventFactory.onNeighborNotify} for all directions.
 */
public final class Q1155Scenario implements QuestionScenario {
    private static final BlockPos TARGET_POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1155";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        final int[] eventCount = new int[]{0};
        final boolean[] capturing = new boolean[]{false};
        // ServerLevel overrides updateNeighborsAt without calling super, so invoke Level#m_46672_ directly.
        Level baseLevel = new Level(
                (WritableLevelData) level.getLevelData(),
                level.dimension(),
                level.registryAccess(),
                level.dimensionTypeRegistration(),
                server::getProfiler,
                false,
                false,
                0L,
                1000000
        ) {
            @Override
            public void sendBlockUpdated(BlockPos pos, BlockState oldState, BlockState newState, int flags) {
            }

            @Override
            public void playSeededSound(Player player, double x, double y, double z,
                                        Holder<SoundEvent> sound, SoundSource source,
                                        float volume, float pitch, long soundSeed) {
            }

            @Override
            public void playSeededSound(Player player, Entity entity,
                                        Holder<SoundEvent> sound, SoundSource source,
                                        float volume, float pitch, long soundSeed) {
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
                return level.getChunkSource();
            }

            @Override
            public void levelEvent(Player player, int type, BlockPos pos, int data) {
            }

            @Override
            public void gameEvent(GameEvent event, Vec3 position, GameEvent.Context context) {
            }

            @Override
            public List<? extends Player> players() {
                return List.of();
            }

            @Override
            public Holder<Biome> getUncachedNoiseBiome(int x, int y, int z) {
                return level.getUncachedNoiseBiome(x, y, z);
            }

            @Override
            public float getShade(Direction direction, boolean shade) {
                return 1.0f;
            }

            @Override
            public FeatureFlagSet enabledFeatures() {
                return level.enabledFeatures();
            }

            @Override
            public BlockState getBlockState(BlockPos pos) {
                return level.getBlockState(pos);
            }
        };
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((BlockEvent.NeighborNotifyEvent event) -> {
                if (!capturing[0] || !TARGET_POS.equals(event.getPos())) {
                    return;
                }
                eventCount[0]++;
                JsonObject ev = new JsonObject();
                ev.addProperty("sideCount", event.getNotifiedSides().size());
                ev.addProperty("forceRedstoneUpdate", event.getForceRedstoneUpdate());
                ctx.recordEvent("NeighborNotifyEvent", ev);
            });

            level.setBlock(TARGET_POS, Blocks.STONE.defaultBlockState(), 2);
            capturing[0] = true;
            baseLevel.updateNeighborsAt(TARGET_POS, Blocks.STONE);
            capturing[0] = false;

            JsonObject out = new JsonObject();
            out.addProperty("eventCount", eventCount[0]);
            ctx.recordReturn("Level.updateNeighborsAt", out);
        } finally {
            capturing[0] = false;
            level.setBlock(TARGET_POS, Blocks.AIR.defaultBlockState(), 3);
        }
    }
}
