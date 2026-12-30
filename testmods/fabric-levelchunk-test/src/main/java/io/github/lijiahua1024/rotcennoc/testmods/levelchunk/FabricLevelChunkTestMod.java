package io.github.lijiahua1024.rotcennoc.testmods.levelchunk;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.ChunkAccess;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

public final class FabricLevelChunkTestMod implements ModInitializer {
    public static final String MOD_ID = "artynis_fabric_levelchunk";
    private static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);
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
            int cx = 1400 >> 4;
            int cz = 1400 >> 4;
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    level.setChunkForced(cx + dx, cz + dz, true);
                }
            }
            level.getChunk(cx, cz);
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

    private static MethodHandle findLevelGetChunkSpecial() throws Exception {
        Method target = null;
        for (Method m : Level.class.getDeclaredMethods()) {
            Class<?>[] p = m.getParameterTypes();
            if (p.length == 2 && p[0] == int.class && p[1] == int.class
                    && ChunkAccess.class.isAssignableFrom(m.getReturnType())) {
                target = m;
                break;
            }
        }
        if (target == null) {
            throw new IllegalStateException("Level.getChunk(int,int) not found");
        }
        target.setAccessible(true);
        MethodHandles.Lookup lookup = MethodHandles.privateLookupIn(Level.class, MethodHandles.lookup());
        return lookup.unreflectSpecial(target, Level.class);
    }

    private void runProbe(MinecraftServer server, String outProp) {
        JsonObject root = new JsonObject();
        try {
            ServerLevel level = server.overworld();
            LevelChunkProbeState.reset();
            MethodHandle mh = findLevelGetChunkSpecial();
            ChunkAccess chunk = (ChunkAccess) mh.invoke(level, 1400 >> 4, 1400 >> 4);
            root.addProperty("overwrite_calls", LevelChunkProbeState.overwriteCalls);
            root.addProperty("chunk_present", chunk != null);
            boolean ok = LevelChunkProbeState.overwriteCalls >= 1 && chunk != null;
            root.addProperty("ok", ok);
            write(outProp, root);
            LOGGER.info("[LEVELCHUNK-FABRIC] Wrote report -> {}", outProp);
        } catch (Throwable t) {
            LOGGER.error("[LEVELCHUNK-FABRIC] Failed executing Fabric levelchunk test", t);
            writeError(outProp, t);
        } finally {
            LevelChunkProbeState.reset();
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
