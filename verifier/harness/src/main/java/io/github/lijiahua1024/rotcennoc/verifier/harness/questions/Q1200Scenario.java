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
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.level.GameType;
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

import java.util.List;

/**
 * Q1200: {@code net/minecraft/world/level/block/Block#m_6240_} (playerDestroy).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/Block.java.patch#7.1}:
 * calling {@code dropResources(..., false)} so XP is not spawned inside {@code playerDestroy}.
 */
public final class Q1200Scenario implements QuestionScenario {
    private static final BlockPos ORE_POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1200";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q1200Player", ORE_POS.south(), GameType.SURVIVAL, ctx);
        BlockState oreState = Blocks.EMERALD_ORE.defaultBlockState();
        level.setBlock(ORE_POS, oreState, Block.UPDATE_CLIENTS);
        Level clientLevel = createClientFlagLevel(server, level);
        try {
            Blocks.EMERALD_ORE.playerDestroy(level, player, ORE_POS, oreState, null, new ItemStack(Items.IRON_PICKAXE));
            List<ExperienceOrb> orbsAfterDestroy = level.getEntitiesOfClass(ExperienceOrb.class, QuestionArena.ARENA_BOX);
            List<ItemEntity> itemsAfterDestroy = level.getEntitiesOfClass(ItemEntity.class, QuestionArena.ARENA_BOX);

            // Call dropResources with a non-ServerLevel to cover branch#0 (instanceof ServerLevel) taken.
            Block.dropResources(oreState, clientLevel, ORE_POS, null, player, new ItemStack(Items.IRON_PICKAXE), false);
            Block.dropResources(oreState, level, ORE_POS, null, player, new ItemStack(Items.IRON_PICKAXE), true);
            List<ExperienceOrb> orbsAfterDropTrue = level.getEntitiesOfClass(ExperienceOrb.class, QuestionArena.ARENA_BOX);

            JsonObject out = new JsonObject();
            out.addProperty("droppedXp", !orbsAfterDestroy.isEmpty());
            out.addProperty("droppedItem", !itemsAfterDestroy.isEmpty());
            out.addProperty("droppedXpWhenTrue", !orbsAfterDropTrue.isEmpty());
            ctx.recordReturn("Block.playerDestroy", out);
        } finally {
            for (Entity e : level.getEntitiesOfClass(ExperienceOrb.class, QuestionArena.ARENA_BOX)) {
                e.discard();
            }
            for (Entity e : level.getEntitiesOfClass(ItemEntity.class, QuestionArena.ARENA_BOX)) {
                e.discard();
            }
            level.setBlock(ORE_POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            player.discard();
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
            @Override public void sendBlockUpdated(BlockPos pos, BlockState oldState, BlockState newState, int flags) {}
            @Override public void playSeededSound(Player player, double x, double y, double z, Holder<SoundEvent> sound, SoundSource source, float volume, float pitch, long seed) {}
            @Override public void playSeededSound(Player player, Entity entity, Holder<SoundEvent> sound, SoundSource source, float volume, float pitch, long seed) {}
            @Override public String gatherChunkSourceStats() { return ""; }
            @Override public Entity getEntity(int id) { return null; }
            @Override public MapItemSavedData getMapData(String mapName) { return null; }
            @Override public void setMapData(String mapName, MapItemSavedData data) {}
            @Override public int getFreeMapId() { return 0; }
            @Override public void destroyBlockProgress(int breakerId, BlockPos pos, int progress) {}
            @Override public Scoreboard getScoreboard() { return level.getScoreboard(); }
            @Override public RecipeManager getRecipeManager() { return level.getRecipeManager(); }
            @Override protected LevelEntityGetter<Entity> getEntities() { return null; }
            @Override public LevelTickAccess<Block> getBlockTicks() { return level.getBlockTicks(); }
            @Override public LevelTickAccess<Fluid> getFluidTicks() { return level.getFluidTicks(); }
            @Override public ChunkSource getChunkSource() { return null; }
            @Override public void levelEvent(Player player, int type, BlockPos pos, int data) {}
            @Override public void gameEvent(GameEvent event, Vec3 position, GameEvent.Context context) {}
            @Override public FeatureFlagSet enabledFeatures() { return level.enabledFeatures(); }
            @Override public float getShade(Direction direction, boolean shade) { return 1.0F; }
            @Override public List<? extends Player> players() { return List.of(); }
            @Override public Holder<Biome> getUncachedNoiseBiome(int x, int y, int z) { return level.getUncachedNoiseBiome(x, y, z); }
        };
    }
}