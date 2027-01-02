package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.living.MobSpawnEvent;
import net.minecraftforge.eventbus.api.Event;

import java.util.ArrayList;
import java.util.List;

/**
 * Q1168: {@code net/minecraft/world/level/NaturalSpawner#m_220450_} (spawnMobsForChunkGeneration).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/NaturalSpawner.java.patch#8.1}:
 * calling {@code ForgeEventFactory.checkSpawnPosition(mob, level, MobSpawnType.CHUNK_GENERATION)}.
 */
public final class Q1168Scenario implements QuestionScenario {
    private static final ChunkPos TARGET_CHUNK = new ChunkPos(QuestionArena.ORIGIN);

    @Override
    public String questionId() {
        return "Q1168";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Holder<Biome> plains = level.registryAccess().registryOrThrow(Registries.BIOME).getHolderOrThrow(Biomes.PLAINS);
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        int baseX = TARGET_CHUNK.getMinBlockX();
        int baseZ = TARGET_CHUNK.getMinBlockZ();
        for (int dx = 0; dx < 16; dx++) {
            for (int dz = 0; dz < 16; dz++) {
                cursor.set(baseX + dx, QuestionArena.ORIGIN.getY() - 1, baseZ + dz);
                level.setBlock(cursor, Blocks.GRASS_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS);
                cursor.set(baseX + dx, QuestionArena.ORIGIN.getY(), baseZ + dz);
                level.setBlock(cursor, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            }
        }

        final String[] currentCase = new String[]{""};
        final Event.Result[] desired = new Event.Result[]{Event.Result.DEFAULT};
        final int[] positionChecks = new int[]{0};
        final int[] spawnedCount = new int[]{0};
        List<Entity> spawned = new ArrayList<>();

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((MobSpawnEvent.PositionCheck event) -> {
                if (currentCase[0].isEmpty() || event.getSpawnType() != MobSpawnType.CHUNK_GENERATION) {
                    return;
                }
                positionChecks[0]++;
                event.setResult(desired[0]);
            });
            events.on((EntityJoinLevelEvent event) -> {
                if (currentCase[0].isEmpty() || !(event.getEntity() instanceof Mob)) {
                    return;
                }
                spawned.add(event.getEntity());
                spawnedCount[0]++;
            });

            runCase(level, ctx, plains, currentCase, desired, positionChecks, spawnedCount,
                    "deny_all_chunkgen", Event.Result.DENY);
            runCase(level, ctx, plains, currentCase, desired, positionChecks, spawnedCount,
                    "allow_chunkgen", Event.Result.ALLOW);
        } finally {
            for (Entity entity : spawned) {
                entity.discard();
            }
            for (int dx = 0; dx < 16; dx++) {
                for (int dz = 0; dz < 16; dz++) {
                    cursor.set(baseX + dx, QuestionArena.ORIGIN.getY() - 1, baseZ + dz);
                    level.setBlock(cursor, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
                }
            }
        }
    }

    private static void runCase(ServerLevel level, ScenarioContext ctx, Holder<Biome> plains,
                                String[] currentCase, Event.Result[] desired,
                                int[] positionChecks, int[] spawnedCount,
                                String caseName, Event.Result result) {
        positionChecks[0] = 0;
        spawnedCount[0] = 0;
        desired[0] = result;
        currentCase[0] = caseName;

        final int[] floatCalls = new int[]{0};
        RandomSource forced = new LegacyRandomSource(1168L) {
            @Override
            public float nextFloat() {
                return floatCalls[0]++ == 0 ? 0.0F : 1.0F;
            }
        };
        NaturalSpawner.spawnMobsForChunkGeneration(level, plains, TARGET_CHUNK, forced);
        currentCase[0] = "";

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("sawPositionCheck", positionChecks[0] > 0);
        out.addProperty("spawnedAny", spawnedCount[0] > 0);
        ctx.recordReturn("NaturalSpawner.spawnMobsForChunkGeneration", out);
    }
}
