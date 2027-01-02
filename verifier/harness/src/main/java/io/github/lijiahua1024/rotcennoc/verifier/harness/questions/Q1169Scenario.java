package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.animal.Animal;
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
 * Invokes {@link NaturalSpawner#spawnCategoryForPosition} because {@code isValidPositionForMob} is private.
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

        final String[] currentCase = new String[]{""};
        final Event.Result[] forcedResult = new Event.Result[]{Event.Result.DEFAULT};
        final boolean[] eventFired = new boolean[]{false};
        final boolean[] anySpawned = new boolean[]{false};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((MobSpawnEvent.PositionCheck event) -> {
                if (event.getSpawnType() != net.minecraft.world.entity.MobSpawnType.NATURAL) {
                    return;
                }
                eventFired[0] = true;
                event.setResult(forcedResult[0]);
            });

            runCase(level, "deny_event", Event.Result.DENY, currentCase, forcedResult, eventFired, anySpawned, ctx);
            runCase(level, "allow_event", Event.Result.ALLOW, currentCase, forcedResult, eventFired, anySpawned, ctx);
        } finally {
            cleanupSpawned(level);
            prepareGrassPlatform(level, false);
            QuestionArena.clearArena(level);
        }
    }

    private static void runCase(ServerLevel level, String caseName, Event.Result result,
                                String[] currentCase, Event.Result[] forcedResult,
                                boolean[] eventFired, boolean[] anySpawned, ScenarioContext ctx) {
        currentCase[0] = caseName;
        forcedResult[0] = result;
        eventFired[0] = false;
        anySpawned[0] = false;

        ChunkAccess chunk = level.getChunk(QuestionArena.ORIGIN);
        BlockPos[] seeds = new BlockPos[]{
                QuestionArena.ORIGIN,
                QuestionArena.ORIGIN.offset(2, 0, 0),
                QuestionArena.ORIGIN.offset(-2, 0, 0),
                QuestionArena.ORIGIN.offset(0, 0, 2),
                QuestionArena.ORIGIN.offset(0, 0, -2)
        };
        try {
            for (BlockPos pos : seeds) {
                NaturalSpawner.spawnCategoryForPosition(
                        MobCategory.CREATURE, level, chunk, pos,
                        (type, p, c) -> true,
                        (mob, c) -> {
                            anySpawned[0] = true;
                            mob.discard();
                        });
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
        for (int dx = -6; dx <= 6; dx++) {
            for (int dz = -6; dz <= 6; dz++) {
                BlockPos floor = QuestionArena.ORIGIN.offset(dx, -1, dz);
                level.setBlock(floor, (grass ? Blocks.GRASS_BLOCK : Blocks.STONE).defaultBlockState(), 3);
                if (grass) {
                    for (int dy = 0; dy <= 2; dy++) {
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
        List<Mob> mobs = level.getEntitiesOfClass(Mob.class, QuestionArena.ARENA_BOX.inflate(16.0),
                m -> m instanceof Animal || m.getType().getCategory() == MobCategory.CREATURE);
        for (Mob mob : mobs) {
            mob.discard();
        }
    }
}
