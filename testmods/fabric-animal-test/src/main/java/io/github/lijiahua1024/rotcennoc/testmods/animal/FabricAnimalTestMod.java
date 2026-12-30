package io.github.lijiahua1024.rotcennoc.testmods.animal;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.animal.Sheep;
import net.minecraft.world.phys.AABB;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Fabric-side test mod for the Task 23 animal conflict group.
 * Its mixin mimics puzzles-lib's @ModifyVariable(method="spawnChildFromBreeding", at=@At("STORE"))
 * handler on Animal.spawnChildFromBreeding; removing it must change the recorded probe results.
 */
public final class FabricAnimalTestMod implements ModInitializer {
    public static final String MOD_ID = "artynis_fabric_animal";
    private static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);
    private static final BlockPos BASE = new BlockPos(1400, 100, 1400);
    private static final AABB BOX = new AABB(1399.0, 99.0, 1399.0, 1403.0, 104.0, 1403.0);
    private static final int PROBE_TICK = 20;

    private int ticks;
    private boolean done;
    private static int lastParentAge;
    private static int lastAllCount;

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
        try {
            ServerLevel level = server.overworld();
            level.getChunk(BASE.getX() >> 4, BASE.getZ() >> 4);
            root.addProperty("entity_ticking", level.isPositionEntityTicking(BASE));
            boolean normalBaby = runCase(level, false);
            int normalAge = lastParentAge;
            int normalAll = lastAllCount;
            boolean interruptBaby = runCase(level, true);
            int interruptAge = lastParentAge;
            int interruptAll = lastAllCount;
            root.addProperty("normal_baby", normalBaby);
            root.addProperty("normal_parent_age", normalAge);
            root.addProperty("normal_all_count", normalAll);
            root.addProperty("interrupt_baby", interruptBaby);
            root.addProperty("interrupt_parent_age", interruptAge);
            root.addProperty("interrupt_all_count", interruptAll);
            root.addProperty("ok", normalBaby && !interruptBaby);

            Path outPath = Path.of(outProp);
            if (outPath.getParent() != null) {
                Files.createDirectories(outPath.getParent());
            }
            Files.writeString(outPath,
                    new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(root),
                    StandardCharsets.UTF_8);
            LOGGER.info("[ANIMAL-FABRIC] Wrote report -> {}", outPath);
        } catch (Throwable t) {
            LOGGER.error("[ANIMAL-FABRIC] Failed executing Fabric animal test", t);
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
        } finally {
            AnimalProbeState.interrupt = false;
            if ("true".equalsIgnoreCase(System.getProperty("artynis.t23.halt", "true"))) {
                server.halt(false);
            }
        }
    }

    private static boolean runCase(ServerLevel level, boolean interrupt) {
        AnimalProbeState.interrupt = interrupt;
        Sheep parent = EntityType.SHEEP.create(level);
        Sheep partner = EntityType.SHEEP.create(level);
        if (parent == null || partner == null) {
            throw new IllegalStateException("failed to create sheep");
        }
        parent.setPos(BASE.getX() + 0.5, BASE.getY(), BASE.getZ() + 0.5);
        partner.setPos(BASE.getX() + 1.5, BASE.getY(), BASE.getZ() + 0.5);
        parent.setNoAi(true);
        partner.setNoAi(true);
        parent.setInLove(null);
        partner.setInLove(null);
        level.addFreshEntity(parent);
        level.addFreshEntity(partner);
        try {
            parent.spawnChildFromBreeding(level, partner);
            lastParentAge = parent.getAge();
            lastAllCount = level.getEntities((Entity) null, BOX, e -> true).size();
            return !level.getEntitiesOfClass(Sheep.class, BOX, e -> e != parent && e != partner).isEmpty();
        } finally {
            for (Entity e : level.getEntitiesOfClass(Sheep.class, BOX, e -> e != parent && e != partner)) {
                e.discard();
            }
            for (ExperienceOrb orb : level.getEntitiesOfClass(ExperienceOrb.class, BOX)) {
                orb.discard();
            }
            parent.discard();
            partner.discard();
        }
    }
}
