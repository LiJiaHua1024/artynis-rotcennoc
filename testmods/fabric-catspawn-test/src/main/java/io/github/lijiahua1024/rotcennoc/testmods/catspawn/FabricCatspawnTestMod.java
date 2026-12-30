package io.github.lijiahua1024.rotcennoc.testmods.catspawn;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.animal.Cat;
import net.minecraft.world.entity.npc.CatSpawner;
import net.minecraft.world.phys.AABB;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Fabric-side test mod for the Task 23 catspawn conflict group.
 * Its mixin mimics architectury's CatSpawner injection:
 * @Inject(INVOKE Cat.finalizeSpawn, cancellable=true, locals=CAPTURE_FAILHARD) capturing Cat entity.
 */
public final class FabricCatspawnTestMod implements ModInitializer {
    public static final String MOD_ID = "artynis_fabric_catspawn";
    private static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);
    private static final BlockPos BASE = new BlockPos(1400, 100, 1400);
    private static final AABB BOX = new AABB(1395.0, 95.0, 1395.0, 1405.0, 110.0, 1405.0);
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
            int cx = BASE.getX() >> 4;
            int cz = BASE.getZ() >> 4;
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

    private static Method findSpawnCat() {
        for (Method m : CatSpawner.class.getDeclaredMethods()) {
            Class<?>[] p = m.getParameterTypes();
            if (p.length == 2 && p[0] == BlockPos.class && p[1] == ServerLevel.class && m.getReturnType() == int.class) {
                m.setAccessible(true);
                return m;
            }
        }
        throw new IllegalStateException("spawnCat method not found on CatSpawner");
    }

    private void runProbe(MinecraftServer server, String outProp) {
        JsonObject root = new JsonObject();
        ServerLevel level = server.overworld();
        try {
            level.getChunk(BASE.getX() >> 4, BASE.getZ() >> 4);
            clearCats(level);
            CatSpawner spawner = new CatSpawner();
            Method spawnCat = findSpawnCat();

            // Case 1: observe only
            CatspawnProbeState.reset();
            CatspawnProbeState.cancel = false;
            int ret1 = (int) spawnCat.invoke(spawner, BASE, level);
            JsonObject c1 = describe(ret1, level.getEntitiesOfClass(Cat.class, BOX));
            root.add("case_observe", c1);
            clearCats(level);

            // Case 2: mimic cancels spawn
            CatspawnProbeState.reset();
            CatspawnProbeState.cancel = true;
            int ret2 = (int) spawnCat.invoke(spawner, BASE, level);
            JsonObject c2 = describe(ret2, level.getEntitiesOfClass(Cat.class, BOX));
            root.add("case_cancel", c2);
            clearCats(level);

            boolean ok = c1.get("hits").getAsInt() == 1
                    && c1.get("entityPresent").getAsBoolean()
                    && c1.get("posX").getAsInt() == 1400
                    && c1.get("posY").getAsInt() == 100
                    && c1.get("posZ").getAsInt() == 1400
                    && c1.get("returned").getAsInt() == 1
                    && c1.get("catsAdded").getAsInt() == 1
                    && c1.get("catX").getAsInt() == 1400
                    && c1.get("catY").getAsInt() == 100
                    && c1.get("catZ").getAsInt() == 1400
                    && c2.get("hits").getAsInt() == 1
                    && c2.get("entityPresent").getAsBoolean()
                    && c2.get("returned").getAsInt() == 0
                    && c2.get("catsAdded").getAsInt() == 0;
            root.addProperty("ok", ok);
            write(outProp, root);
            LOGGER.info("[CATSPAWN-FABRIC] Wrote report -> {}", outProp);
        } catch (Throwable t) {
            LOGGER.error("[CATSPAWN-FABRIC] Failed executing Fabric catspawn test", t);
            writeError(outProp, t);
        } finally {
            clearCats(level);
            CatspawnProbeState.reset();
            if ("true".equalsIgnoreCase(System.getProperty("artynis.t23.halt", "true"))) {
                server.halt(false);
            }
        }
    }

    private static JsonObject describe(int returned, List<Cat> cats) {
        JsonObject obj = new JsonObject();
        obj.addProperty("hits", CatspawnProbeState.hits);
        obj.addProperty("entityPresent", CatspawnProbeState.lastEntityPresent);
        obj.addProperty("posX", CatspawnProbeState.lastPos == null ? -1 : CatspawnProbeState.lastPos.getX());
        obj.addProperty("posY", CatspawnProbeState.lastPos == null ? -1 : CatspawnProbeState.lastPos.getY());
        obj.addProperty("posZ", CatspawnProbeState.lastPos == null ? -1 : CatspawnProbeState.lastPos.getZ());
        obj.addProperty("returned", returned);
        obj.addProperty("catsAdded", cats.size());
        if (!cats.isEmpty()) {
            Cat cat = cats.get(0);
            BlockPos cp = cat.blockPosition();
            obj.addProperty("catX", cp.getX());
            obj.addProperty("catY", cp.getY());
            obj.addProperty("catZ", cp.getZ());
            obj.addProperty("catAlive", cat.isAlive());
        } else {
            obj.addProperty("catX", -1);
            obj.addProperty("catY", -1);
            obj.addProperty("catZ", -1);
            obj.addProperty("catAlive", false);
        }
        return obj;
    }

    private static void clearCats(ServerLevel level) {
        for (Cat cat : level.getEntitiesOfClass(Cat.class, BOX)) {
            cat.discard();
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
