package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.end.EndDragonFight;
import net.minecraft.world.level.levelgen.feature.SpikeFeature;

import java.util.List;

/**
 * Q1343: {@code net/minecraft/world/level/dimension/end/EndDragonFight#resetSpikeCrystals}
 * (patch hunk {@code #1.1}).
 *
 * <p>Hunk {@code EndDragonFight.java.patch#1.1} adds {@code addPlayer(ServerPlayer)} and
 * {@code removePlayer(ServerPlayer)} immediately after {@code resetSpikeCrystals()}.
 */
public final class Q1343Scenario implements QuestionScenario {
    private static final BlockPos BEAM_TARGET = new BlockPos(0, 64, 0);

    @Override
    public String questionId() {
        return "Q1343";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerLevel endLevel = server.getLevel(Level.END);
        if (endLevel == null) {
            JsonObject missing = new JsonObject();
            missing.addProperty("endMissing", true);
            ctx.recordReturn("EndDragonFight.resetSpikeCrystals", missing);
            return;
        }
        EndDragonFight fight = new EndDragonFight(endLevel, endLevel.getSeed(), EndDragonFight.Data.DEFAULT);
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, endLevel, "Q1343Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx, true);

        List<SpikeFeature.EndSpike> spikes = SpikeFeature.getSpikesForLevel(endLevel);
        EndCrystal crystal = null;
        int spikeCx = 0;
        int spikeCz = 0;
        boolean forcedChunk = false;
        try {
            if (!spikes.isEmpty()) {
                SpikeFeature.EndSpike spike = spikes.get(0);
                BlockPos spikePos = new BlockPos(spike.getCenterX(), spike.getHeight() + 1, spike.getCenterZ());
                spikeCx = spikePos.getX() >> 4;
                spikeCz = spikePos.getZ() >> 4;
                endLevel.setChunkForced(spikeCx, spikeCz, true);
                forcedChunk = true;
                QuestionArena.ensureArenaLoaded(endLevel, List.of(spikePos));

                crystal = new EndCrystal(endLevel, spike.getCenterX() + 0.5, spike.getHeight() + 1, spike.getCenterZ() + 0.5);
                crystal.setBeamTarget(BEAM_TARGET);
                endLevel.addFreshEntity(crystal);
            }

            // Cover resetSpikeCrystals (outer spike loop + inner EndCrystal loop).
            fight.resetSpikeCrystals();
            JsonObject resetOut = new JsonObject();
            resetOut.addProperty("case", "reset_spike_crystals");
            resetOut.addProperty("hadSpike", !spikes.isEmpty());
            resetOut.addProperty("beamCleared", crystal != null && crystal.getBeamTarget() == null);
            ctx.recordReturn("EndDragonFight.resetSpikeCrystals", resetOut);

            // Cover Forge-added addPlayer / removePlayer (emits boss bar packets via RecordingPacketListener).
            invokeAddPlayer(ctx, fight, player);
            invokeRemovePlayer(ctx, fight, player);
        } finally {
            try {
                fight.removePlayer(player);
            } catch (RuntimeException | LinkageError ignored) {
                // Already removed or absent under reverted hunk.
            }
            if (crystal != null) {
                crystal.discard();
            }
            if (forcedChunk) {
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        endLevel.setChunkForced(spikeCx + dx, spikeCz + dz, false);
                    }
                }
            }
        }
    }

    private static void invokeAddPlayer(ScenarioContext ctx, EndDragonFight fight, ServerPlayer player) {
        JsonObject out = new JsonObject();
        out.addProperty("case", "add_player");
        try {
            fight.addPlayer(player);
            out.addProperty("threw", false);
        } catch (RuntimeException | LinkageError e) {
            out.addProperty("threw", true);
            out.addProperty("error", e.getClass().getName());
        }
        ctx.recordReturn("EndDragonFight.addPlayer", out);
    }

    private static void invokeRemovePlayer(ScenarioContext ctx, EndDragonFight fight, ServerPlayer player) {
        JsonObject out = new JsonObject();
        out.addProperty("case", "remove_player");
        try {
            fight.removePlayer(player);
            out.addProperty("threw", false);
        } catch (RuntimeException | LinkageError e) {
            out.addProperty("threw", true);
            out.addProperty("error", e.getClass().getName());
        }
        ctx.recordReturn("EndDragonFight.removePlayer", out);
    }
}
