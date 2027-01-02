package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.util.profiling.InactiveProfiler;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.item.BoneMealItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BonemealableBlock;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkSource;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.entity.LevelEntityGetter;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import net.minecraft.world.level.storage.WritableLevelData;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.ticks.LevelTickAccess;
import net.minecraftforge.event.entity.player.BonemealEvent;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

import java.util.List;

/**
 * Q1017: {@code net/minecraft/world/item/BoneMealItem#m_6225_} (useOn).
 *
 * <p>Covers {@code patches/net/minecraft/world/item/BoneMealItem.java.patch#1.1}:
 * forwards {@code context.getPlayer()} into {@code applyBonemeal} instead of using {@code FakePlayerFactory},
 * and exercises all branches in {@code useOn} and {@code applyBonemeal}.
 */
public final class Q1017Scenario implements QuestionScenario {
    private static final ResourceLocation NO_SUCCESS_BLOCK_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1017_no_success_bonemeal");
    private static final BlockPos TARGET_POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1017";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Block noSuccess = getOrRegisterNoSuccessBlock();
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q1017Player", QuestionArena.ORIGIN.east(2), GameType.SURVIVAL, ctx);
        level.setBlock(TARGET_POS.below(), Blocks.FARMLAND.defaultBlockState(), 3);
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            final int[] mode = new int[]{0}; // 0=DEFAULT, 1=CANCEL, 2=ALLOW
            events.on((BonemealEvent event) -> {
                if (!TARGET_POS.equals(event.getPos())) {
                    return;
                }
                if (mode[0] == 1) {
                    JsonObject data = new JsonObject();
                    data.addProperty("playerName",
                            event.getEntity() == null ? "null" : event.getEntity().getGameProfile().getName());
                    ctx.recordEvent("BonemealEvent", data);
                    event.setCanceled(true);
                } else if (mode[0] == 2) {
                    event.setResult(Event.Result.ALLOW);
                }
            });

            // Case 1: canceled BonemealEvent (hook < 0) -> catches revert via player name.
            mode[0] = 1;
            level.setBlock(TARGET_POS, Blocks.WHEAT.defaultBlockState(), 3);
            useOn(ctx, player, "canceled");

            // Case 2: allowed BonemealEvent (hook > 0) -> returns true from applyBonemeal & useOn.
            mode[0] = 2;
            level.setBlock(TARGET_POS, Blocks.STONE.defaultBlockState(), 3);
            useOn(ctx, player, "allowed");

            // Case 3: default event on non-bonemealable stone (hook == 0, not BonemealableBlock).
            mode[0] = 0;
            level.setBlock(TARGET_POS, Blocks.STONE.defaultBlockState(), 3);
            useOn(ctx, player, "stone_default");

            // Case 4: mature wheat (isValidBonemealTarget == false).
            level.setBlock(TARGET_POS, Blocks.WHEAT.defaultBlockState().setValue(CropBlock.AGE, 7), 3);
            useOn(ctx, player, "mature_wheat");

            // Case 5: young wheat on ServerLevel (isValidBonemealTarget == true, isBonemealSuccess == true).
            level.setBlock(TARGET_POS, Blocks.WHEAT.defaultBlockState().setValue(CropBlock.AGE, 0), 3);
            useOn(ctx, player, "young_wheat");

            // Case 6: custom BonemealableBlock with isBonemealSuccess == false.
            level.setBlock(TARGET_POS, noSuccess.defaultBlockState(), 3);
            useOn(ctx, player, "no_success_block");

            // Case 7: non-ServerLevel branch in applyBonemeal (line 71).
            Level fakeLevel = createFakeLevel(level, Blocks.WHEAT.defaultBlockState());
            boolean clientResult = BoneMealItem.applyBonemeal(
                    new ItemStack(Items.BONE_MEAL), fakeLevel, TARGET_POS, player);
            JsonObject out = new JsonObject();
            out.addProperty("case", "non_server_level");
            out.addProperty("applied", clientResult);
            ctx.recordReturn("BoneMealItem.applyBonemeal", out);
        } finally {
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            level.setBlock(TARGET_POS, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(TARGET_POS.below(), Blocks.STONE.defaultBlockState(), 3);
        }
    }

    private static void useOn(ScenarioContext ctx, ServerPlayer player, String caseName) {
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.BONE_MEAL, 1));
        BlockHitResult hit = new BlockHitResult(
                new Vec3(TARGET_POS.getX() + 0.5D, TARGET_POS.getY() + 0.5D, TARGET_POS.getZ() + 0.5D),
                Direction.UP, TARGET_POS, false);
        InteractionResult res = Items.BONE_MEAL.useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, hit));
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("result", res.name());
        ctx.recordReturn("BoneMealItem.useOn", out);
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterNoSuccessBlock() {
        Block existing = ForgeRegistries.BLOCKS.getValue(NO_SUCCESS_BLOCK_ID);
        if (ForgeRegistries.BLOCKS.containsKey(NO_SUCCESS_BLOCK_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block block = new NoSuccessBlock();
            blockReg.register(NO_SUCCESS_BLOCK_ID, block);
            return block;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }

    private static final class NoSuccessBlock extends Block implements BonemealableBlock {
        NoSuccessBlock() {
            super(BlockBehaviour.Properties.copy(Blocks.STONE));
        }

        @Override
        public boolean isValidBonemealTarget(LevelReader level, BlockPos pos, BlockState state, boolean isClient) {
            return true;
        }

        @Override
        public boolean isBonemealSuccess(Level level, RandomSource random, BlockPos pos, BlockState state) {
            return false;
        }

        @Override
        public void performBonemeal(ServerLevel level, RandomSource random, BlockPos pos, BlockState state) {
        }
    }

    private static Level createFakeLevel(ServerLevel realLevel, BlockState stateAtPos) {
        Holder<DimensionType> dimType = realLevel.registryAccess()
                .registryOrThrow(Registries.DIMENSION_TYPE)
                .getHolderOrThrow(realLevel.dimensionTypeId());
        return new Level((WritableLevelData) realLevel.getLevelData(), realLevel.dimension(),
                realLevel.registryAccess(), dimType, () -> InactiveProfiler.INSTANCE,
                false, false, 0L, 0) {
            @Override
            public BlockState getBlockState(BlockPos pos) {
                return stateAtPos;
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
}
