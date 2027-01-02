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
    private static final BlockPos SPAWN_POS = QuestionArena.ORIGIN;
    private static final BlockPos PLAYER_POS = QuestionArena.ORIGIN.east(30);

    @Override
    public String questionId() {
        return "Q1170";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q1170Player", PLAYER_POS, GameType.SURVIVAL, ctx);
        level.addNewPlayer(player);
        level.setBlock(SPAWN_POS.below(), Blocks.STONE.defaultBlockState(), 3);
        level.setBlock(SPAWN_POS, Blocks.AIR.defaultBlockState(), 3);
        level.setBlock(SPAWN_POS.above(), Blocks.AIR.defaultBlockState(), 3);
        LevelChunk chunk = level.getChunkAt(SPAWN_POS);

        final boolean[] packSizeFired = new boolean[]{false};
        final int[] spawned = new int[]{0};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((MobSpawnEvent.PositionCheck event) -> {
                if (event.getLevel().getLevel() != level) {
                    return;
                }
                event.setResult(Event.Result.ALLOW);
            });
            events.on((LivingPackSizeEvent event) -> {
                packSizeFired[0] = true;
                event.setMaxPackSize(1);
                event.setResult(Event.Result.ALLOW);
            });

            MobCategory[] categories = new MobCategory[]{
                    MobCategory.MONSTER, MobCategory.CREATURE, MobCategory.WATER_CREATURE
            };
            for (int i = 0; i < 60 && !packSizeFired[0] && spawned[0] == 0; i++) {
                for (MobCategory cat : categories) {
                    if (packSizeFired[0] || spawned[0] > 0) {
                        break;
                    }
                    NaturalSpawner.spawnCategoryForPosition(
                            cat,
                            level,
                            chunk,
                            SPAWN_POS,
                            (type, pos, c) -> true,
                            (mob, c) -> {
                                spawned[0]++;
                                mob.discard();
                            }
                    );
                }
            }

            JsonObject out = new JsonObject();
            out.addProperty("packSizeEventFired", packSizeFired[0]);
            out.addProperty("spawnedAny", spawned[0] > 0);
            out.addProperty("exceededSinglePackCap", spawned[0] > 1);
            ctx.recordReturn("NaturalSpawner.spawnCategoryForPosition", out);
        } finally {
            level.removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
        }
    }
}
