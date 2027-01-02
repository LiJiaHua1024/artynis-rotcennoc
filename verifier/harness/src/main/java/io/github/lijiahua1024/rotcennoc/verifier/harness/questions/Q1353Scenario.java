package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.SpawnerBlockEntity;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.MonsterRoomFeature;
import net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration;
import net.minecraftforge.common.DungeonHooks;

import java.util.Optional;

/**
 * Q1353: {@code net/minecraft/world/level/levelgen/feature/MonsterRoomFeature#m_225153_}
 * (randomEntityId).
 *
 * <p>Covers {@code MonsterRoomFeature.java.patch#1.1}: delegating to
 * {@link DungeonHooks#getRandomDungeonMob(RandomSource)} instead of vanilla's fixed mob list.
 */
public final class Q1353Scenario implements QuestionScenario {
    private static final BlockPos ORIGIN = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1353";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        int removedWeight = DungeonHooks.removeDungeonMob(EntityType.PIG);
        DungeonHooks.addDungeonMob(EntityType.PIG, 1_000_000);
        try {
            buildChamber(level);
            MonsterRoomFeature feature = new MonsterRoomFeature(NoneFeatureConfiguration.CODEC);
            FeaturePlaceContext<NoneFeatureConfiguration> fpc = new FeaturePlaceContext<>(
                    Optional.empty(),
                    level,
                    level.getChunkSource().getGenerator(),
                    RandomSource.create(1353L),
                    ORIGIN,
                    NoneFeatureConfiguration.INSTANCE
            );
            boolean placed = feature.place(fpc);
            String spawnerMob = "";
            BlockEntity be = level.getBlockEntity(ORIGIN);
            if (be instanceof SpawnerBlockEntity spawnerBe) {
                CompoundTag saved = spawnerBe.saveWithoutMetadata();
                spawnerMob = saved.getCompound("SpawnData").getCompound("entity").getString("id");
            }
            JsonObject out = new JsonObject();
            out.addProperty("placed", placed);
            out.addProperty("spawnerMob", spawnerMob);
            ctx.recordReturn("MonsterRoomFeature.randomEntityId", out);
        } finally {
            DungeonHooks.removeDungeonMob(EntityType.PIG);
            if (removedWeight > 0) {
                DungeonHooks.addDungeonMob(EntityType.PIG, removedWeight);
            }
            clearChamber(level);
        }
    }

    private static void buildChamber(ServerLevel level) {
        for (int dx = -5; dx <= 5; dx++) {
            for (int dy = -1; dy <= 4; dy++) {
                for (int dz = -5; dz <= 5; dz++) {
                    boolean isCorridor = (dx == 0 && (dy == 0 || dy == 1) && dz >= -4 && dz <= 4);
                    Block block = isCorridor ? Blocks.AIR : Blocks.STONE;
                    level.setBlock(ORIGIN.offset(dx, dy, dz), block.defaultBlockState(), Block.UPDATE_CLIENTS);
                }
            }
        }
    }

    private static void clearChamber(ServerLevel level) {
        for (int dx = -5; dx <= 5; dx++) {
            for (int dy = -1; dy <= 4; dy++) {
                for (int dz = -5; dz <= 5; dz++) {
                    BlockPos p = ORIGIN.offset(dx, dy, dz);
                    level.removeBlockEntity(p);
                    Block block = (dy == -1) ? Blocks.STONE : Blocks.AIR;
                    level.setBlock(p, block.defaultBlockState(), Block.UPDATE_CLIENTS);
                }
            }
        }
    }
}
