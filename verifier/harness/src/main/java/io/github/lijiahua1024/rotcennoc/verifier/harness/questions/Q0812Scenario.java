package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Bee;
import net.minecraft.world.level.block.BeehiveBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BeehiveBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

import java.util.Set;

/**
 * Q0812: {@code net/minecraft/world/entity/animal/Bee#m_27872_} (isHiveValid).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/animal/Bee.java.patch#1.1}:
 * {@code return blockentity instanceof BeehiveBlockEntity;} instead of checking
 * {@code blockentity.getType() == BlockEntityType.BEEHIVE}.
 */
public final class Q0812Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_HIVE_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0812_custom_beehive");
    private static final ResourceLocation CUSTOM_HIVE_BE_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0812_custom_beehive_be");
    private static final BlockPos HIVE_POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q0812";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        QuestionArena.clearArena(level);
        ensureCustomHiveRegistered();
        Block customHive = ForgeRegistries.BLOCKS.getValue(CUSTOM_HIVE_ID);

        try {
            runCase(level, "custom_beehive_subclass_be", customHive.defaultBlockState(), true, ctx);
            runCase(level, "vanilla_beehive", Blocks.BEEHIVE.defaultBlockState(), true, ctx);
            runCase(level, "stone_not_hive", Blocks.STONE.defaultBlockState(), true, ctx);
            runCase(level, "no_hive_pos", Blocks.AIR.defaultBlockState(), false, ctx);
        } finally {
            level.setBlock(HIVE_POS, Blocks.AIR.defaultBlockState(), 3);
            QuestionArena.clearArena(level);
        }
    }

    private static void runCase(ServerLevel level, String caseName, BlockState blockState,
                                boolean assignHive, ScenarioContext ctx) {
        level.setBlock(HIVE_POS, blockState, 3);
        Bee bee = new Bee(EntityType.BEE, level);
        bee.setPos(HIVE_POS.getX() + 0.5, HIVE_POS.getY() + 1.5, HIVE_POS.getZ() + 0.5);
        bee.setNoGravity(true);
        if (assignHive) {
            CompoundTag tag = new CompoundTag();
            tag.put("HivePos", NbtUtils.writeBlockPos(HIVE_POS));
            bee.readAdditionalSaveData(tag);
        }
        try {
            for (int i = 0; i < 25; i++) {
                bee.tick();
            }
            JsonObject out = new JsonObject();
            out.addProperty("case", caseName);
            out.addProperty("hasHiveAfter", bee.hasHive());
            ctx.recordReturn("Bee.isHiveValid", out);
        } finally {
            bee.discard();
            level.setBlock(HIVE_POS, Blocks.AIR.defaultBlockState(), 3);
        }
    }

    @SuppressWarnings("unchecked")
    private static void ensureCustomHiveRegistered() {
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        if (!blockReg.containsKey(CUSTOM_HIVE_ID)) {
            builtinBlocks.unfreeze();
            blockReg.unfreeze();
            try {
                blockReg.register(CUSTOM_HIVE_ID, new BeehiveBlock(BlockBehaviour.Properties.copy(Blocks.BEEHIVE)) {
                    @Override
                    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
                        BlockEntityType<?> customType = ForgeRegistries.BLOCK_ENTITY_TYPES.getValue(CUSTOM_HIVE_BE_ID);
                        return new BeehiveBlockEntity(pos, state) {
                            @Override
                            public BlockEntityType<?> getType() {
                                return customType;
                            }
                        };
                    }
                });
            } finally {
                blockReg.freeze();
                builtinBlocks.freeze();
            }
        }

        ForgeRegistry<BlockEntityType<?>> beReg =
                (ForgeRegistry<BlockEntityType<?>>) ForgeRegistries.BLOCK_ENTITY_TYPES;
        MappedRegistry<?> builtinBe = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK_ENTITY_TYPE;
        if (!beReg.containsKey(CUSTOM_HIVE_BE_ID)) {
            builtinBe.unfreeze();
            beReg.unfreeze();
            try {
                Block customHive = ForgeRegistries.BLOCKS.getValue(CUSTOM_HIVE_ID);
                BlockEntityType<BeehiveBlockEntity> beType = new BlockEntityType<>(
                        (pos, state) -> new BeehiveBlockEntity(pos, state),
                        Set.of(customHive),
                        null);
                beReg.register(CUSTOM_HIVE_BE_ID, beType);
            } finally {
                beReg.freeze();
                builtinBe.freeze();
            }
        }
    }
}
