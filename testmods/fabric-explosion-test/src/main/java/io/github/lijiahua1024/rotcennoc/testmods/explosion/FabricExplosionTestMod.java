package io.github.lijiahua1024.rotcennoc.testmods.explosion;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Sheep;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Fabric-side test mod for the Task 23 explosion conflict group.
 * Its mixin mimics puzzles-lib's @ModifyVariable(method="explode", at=@At("STORE"), ordinal=0)
 * handler on Explosion.explode.
 */
public final class FabricExplosionTestMod implements ModInitializer {
    public static final String MOD_ID = "artynis_fabric_explosion";
    private static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);
    private static final BlockPos BASE = new BlockPos(1400, 100, 1400);
    private static final AABB BOX = new AABB(1399.0, 99.0, 1399.0, 1403.0, 104.0, 1403.0);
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

    private void runProbe(MinecraftServer server, String outProp) {
        JsonObject root = new JsonObject();
        Sheep sheep = null;
        try {
            ServerLevel level = server.overworld();
            level.getChunk(BASE.getX() >> 4, BASE.getZ() >> 4);
            sheep = EntityType.SHEEP.create(level);
            if (sheep == null) {
                throw new IllegalStateException("failed to create sheep");
            }
            sheep.setPos(BASE.getX() + 0.5, BASE.getY(), BASE.getZ() + 0.5);
            sheep.setNoAi(true);
            level.addFreshEntity(sheep);
            ExplosionProbeState.reset();
            Explosion explosion = level.explode(null, BASE.getX() + 0.5, BASE.getY(), BASE.getZ() + 0.5, 1.0F, false, Level.ExplosionInteraction.NONE);
            root.addProperty("explosion_present", explosion != null);
            root.addProperty("handler_calls", ExplosionProbeState.handlerCalls);
            root.addProperty("last_list_size", ExplosionProbeState.lastListSize);
            root.addProperty("to_blow_size", explosion != null ? explosion.getToBlow().size() : -1);
            boolean ok = explosion != null && ExplosionProbeState.handlerCalls == 1 && ExplosionProbeState.lastListSize >= 1;
            root.addProperty("ok", ok);
            write(outProp, root);
            LOGGER.info("[EXPLOSION-FABRIC] Wrote report -> {}", outPathString(outProp));
        } catch (Throwable t) {
            LOGGER.error("[EXPLOSION-FABRIC] Failed executing Fabric explosion test", t);
            writeError(outProp, t);
        } finally {
            ExplosionProbeState.reset();
            if (sheep != null) {
                sheep.discard();
            }
            if ("true".equalsIgnoreCase(System.getProperty("artynis.t23.halt", "true"))) {
                server.halt(false);
            }
        }
    }

    private static String outPathString(String outProp) {
        return outProp;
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
            // Best-effort error file write before halt.
        }
    }
}
