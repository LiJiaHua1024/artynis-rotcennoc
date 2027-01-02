package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1336: {@code net/minecraft/world/level/chunk/LevelChunk#m_187971_} (replaceWithPacketData).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/chunk/LevelChunk.java.patch#8.1}:
 * {@code blockentity.handleUpdateTag(tag);} instead of {@code blockentity.load(tag);}.
 */
public final class Q1336Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_BLOCK_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1336_update_tag_block");
    private static final ResourceLocation CUSTOM_BE_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1336_update_tag_be");
    private static final String CALLED_KEY = "q1336_called";
    private static final BlockPos BE_POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1336";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Block customBlock = getOrRegisterCustomBlock();
        BlockEntityType<BlockEntity> customBeType = getOrRegisterCustomBeType(customBlock);

        level.setBlock(BE_POS, customBlock.defaultBlockState(), Block.UPDATE_CLIENTS);
        LevelChunk chunk = level.getChunkAt(BE_POS);
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            for (LevelChunkSection section : chunk.getSections()) {
                section.write(buf);
            }
            CompoundTag payload = new CompoundTag();
            payload.putString("marker", "from_packet");

            runCase(ctx, chunk, buf, "matching_be_non_null_tag", BE_POS, customBeType, payload);
            runCase(ctx, chunk, buf, "missing_be", BE_POS.above(), customBeType, payload);
            runCase(ctx, chunk, buf, "null_tag", BE_POS, customBeType, null);
            runCase(ctx, chunk, buf, "mismatched_be_type", BE_POS, BlockEntityType.CHEST, payload);
        } finally {
            buf.release();
            level.setBlock(BE_POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    private static void runCase(ScenarioContext ctx, LevelChunk chunk, FriendlyByteBuf buf,
                                String caseName, BlockPos targetPos,
                                BlockEntityType<?> targetType, CompoundTag tag) {
        BlockEntity be = chunk.getBlockEntity(BE_POS, LevelChunk.EntityCreationType.IMMEDIATE);
        if (be != null) {
            be.getPersistentData().remove(CALLED_KEY);
        }
        buf.readerIndex(0);
        chunk.replaceWithPacketData(buf, new CompoundTag(), output -> output.accept(targetPos, targetType, tag));

        BlockEntity after = chunk.getBlockEntity(BE_POS, LevelChunk.EntityCreationType.IMMEDIATE);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("called", after == null ? "null_be" : after.getPersistentData().getString(CALLED_KEY));
        ctx.recordReturn("LevelChunk.replaceWithPacketData", out);
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterCustomBlock() {
        Block existing = ForgeRegistries.BLOCKS.getValue(CUSTOM_BLOCK_ID);
        if (ForgeRegistries.BLOCKS.containsKey(CUSTOM_BLOCK_ID) && existing instanceof EntityBlock) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block custom = new CustomUpdateTagBlock(BlockBehaviour.Properties.copy(Blocks.STONE));
            blockReg.register(CUSTOM_BLOCK_ID, custom);
            return custom;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }

    @SuppressWarnings("unchecked")
    private static BlockEntityType<BlockEntity> getOrRegisterCustomBeType(Block block) {
        BlockEntityType<?> existing = ForgeRegistries.BLOCK_ENTITY_TYPES.getValue(CUSTOM_BE_ID);
        if (ForgeRegistries.BLOCK_ENTITY_TYPES.containsKey(CUSTOM_BE_ID) && existing != null) {
            return (BlockEntityType<BlockEntity>) existing;
        }
        ForgeRegistry<BlockEntityType<?>> beReg = (ForgeRegistry<BlockEntityType<?>>) ForgeRegistries.BLOCK_ENTITY_TYPES;
        MappedRegistry<?> builtinBe = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK_ENTITY_TYPE;
        builtinBe.unfreeze();
        beReg.unfreeze();
        try {
            BlockEntityType<BlockEntity> type = BlockEntityType.Builder
                    .of(CustomUpdateTagBlockEntity::new, block)
                    .build(null);
            beReg.register(CUSTOM_BE_ID, type);
            return type;
        } finally {
            beReg.freeze();
            builtinBe.freeze();
        }
    }

    private static final class CustomUpdateTagBlock extends Block implements EntityBlock {
        CustomUpdateTagBlock(Properties properties) {
            super(properties);
        }

        @Override
        public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
            return new CustomUpdateTagBlockEntity(pos, state);
        }
    }

    private static final class CustomUpdateTagBlockEntity extends BlockEntity {
        CustomUpdateTagBlockEntity(BlockPos pos, BlockState state) {
            super(ForgeRegistries.BLOCK_ENTITY_TYPES.getValue(CUSTOM_BE_ID), pos, state);
        }

        @Override
        public void load(CompoundTag tag) {
            super.load(tag);
            this.getPersistentData().putString(CALLED_KEY, "load");
        }

        @Override
        public void handleUpdateTag(CompoundTag tag) {
            this.getPersistentData().putString(CALLED_KEY, "handleUpdateTag");
        }
    }
}
