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
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkSource;
import net.minecraft.world.level.entity.LevelEntityGetter;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import net.minecraft.world.level.storage.WritableLevelData;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.ticks.LevelTickAccess;
import net.minecraftforge.common.ToolAction;
import net.minecraftforge.common.ToolActions;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;
import net.minecraftforge.server.ServerLifecycleHooks;

import java.util.List;

/**
 * Q1084: {@code net/minecraft/world/item/ShovelItem#m_6225_} (useOn).
 *
 * <p>Covers {@code ShovelItem.java.patch#1.1} ({@code getToolModifiedState(context, SHOVEL_FLATTEN, false)})
 * and {@code #1.2} ({@code level.isEmptyBlock(pos.above())}).
 */
public final class Q1084Scenario implements QuestionScenario {
    private static final ResourceLocation FLATTEN_BLOCK_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1084_flattenable_block");
    private static final BlockPos TARGET_POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1084";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Block customBlock = getOrRegisterCustomBlock();
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q1084Player", TARGET_POS.offset(0, 0, 2), GameType.SURVIVAL, ctx);

        try {
            // Case 1 (#1.1): custom block flattened via getToolModifiedState hook.
            runCase(ctx, level, level, player, customBlock.defaultBlockState(), Blocks.AIR.defaultBlockState(), "custom_flatten_air_above");
            // Case 2 (#1.2): Level#isEmptyBlock overridden to false while pos.above() is AIR.
            // Forge consults isEmptyBlock (returns PASS); reverted vanilla checks getBlockState(pos.above()).isAir() (flattens).
            runCase(ctx, level, new NonEmptyBlockLevel(level), player, customBlock.defaultBlockState(), Blocks.AIR.defaultBlockState(), "is_empty_block_override");
            // Case 3: blocked above by stone.
            runCase(ctx, level, level, player, customBlock.defaultBlockState(), Blocks.STONE.defaultBlockState(), "custom_flatten_stone_above");
            // Case 4: vanilla grass block.
            runCase(ctx, level, level, player, Blocks.GRASS_BLOCK.defaultBlockState(), Blocks.AIR.defaultBlockState(), "grass_air_above");
            // Case 5: non-flattenable stone.
            runCase(ctx, level, level, player, Blocks.STONE.defaultBlockState(), Blocks.AIR.defaultBlockState(), "stone_pass");
        } finally {
            level.setBlock(TARGET_POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(TARGET_POS.above(), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    private static void runCase(ScenarioContext ctx, ServerLevel worldLevel, Level contextLevel, ServerPlayer player,
                                BlockState ground, BlockState above, String caseName) {
        worldLevel.setBlock(TARGET_POS, ground, Block.UPDATE_CLIENTS);
        worldLevel.setBlock(TARGET_POS.above(), above, Block.UPDATE_CLIENTS);
        ItemStack shovel = new ItemStack(Items.IRON_SHOVEL);
        player.setItemInHand(InteractionHand.MAIN_HAND, shovel);
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(TARGET_POS), Direction.UP, TARGET_POS, false);
        InteractionResult res = Items.IRON_SHOVEL.useOn(new UseOnContext(contextLevel, player, InteractionHand.MAIN_HAND, shovel, hit));

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("result", res.name());
        out.addProperty("blockAfter", BuiltInRegistries.BLOCK.getKey(worldLevel.getBlockState(TARGET_POS).getBlock()).toString());
        ctx.recordReturn("ShovelItem.useOn", out);
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterCustomBlock() {
        Block existing = ForgeRegistries.BLOCKS.getValue(FLATTEN_BLOCK_ID);
        if (ForgeRegistries.BLOCKS.containsKey(FLATTEN_BLOCK_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block b = new Block(BlockBehaviour.Properties.copy(Blocks.STONE)) {
                @Override
                public BlockState getToolModifiedState(BlockState state, UseOnContext context,
                                                       ToolAction toolAction, boolean simulate) {
                    if (toolAction == ToolActions.SHOVEL_FLATTEN) {
                        return Blocks.GOLD_BLOCK.defaultBlockState();
                    }
                    return null;
                }
            };
            blockReg.register(FLATTEN_BLOCK_ID, b);
            return b;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }

    private static final class NonEmptyBlockLevel extends Level {
        NonEmptyBlockLevel(ServerLevel template) {
            super((WritableLevelData) template.getLevelData(), template.dimension(), template.registryAccess(),
                    template.dimensionTypeRegistration(), template::getProfiler, false, false, 0L, 0);
        }

        private ServerLevel backingLevel() {
            ServerLevel lvl = ServerLifecycleHooks.getCurrentServer().getLevel(this.dimension());
            if (lvl == null) {
                throw new IllegalStateException("Missing backing ServerLevel for " + this.dimension());
            }
            return lvl;
        }

        @Override
        public boolean isEmptyBlock(BlockPos pos) {
            return false;
        }

        @Override
        public boolean setBlock(BlockPos pos, BlockState state, int flags, int recursionLeft) {
            return backingLevel().setBlock(pos, state, flags, recursionLeft);
        }

        @Override
        public void sendBlockUpdated(BlockPos pos, BlockState oldState, BlockState newState, int flags) {
            backingLevel().sendBlockUpdated(pos, oldState, newState, flags);
        }

        @Override
        public void playSeededSound(Player player, double x, double y, double z, Holder<SoundEvent> sound,
                                    SoundSource source, float volume, float pitch, long seed) {
            backingLevel().playSeededSound(player, x, y, z, sound, source, volume, pitch, seed);
        }

        @Override
        public void playSeededSound(Player player, Entity entity, Holder<SoundEvent> sound,
                                    SoundSource source, float volume, float pitch, long seed) {
            backingLevel().playSeededSound(player, entity, sound, source, volume, pitch, seed);
        }

        @Override
        public String gatherChunkSourceStats() {
            return backingLevel().gatherChunkSourceStats();
        }

        @Override
        public Entity getEntity(int id) {
            return backingLevel().getEntity(id);
        }

        @Override
        public MapItemSavedData getMapData(String mapName) {
            return backingLevel().getMapData(mapName);
        }

        @Override
        public void setMapData(String mapName, MapItemSavedData data) {
            backingLevel().setMapData(mapName, data);
        }

        @Override
        public int getFreeMapId() {
            return backingLevel().getFreeMapId();
        }

        @Override
        public void destroyBlockProgress(int breakerId, BlockPos pos, int progress) {
            backingLevel().destroyBlockProgress(breakerId, pos, progress);
        }

        @Override
        public Scoreboard getScoreboard() {
            return backingLevel().getScoreboard();
        }

        @Override
        public RecipeManager getRecipeManager() {
            return backingLevel().getRecipeManager();
        }

        @Override
        protected LevelEntityGetter<Entity> getEntities() {
            throw new UnsupportedOperationException();
        }

        @Override
        public LevelTickAccess<Block> getBlockTicks() {
            return backingLevel().getBlockTicks();
        }

        @Override
        public LevelTickAccess<Fluid> getFluidTicks() {
            return backingLevel().getFluidTicks();
        }

        @Override
        public ChunkSource getChunkSource() {
            return backingLevel().getChunkSource();
        }

        @Override
        public void levelEvent(Player player, int type, BlockPos pos, int data) {
            backingLevel().levelEvent(player, type, pos, data);
        }

        @Override
        public void gameEvent(GameEvent event, Vec3 position, GameEvent.Context context) {
            backingLevel().gameEvent(event, position, context);
        }

        @Override
        public List<? extends Player> players() {
            return backingLevel().players();
        }

        @Override
        public Holder<Biome> getUncachedNoiseBiome(int x, int y, int z) {
            return backingLevel().getUncachedNoiseBiome(x, y, z);
        }

        @Override
        public float getShade(Direction direction, boolean shade) {
            return backingLevel().getShade(direction, shade);
        }

        @Override
        public FeatureFlagSet enabledFeatures() {
            return backingLevel().enabledFeatures();
        }
    }
}
