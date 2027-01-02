package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraftforge.event.entity.living.MobSpawnEvent;
import net.minecraftforge.eventbus.api.Event;

import java.util.List;

/**
 * Q1169: {@code net/minecraft/world/level/NaturalSpawner#m_46991_} (isValidPositionForMob).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/NaturalSpawner.java.patch#4.1}:
 * {@code return ForgeEventFactory.checkSpawnPosition(mob, level, MobSpawnType.NATURAL);}.
 * Invokes {@link NaturalSpawner#spawnCategoryForPosition} with a fake player 32 blocks away
 * (so {@code getNearestPlayer} and {@code isRightDistanceToPlayerAndSpawnPoint} pass).
 */
public final class Q1169Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1169";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        QuestionArena.clearArena(level);
        prepareGrassPlatform(level, true);
        long origDayTime = level.getDayTime();
        Difficulty origDifficulty = server.getWorldData().getDifficulty();
        // Place player 32 blocks away (24 <= dist < 128 required by NaturalSpawner).
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q1169Player", QuestionArena.ORIGIN.offset(32, 0, 0), GameType.SURVIVAL, ctx);
        level.addNewPlayer(player);
        server.setDifficulty(Difficulty.NORMAL, true);

        final Event.Result[] forcedResult = new Event.Result[]{Event.Result.DEFAULT};
        final boolean[] eventFired = new boolean[]{false};
        final boolean[] anySpawned = new boolean[]{false};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((MobSpawnEvent.PositionCheck event) -> {
                if (event.getSpawnType() != MobSpawnType.NATURAL) {
                    return;
                }
                eventFired[0] = true;
                event.setResult(forcedResult[0]);
            });

            runCase(level, "deny_event", Event.Result.DENY, forcedResult, eventFired, anySpawned, ctx);
            runCase(level, "allow_event", Event.Result.ALLOW, forcedResult, eventFired, anySpawned, ctx);
        } finally {
            level.removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
            level.setDayTime(origDayTime);
            server.setDifficulty(origDifficulty, true);
            cleanupSpawned(level);
            prepareGrassPlatform(level, false);
            QuestionArena.clearArena(level);
        }
    }

    private static void runCase(ServerLevel level, String caseName, Event.Result result,
                                Event.Result[] forcedResult, boolean[] eventFired,
                                boolean[] anySpawned, ScenarioContext ctx) {
        forcedResult[0] = result;
        eventFired[0] = false;
        anySpawned[0] = false;

        ChunkAccess chunk = level.getChunk(QuestionArena.ORIGIN);
        BlockPos pos = QuestionArena.ORIGIN;
        try {
            // Try CREATURE at noon first, then MONSTER at midnight so any biome triggers isValidPositionForMob.
            level.setDayTime(6000L);
            for (int i = 0; i < 40 && !eventFired[0]; i++) {
                NaturalSpawner.spawnCategoryForPosition(
                        MobCategory.CREATURE, level, chunk, pos,
                        (type, p, c) -> true,
                        (mob, c) -> {
                            anySpawned[0] = true;
                            mob.discard();
                        });
            }
            if (!eventFired[0]) {
                level.setDayTime(18000L);
                for (int i = 0; i < 40 && !eventFired[0]; i++) {
                    NaturalSpawner.spawnCategoryForPosition(
                            MobCategory.MONSTER, level, chunk, pos,
                            (type, p, c) -> true,
                            (mob, c) -> {
                                anySpawned[0] = true;
                                mob.discard();
                            });
                }
            }
            JsonObject out = new JsonObject();
            out.addProperty("case", caseName);
            out.addProperty("eventFired", eventFired[0]);
            out.addProperty("anySpawned", anySpawned[0]);
            ctx.recordReturn("NaturalSpawner.isValidPositionForMob", out);
        } finally {
            cleanupSpawned(level);
        }
    }

    private static void prepareGrassPlatform(ServerLevel level, boolean grass) {
        for (int dx = -8; dx <= 8; dx++) {
            for (int dz = -8; dz <= 8; dz++) {
                BlockPos floor = QuestionArena.ORIGIN.offset(dx, -1, dz);
                level.setBlock(floor, (grass ? Blocks.GRASS_BLOCK : Blocks.STONE).defaultBlockState(), 3);
                if (grass) {
                    for (int dy = 0; dy <= 3; dy++) {
                        BlockPos air = QuestionArena.ORIGIN.offset(dx, dy, dz);
                        if (!level.getBlockState(air).isAir()) {
                            level.setBlock(air, Blocks.AIR.defaultBlockState(), 3);
                        }
                    }
                }
            }
        }
    }

    private static void cleanupSpawned(ServerLevel level) {
        List<Mob> mobs = level.getEntitiesOfClass(Mob.class, QuestionArena.ARENA_BOX.inflate(16.0));
        for (Mob mob : mobs) {
            mob.discard();
        }
    }
}
