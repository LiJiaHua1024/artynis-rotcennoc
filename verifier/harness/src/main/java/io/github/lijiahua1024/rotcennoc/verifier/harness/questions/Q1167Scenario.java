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
import net.minecraftforge.event.entity.living.MobSpawnEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.eventbus.api.Event;

/**
 * Q1167: {@code net/minecraft/world/level/NaturalSpawner#m_220443_} (mobsAt).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/NaturalSpawner.java.patch#5.1}:
 * passes the candidate spawn list through {@code ForgeEventFactory.getPotentialSpawns}.
 */
public final class Q1167Scenario implements QuestionScenario {
    private static final BlockPos SPAWN_POS = new BlockPos(2000, 150, 2000);
    private static final BlockPos PLAYER_POS = new BlockPos(2030, 150, 2000);

    @Override
    public String questionId() {
        return "Q1167";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q1167Player", PLAYER_POS, GameType.SURVIVAL, ctx);
        level.addNewPlayer(player);
        buildPlatform(level, true);
        LevelChunk chunk = level.getChunkAt(SPAWN_POS);

        final boolean[] potentialFired = new boolean[]{false};
        final boolean[] cancelSpawns = new boolean[]{true};
        final int[] spawned = new int[]{0};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((MobSpawnEvent.PositionCheck event) -> {
                if (event.getLevel().getLevel() == level) {
                    event.setResult(Event.Result.ALLOW);
                }
            });
            events.on((LevelEvent.PotentialSpawns event) -> {
                if (event.getLevel().getLevel() == level) {
                    potentialFired[0] = true;
                    if (cancelSpawns[0]) {
                        event.setCanceled(true);
                    }
                }
            });

            // Case 1: cancel PotentialSpawns -> Forge prevents spawn, reverted vanilla still spawns.
            cancelSpawns[0] = true;
            potentialFired[0] = false;
            spawned[0] = 0;
            for (int i = 0; i < 60 && !potentialFired[0] && spawned[0] == 0; i++) {
                NaturalSpawner.spawnCategoryForPosition(
                        MobCategory.CREATURE, level, chunk, SPAWN_POS,
                        (type, pos, c) -> true,
                        (mob, c) -> {
                            spawned[0]++;
                            mob.discard();
                        });
            }
            boolean case1Fired = potentialFired[0];
            boolean case1Blocked = spawned[0] == 0;

            JsonObject out = new JsonObject();
            out.addProperty("potentialSpawnsFired", case1Fired);
            out.addProperty("blockedWhenCanceled", case1Blocked);
            ctx.recordReturn("NaturalSpawner.mobsAt", out);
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
