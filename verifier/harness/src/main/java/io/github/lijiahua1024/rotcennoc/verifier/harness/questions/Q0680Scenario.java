package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestHooks;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.profiling.InactiveProfiler;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkSource;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.entity.LevelEntityGetter;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import net.minecraft.world.level.storage.WritableLevelData;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.ticks.LevelTickAccess;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

import java.util.List;

/**
 * Q0680: {@code net/minecraft/world/entity/Entity#m_20076_} (spawnSprintParticle).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/Entity.java.patch#16.2} ({@code addRunningEffects})
 * and {@code #17.1} ({@code BlockParticleOption#setPos}).
 */
public final class Q0680Scenario implements QuestionScenario {
    private static final ResourceLocation RUN_TRUE_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0680_running_effects_true");
    private static final ResourceLocation RUN_FALSE_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0680_running_effects_false");
    private static final BlockPos FLOOR_POS = QuestionArena.ORIGIN.below();

    @Override
    public String questionId() {
        return "Q0680";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Block runTrue = getOrRegisterBlock(RUN_TRUE_ID, true);
        Block runFalse = getOrRegisterBlock(RUN_FALSE_ID, false);
        final String[] currentCase = new String[]{""};
        try (QuestionArena.TestHookScope hooks = QuestionArena.testHooks(ctx, () -> currentCase[0])) {
            runCase(ctx, level, currentCase, "running_effects_true", runTrue);
            runCase(ctx, level, currentCase, "running_effects_false", runFalse);
        } finally {
            level.setBlock(FLOOR_POS, Blocks.STONE.defaultBlockState(), 3);
        }
    }

    private static void runCase(ScenarioContext ctx, ServerLevel level, String[] currentCase,
                                String caseName, Block floor) {
        currentCase[0] = caseName;
        level.setBlock(FLOOR_POS, floor.defaultBlockState(), 3);
        Level fakeLevel = createFakeLevel(level, floor.defaultBlockState());
        TestablePig pig = new TestablePig(fakeLevel);
        try {
            pig.setPos(FLOOR_POS.getX() + 0.5D, FLOOR_POS.getY() + 1.0D, FLOOR_POS.getZ() + 0.5D);
            pig.setOnGround(true);
            pig.callSpawnSprintParticle();
            JsonObject out = new JsonObject();
            out.addProperty("case", caseName);
            out.addProperty("done", true);
            ctx.recordReturn("Entity.spawnSprintParticle", out);
        } finally {
            pig.discard();
        }
    }

    private static Level createFakeLevel(ServerLevel realLevel, BlockState floorState) {
        Holder<DimensionType> dimType = realLevel.registryAccess()
                .registryOrThrow(Registries.DIMENSION_TYPE)
                .getHolderOrThrow(realLevel.dimensionTypeId());
        return new Level((WritableLevelData) realLevel.getLevelData(), realLevel.dimension(),
                realLevel.registryAccess(), dimType, () -> InactiveProfiler.INSTANCE,
                false, false, 0L, 0) {
            @Override
            public BlockState getBlockState(BlockPos pos) {
                return floorState;
            }

            @Override
            public void addParticle(ParticleOptions options, double x, double y, double z,
                                    double vx, double vy, double vz) {
                if (options instanceof BlockParticleOption bpo) {
                    BlockPos bpos = bpo.getPos();
                    TestHooks.emit("Q0680.addParticle",
                            "hasPos", bpos != null,
                            "pos", bpos == null ? "null" : bpos.toShortString());
                }
            }

            @Override
            public void sendBlockUpdated(BlockPos pos, BlockState oldState, BlockState newState, int flags) {
            }

            @Override
            public void playSeededSound(Player player, double x, double y, double z,
                                        Holder<SoundEvent> sound, SoundSource source,
                                        float volume, float pitch, long seed) {
            }

            @Override
            public void playSeededSound(Player player, Entity entity,
                                        Holder<SoundEvent> sound, SoundSource source,
                                        float volume, float pitch, long seed) {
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
            public void setMapData(String mapName, MapItemSavedData mapData) {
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
                return realLevel.getScoreboard();
            }

            @Override
            public RecipeManager getRecipeManager() {
                return realLevel.getRecipeManager();
            }

            @Override
            protected LevelEntityGetter<Entity> getEntities() {
                return null;
            }

            @Override
            public LevelTickAccess<Block> getBlockTicks() {
                return null;
            }

            @Override
            public LevelTickAccess<Fluid> getFluidTicks() {
                return null;
            }

            @Override
            public ChunkSource getChunkSource() {
                return realLevel.getChunkSource();
            }

            @Override
            public void levelEvent(Player player, int type, BlockPos pos, int data) {
            }

            @Override
            public void gameEvent(GameEvent event, Vec3 pos, GameEvent.Context context) {
            }

            @Override
            public RegistryAccess registryAccess() {
                return realLevel.registryAccess();
            }

            @Override
            public FeatureFlagSet enabledFeatures() {
                return realLevel.enabledFeatures();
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
                return realLevel.getUncachedNoiseBiome(x, y, z);
            }
        };
    }

    private static final class TestablePig extends Pig {
        TestablePig(Level level) {
            super(EntityType.PIG, level);
        }

        void callSpawnSprintParticle() {
            this.spawnSprintParticle();
        }
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterBlock(ResourceLocation id, boolean handled) {
        Block existing = ForgeRegistries.BLOCKS.getValue(id);
        if (ForgeRegistries.BLOCKS.containsKey(id) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block block = handled
                    ? new Block(BlockBehaviour.Properties.copy(Blocks.STONE)) {
                        @Override
                        public boolean addRunningEffects(BlockState state, Level world, BlockPos pos, Entity entity) {
                            TestHooks.emit("Q0680.addRunningEffects", "handled", true);
                            return true;
                        }
                    }
                    : new Block(BlockBehaviour.Properties.copy(Blocks.STONE)) {
                        @Override
                        public boolean addRunningEffects(BlockState state, Level world, BlockPos pos, Entity entity) {
                            TestHooks.emit("Q0680.addRunningEffects", "handled", false);
                            return false;
                        }
                    };
            blockReg.register(id, block);
            return block;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }
}
