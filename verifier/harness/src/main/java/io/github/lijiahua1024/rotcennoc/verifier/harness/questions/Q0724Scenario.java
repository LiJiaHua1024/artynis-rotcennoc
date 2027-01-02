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
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import io.github.lijiahua1024.rotcennoc.verifier.harness.RecordingPacketListener;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.level.GameType;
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
 * Q0724: {@code net/minecraft/world/entity/LivingEntity#m_21060_} (spawnItemParticles).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/LivingEntity.java.patch#53.1}:
 * calling {@code ServerLevel#sendParticles} when on a {@code ServerLevel}.
 */
public final class Q0724Scenario implements QuestionScenario {
    private static final UUID SERVER_PIG_UUID = UUID.fromString("00000000-0000-4000-8000-000000000724");
    private static final UUID CLIENT_PIG_UUID = UUID.fromString("00000000-0000-4000-8000-000000000725");

    @Override
    public String questionId() {
        return "Q0724";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer observer = QuestionArena.createFakePlayer(
                server, level, "Q0724Observer", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx, false);
        TestPig serverPig = new TestPig(level);
        serverPig.setUUID(SERVER_PIG_UUID);
        serverPig.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);

        Level clientLevel = createClientFlagLevel(server, level);
        TestPig clientPig = new TestPig(clientLevel);
        clientPig.setUUID(CLIENT_PIG_UUID);
        clientPig.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);

        level.addNewPlayer(observer);
        RecordingPacketListener.attach(server, observer, ctx, true);
        try {
            serverPig.invokeSpawnItemParticles(new ItemStack(Items.APPLE), 3);
            clientPig.invokeSpawnItemParticles(new ItemStack(Items.APPLE), 2);
            JsonObject out = new JsonObject();
            out.addProperty("completed", true);
            ctx.recordReturn("LivingEntity.spawnItemParticles", out);
        } finally {
            level.removePlayerImmediately(observer, Entity.RemovalReason.DISCARDED);
            serverPig.discard();
            clientPig.discard();
            observer.discard();
        }
    }

    private static final class TestPig extends Pig {
        TestPig(Level level) {
            super(EntityType.PIG, level);
        }

        void invokeSpawnItemParticles(ItemStack stack, int amount) {
            this.setItemInHand(InteractionHand.MAIN_HAND, stack);
            this.useItem = stack;
            this.useItemRemaining = 32;
            this.setLivingEntityFlag(1, true);
            this.triggerItemUseEffects(stack, amount);
            this.stopUsingItem();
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
