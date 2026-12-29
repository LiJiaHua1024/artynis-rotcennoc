package io.github.lijiahua1024.rotcennoc.testmods.distticket;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ChunkLevel;
import net.minecraft.server.level.DistanceManager;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Fabric-side test mod for the Task 23 distticket conflict group.
 * Its mixin mimics lithium's experimental chunk_tickets injection on DistanceManager.addTicket:
 * @Inject(INVOKE SortedArraySet.addOrGet, shift=BEFORE, locals=CAPTURE_FAILHARD) capturing
 * (long position, Ticket ticket, CallbackInfo ci, SortedArraySet sortedArraySet, int i).
 */
public final class FabricDistticketTestMod implements ModInitializer {
    public static final String MOD_ID = "artynis_fabric_distticket";
    private static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);
    private static final int CHUNK_X = 87;
    private static final int CHUNK_Z = 87;
    private static final int PROBE_TICK = 20;

    private int ticks;
    private boolean done;

    @Override
    public void onInitialize() {
        String outProp = System.getProperty("artynis.t23.out");
        if (outProp == null || outProp.isBlank()) {
            return;
        }
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            ServerLevel level = server.overworld();
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    level.setChunkForced(CHUNK_X + dx, CHUNK_Z + dz, true);
                }
            }
            level.getChunk(CHUNK_X, CHUNK_Z);
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (done) {
                return;
            }
            ticks++;
            if (ticks < PROBE_TICK) {
                return;
            }
            done = true;
            runProbe(server, outProp);
        });
    }

    private static DistanceManager distanceManager(ServerLevel level) {
        Object source = level.getChunkSource();
        try {
            for (Field f : source.getClass().getDeclaredFields()) {
                if (f.getType() == DistanceManager.class) {
                    f.setAccessible(true);
                    return (DistanceManager) f.get(source);
                }
            }
        } catch (Exception e) {
            throw new IllegalStateException("Failed to read DistanceManager field", e);
        }
        throw new IllegalStateException("DistanceManager field not found in " + source.getClass().getName());
    }

    private void runProbe(MinecraftServer server, String outProp) {
        JsonObject root = new JsonObject();
        try {
            ServerLevel level = server.overworld();
            DistanceManager dm = distanceManager(level);
            DistticketProbeState.reset();
            ChunkPos cp = new ChunkPos(CHUNK_X, CHUNK_Z);
            dm.addRegionTicket(TicketType.FORCED, cp, 3, cp);
            int expectedTicketLevel = ChunkLevel.byStatus(FullChunkStatus.FULL) - 3;
            int expectedJ = ChunkLevel.MAX_LEVEL + 1;
            root.addProperty("calls", DistticketProbeState.calls);
            root.addProperty("setPresent", DistticketProbeState.lastSetPresent);
            root.addProperty("lastJ", DistticketProbeState.lastJ);
            root.addProperty("lastTicketLevel", DistticketProbeState.lastTicketLevel);
            root.addProperty("expectedJ", expectedJ);
            root.addProperty("expectedTicketLevel", expectedTicketLevel);
            boolean ok = DistticketProbeState.calls == 1
                    && DistticketProbeState.lastSetPresent
                    && DistticketProbeState.lastJ == expectedJ
                    && DistticketProbeState.lastTicketLevel == expectedTicketLevel;
            root.addProperty("ok", ok);
            dm.removeRegionTicket(TicketType.FORCED, cp, 3, cp);
            write(outProp, root);
            LOGGER.info("[DISTTICKET-FABRIC] Wrote report -> {}", outProp);
        } catch (Throwable t) {
            LOGGER.error("[DISTTICKET-FABRIC] Failed executing Fabric distticket test", t);
            writeError(outProp, t);
        } finally {
            DistticketProbeState.reset();
            if ("true".equalsIgnoreCase(System.getProperty("artynis.t23.halt", "true"))) {
                server.halt(false);
            }
        }
    }

    private static void write(String outProp, JsonObject root) throws Exception {
        Path outPath = Path.of(outProp);
        if (outPath.getParent() != null) {
            Files.createDirectories(outPath.getParent());
        }
        Files.writeString(outPath,
                new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(root),
                StandardCharsets.UTF_8);
    }

    private static void writeError(String outProp, Throwable t) {
        try {
            JsonObject err = new JsonObject();
            err.addProperty("error", t.getClass().getName() + ": " + t.getMessage());
            Path outPath = Path.of(outProp);
            if (outPath.getParent() != null) {
                Files.createDirectories(outPath.getParent());
            }
            Files.writeString(outPath, err.toString(), StandardCharsets.UTF_8);
        } catch (Throwable ignored) {
        }
    }
}
