package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

import java.util.Set;

/**
 * Q1334: {@code net/minecraft/world/level/chunk/LevelChunk#registerAllBlockEntitiesAfterLevelLoad}.
 *
 * <p>Covers {@code LevelChunk.java.patch#10.1}:
 * {@code this.level.addFreshBlockEntities(this.blockEntities.values());}.
 */
public final class Q1334Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_BLOCK_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1334_load_block");
    private static final ResourceLocation CUSTOM_BE_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1334_load_be");

    @Override
    public String questionId() {
        return "Q1334";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        BlockPos pos = QuestionArena.ORIGIN.above();
        BlockState prev = level.getBlockState(pos);
        long prevDayTime = level.getDayTime();
        GameRules.BooleanValue dayLight = level.getGameRules().getRule(GameRules.RULE_DAYLIGHT);
        GameRules.BooleanValue weather = level.getGameRules().getRule(GameRules.RULE_WEATHER_CYCLE);
        GameRules.BooleanValue mobSpawn = level.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING);
        boolean prevDay = dayLight.get();
        boolean prevWeather = weather.get();
        boolean prevMobSpawn = mobSpawn.get();

        // Register custom block + BlockEntityType whose onLoad records invocations into a shared array.
        final int[] onLoadCount = new int[]{0};
        Block customBlock = getOrRegisterBlock();
        BlockEntityType<?> beType = getOrRegisterBeType(customBlock);
        BlockEntity customBe = new BlockEntity(beType, pos, customBlock.defaultBlockState()) {
            @Override
            public void onLoad() {
                super.onLoad();
                onLoadCount[0]++;
            }
        };

        try {
            dayLight.set(false, server);
            weather.set(false, server);
            mobSpawn.set(false, server);

            level.setBlock(pos, customBlock.defaultBlockState(), 2);
            LevelChunk chunk = level.getChunkAt(pos);
            chunk.setBlockEntity(customBe);

            // Reset counter after initial setBlockEntity onLoad call.
            onLoadCount[0] = 0;

            // Calls addFreshBlockEntities(blockEntities.values()) in Forge (#10.1).
            chunk.registerAllBlockEntitiesAfterLevelLoad();
            int afterRegisterBeforeTick = onLoadCount[0];

            // Tick block entities so freshBlockEntities invokes BlockEntity#onLoad().
            level.tick(() -> false);
            int afterTick = onLoadCount[0];

            JsonObject out = new JsonObject();
            out.addProperty("afterRegisterBeforeTick", afterRegisterBeforeTick);
            out.addProperty("afterTick", afterTick);
            ctx.recordReturn("LevelChunk.registerAllBlockEntitiesAfterLevelLoad", out);
        } finally {
            level.setBlock(pos, prev, 2);
            dayLight.set(prevDay, server);
            weather.set(prevWeather, server);
            mobSpawn.set(prevMobSpawn, server);
            level.setDayTime(prevDayTime);
        }
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterBlock() {
        Block existing = ForgeRegistries.BLOCKS.getValue(CUSTOM_BLOCK_ID);
        if (ForgeRegistries.BLOCKS.containsKey(CUSTOM_BLOCK_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block block = new CustomEntityBlock(BlockBehaviour.Properties.copy(Blocks.STONE));
            blockReg.register(CUSTOM_BLOCK_ID, block);
            return block;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }

    @SuppressWarnings("unchecked")
    private static BlockEntityType<?> getOrRegisterBeType(Block block) {
        BlockEntityType<?> existing = ForgeRegistries.BLOCK_ENTITY_TYPES.getValue(CUSTOM_BE_ID);
        if (ForgeRegistries.BLOCK_ENTITY_TYPES.containsKey(CUSTOM_BE_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<BlockEntityType<?>> beReg = (ForgeRegistry<BlockEntityType<?>>) ForgeRegistries.BLOCK_ENTITY_TYPES;
        MappedRegistry<?> builtinBe = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK_ENTITY_TYPE;
        builtinBe.unfreeze();
        beReg.unfreeze();
        try {
            BlockEntityType<BlockEntity> type = new BlockEntityType<>(
                    (p, s) -> new BlockEntity(ForgeRegistries.BLOCK_ENTITY_TYPES.getValue(CUSTOM_BE_ID), p, s) {},
                    Set.of(block),
                    null);
            beReg.register(CUSTOM_BE_ID, type);
            return type;
        } finally {
            beReg.freeze();
            builtinBe.freeze();
        }
    }

    private static final class CustomEntityBlock extends Block implements EntityBlock {
        CustomEntityBlock(Properties props) {
            super(props);
        }

        @Override
        public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
            BlockEntityType<?> type = ForgeRegistries.BLOCK_ENTITY_TYPES.getValue(CUSTOM_BE_ID);
            if (type == null) {
                return null;
            }
            return new BlockEntity(type, pos, state) {};
        }
    }
}
