package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.DistanceManager;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;

/**
 * Q0555: {@code net/minecraft/server/level/DistanceManager#addRegionTicket(TicketType, ChunkPos, int, Object)}.
 *
 * <p>Covers {@code DistanceManager.java.patch#4.1}: delegating the 4-arg overload to the
 * Forge-added 5-arg {@code addRegionTicket(..., boolean forceTicks)} with {@code false}.
 */
public final class Q0555Scenario implements QuestionScenario {
    private static final ChunkPos POS_DEFAULT = new ChunkPos(125, 125);
    private static final ChunkPos POS_FORCED = new ChunkPos(126, 126);

    @Override
    public String questionId() {
        return "Q0555";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        final boolean[] fiveArgCalled = new boolean[]{false};
        final boolean[] lastForceTicks = new boolean[]{true};
        final int[] lastRadius = new int[]{-1};

        DistanceManager dm = new DistanceManager(Runnable::run, Runnable::run) {
            @Override
            protected boolean isChunkToRemove(long chunkPos) {
                return false;
            }

            @Override
            protected ChunkHolder getChunk(long chunkPos) {
                return null;
            }

            @Override
            protected ChunkHolder updateChunkScheduling(long chunkPos, int newLevel, ChunkHolder holder, int oldLevel) {
                return holder;
            }

            @Override
            public <T> void addRegionTicket(TicketType<T> type, ChunkPos pos, int distance, T value, boolean forceTicks) {
                fiveArgCalled[0] = true;
                lastForceTicks[0] = forceTicks;
                lastRadius[0] = distance;
                super.addRegionTicket(type, pos, distance, value, forceTicks);
            }
        };

        dm.addRegionTicket(TicketType.FORCED, POS_DEFAULT, 2, POS_DEFAULT);
        JsonObject defOut = new JsonObject();
        defOut.addProperty("case", "four_arg_delegates");
        defOut.addProperty("fiveArgCalled", fiveArgCalled[0]);
        defOut.addProperty("lastForceTicks", lastForceTicks[0]);
        defOut.addProperty("lastRadius", lastRadius[0]);
        defOut.addProperty("shouldForceTicks", dm.shouldForceTicks(POS_DEFAULT.toLong()));
        ctx.recordReturn("DistanceManager.addRegionTicket", defOut);
        dm.removeRegionTicket(TicketType.FORCED, POS_DEFAULT, 2, POS_DEFAULT, false);

        fiveArgCalled[0] = false;
        dm.addRegionTicket(TicketType.FORCED, POS_FORCED, 2, POS_FORCED, true);
        boolean forcedBefore = dm.shouldForceTicks(POS_FORCED.toLong());
        dm.removeRegionTicket(TicketType.FORCED, POS_FORCED, 2, POS_FORCED, true);
        boolean forcedAfter = dm.shouldForceTicks(POS_FORCED.toLong());
        JsonObject forcedOut = new JsonObject();
        forcedOut.addProperty("case", "five_arg_force_ticks");
        forcedOut.addProperty("fiveArgCalled", fiveArgCalled[0]);
        forcedOut.addProperty("lastForceTicks", lastForceTicks[0]);
        forcedOut.addProperty("forcedBefore", forcedBefore);
        forcedOut.addProperty("forcedAfter", forcedAfter);
        ctx.recordReturn("DistanceManager.addRegionTicket", forcedOut);
    }
}
