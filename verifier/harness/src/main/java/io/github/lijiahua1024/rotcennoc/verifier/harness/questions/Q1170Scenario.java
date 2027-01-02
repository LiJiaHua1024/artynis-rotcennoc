package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraftforge.event.entity.living.LivingPackSizeEvent;
import net.minecraftforge.event.entity.living.MobSpawnEvent;
import net.minecraftforge.eventbus.api.Event;

/**
 * Q1170: {@code net/minecraft/world/level/NaturalSpawner#m_47038_} (spawnCategoryForPosition).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/NaturalSpawner.java.patch#3.1}:
 * checks {@code ForgeEventFactory.getMaxSpawnPackSize(mob)} instead of {@code mob.getMaxSpawnClusterSize()}.
 */
public final class Q1170Scenario implements QuestionScenario {
    private static final BlockPos SPAWN_POS = new BlockPos(2000, 150, 2000);
    private static final BlockPos PLAYER_POS = new BlockPos(2030, 150, 2000);

    @Override
    public String questionId() {
        return "Q1170";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q1170Player", PLAYER_POS, GameType.SURVIVAL, ctx);
        level.addNewPlayer(player);
        buildPlatform(level, true);
        LevelChunk chunk = level.getChunkAt(SPAWN_POS);

        final int[] cap = new int[]{1};
        final boolean[] fired = new boolean[]{false};
        final int[] spawned = new int[]{0};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((MobSpawnEvent.PositionCheck event) -> {
                if (event.getLevel().getLevel() == level) {
                    event.setResult(Event.Result.ALLOW);
                }
            });
            events.on((LivingPackSizeEvent event) -> {
                fired[0] = true;
                event.setMaxPackSize(cap[0]);
                event.setResult(Event.Result.ALLOW);
            });

            MobCategory[] categories = new MobCategory[]{
                    MobCategory.CREATURE, MobCategory.MONSTER
            };

            // Case 1: maxPackSize = 1 -> stops at 1 mob (hits j >= maxPackSize branch).
            cap[0] = 1;
            fired[0] = false;
            spawned[0] = 0;
            for (int i = 0; i < 120 && spawned[0] == 0; i++) {
                for (MobCategory cat : categories) {
                    if (spawned[0] > 0) {
                        break;
                    }
                    NaturalSpawner.spawnCategoryForPosition(
                            cat, level, chunk, SPAWN_POS,
                            (type, pos, c) -> true,
                            (mob, c) -> {
                                spawned[0]++;
                                mob.discard();
                            });
                }
            }
            boolean case1Fired = fired[0];
            boolean case1SingleOnly = spawned[0] == 1;

            // Case 2: maxPackSize = 4 -> allows > 1 mob in a pack (hits j < maxPackSize branch).
            cap[0] = 4;
            fired[0] = false;
            spawned[0] = 0;
            for (int i = 0; i < 120 && spawned[0] < 2; i++) {
                spawned[0] = 0;
                for (MobCategory cat : categories) {
                    if (spawned[0] >= 2) {
                        break;
                    }
                    spawned[0] = 0;
                    NaturalSpawner.spawnCategoryForPosition(
                            cat, level, chunk, SPAWN_POS,
                            (type, pos, c) -> true,
                            (mob, c) -> {
                                spawned[0]++;
                                mob.discard();
                            });
                }
            }
            boolean case2SpawnedMultiple = spawned[0] >= 2;

            JsonObject out = new JsonObject();
            out.addProperty("case1PackSizeEventFired", case1Fired);
            out.addProperty("case1SingleOnly", case1SingleOnly);
            out.addProperty("case2SpawnedMultiple", case2SpawnedMultiple);
            ctx.recordReturn("NaturalSpawner.spawnCategoryForPosition", out);
        } finally {
            buildPlatform(level, false);
            level.removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
        }
    }

    private static void buildPlatform(ServerLevel level, boolean place) {
        for (int dx = -12; dx <= 12; dx++) {
            for (int dz = -12; dz <= 12; dz++) {
                level.setBlock(SPAWN_POS.offset(dx, -1, dz),
                        (place ? Blocks.STONE : Blocks.AIR).defaultBlockState(), 3);
                level.setBlock(SPAWN_POS.offset(dx, 0, dz), Blocks.AIR.defaultBlockState(), 3);
                level.setBlock(SPAWN_POS.offset(dx, 1, dz), Blocks.AIR.defaultBlockState(), 3);
            }
        }
    }
}
