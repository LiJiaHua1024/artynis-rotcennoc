package io.github.lijiahua1024.rotcennoc.testmods.chunkmap;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.ChunkAccess;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Fabric-side test mod for the Task 23 chunkmap conflict group.
 * Its mixin mimics c2me-fabric's @Overwrite of ChunkMap.save(ChunkAccess).
 */
public final class FabricChunkMapTestMod implements ModInitializer {
    public static final String MOD_ID = "artynis_fabric_chunkmap";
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

    private static ChunkMap chunkMap(ServerLevel level) {
        Object source = level.getChunkSource();
        try {
            for (Field f : source.getClass().getDeclaredFields()) {
                if (f.getType() == ChunkMap.class) {
                    f.setAccessible(true);
                    return (ChunkMap) f.get(source);
                }
            }
        } catch (Exception e) {
            throw new IllegalStateException("Failed to read ChunkMap field", e);
        }
        throw new IllegalStateException("ChunkMap field not found");
    }

    private static Method findSave() {
        for (Method m : ChunkMap.class.getDeclaredMethods()) {
            Class<?>[] p = m.getParameterTypes();
            if (!m.isSynthetic() && !Modifier.isStatic(m.getModifiers())
                    && p.length == 1 && p[0] == ChunkAccess.class && m.getReturnType() == boolean.class) {
                m.setAccessible(true);
                return m;
            }
        }
        throw new IllegalStateException("ChunkMap.save(ChunkAccess) not found");
    }

    private void runProbe(MinecraftServer server, String outProp) {
        JsonObject root = new JsonObject();
        try {
            ServerLevel level = server.overworld();
            ChunkAccess chunk = level.getChunk(CHUNK_X, CHUNK_Z);
            ChunkMapProbeState.reset();
            Method save = findSave();
            boolean returned = (boolean) save.invoke(chunkMap(level), chunk);
            root.addProperty("overwriteCalls", ChunkMapProbeState.overwriteCalls);
            root.addProperty("chunkPresent", ChunkMapProbeState.lastChunkPresent);
            root.addProperty("returned", returned);
            boolean ok = ChunkMapProbeState.overwriteCalls == 1
                    && ChunkMapProbeState.lastChunkPresent
                    && !returned;
            root.addProperty("ok", ok);
            write(outProp, root);
            LOGGER.info("[CHUNKMAP-FABRIC] Wrote report -> {}", outProp);
        } catch (Throwable t) {
            LOGGER.error("[CHUNKMAP-FABRIC] Failed executing Fabric chunkmap test", t);
            writeError(outProp, t);
        } finally {
            ChunkMapProbeState.reset();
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
