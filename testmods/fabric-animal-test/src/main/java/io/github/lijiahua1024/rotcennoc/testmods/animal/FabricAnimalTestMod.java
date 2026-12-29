package io.github.lijiahua1024.rotcennoc.testmods.animal;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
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

    @Override
    public void onInitialize() {
        ServerLifecycleEvents.SERVER_STARTED.register(this::onServerStarted);
    }

    private void onServerStarted(MinecraftServer server) {
        String outProp = System.getProperty("artynis.t23.out");
        if (outProp == null || outProp.isBlank()) {
            return;
        }
        JsonObject root = new JsonObject();
        try {
            ServerLevel level = server.overworld();
            // Force-load the arena chunks so entity visibility reaches ENTITY_TICKING and
            // addFreshEntity / getEntitiesOfClass see the parents and the baby.
            int cx = BASE.getX() >> 4;
            int cz = BASE.getZ() >> 4;
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    level.setChunkForced(cx + dx, cz + dz, true);
                }
            }
            level.getChunk(cx, cz);
            level.getChunkSource().tick(() -> true, false);
            for (int i = 0; i < 2000; i++) {
                boolean did = level.getChunkSource().pollTask() | level.getServer().pollTask();
                if (!did) {
                    break;
                }
            }
            boolean normalBaby = runCase(level, false);
            boolean interruptBaby = runCase(level, true);
            root.addProperty("normal_baby", normalBaby);
            root.addProperty("interrupt_baby", interruptBaby);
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
