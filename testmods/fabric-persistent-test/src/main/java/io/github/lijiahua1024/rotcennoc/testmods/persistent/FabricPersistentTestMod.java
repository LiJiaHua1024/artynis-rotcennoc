package io.github.lijiahua1024.rotcennoc.testmods.persistent;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Sheep;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Fabric-side test mod for the Task 23 persistent_entity conflict group.
 * Its mixin mimics lithium/architectury-api injections at the EntityAccess.setLevelCallback and
 * SectionPos.asLong calls inside PersistentEntitySectionManager.addEntity; removing either
 * handler must change the recorded probe results.
 */
public final class FabricPersistentTestMod implements ModInitializer {
    public static final String MOD_ID = "artynis_fabric_persistent";
    private static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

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
            Sheep sheep = EntityType.SHEEP.create(level);
            if (sheep == null) {
                throw new IllegalStateException("failed to create sheep");
            }
            sheep.setPos(1400.5, 100.0, 1400.5);
            sheep.setNoAi(true);
            PersistentEntityProbeState.seenSetLevelCallback = false;
            PersistentEntityProbeState.seenAsLong = false;
            boolean added = level.addFreshEntity(sheep);
            root.addProperty("added", added);
            root.addProperty("set_level_callback_seen", PersistentEntityProbeState.seenSetLevelCallback);
            root.addProperty("section_pos_seen", PersistentEntityProbeState.seenAsLong);
            root.addProperty("ok", added && PersistentEntityProbeState.seenSetLevelCallback
                    && PersistentEntityProbeState.seenAsLong);
            if (!sheep.isRemoved()) {
                sheep.discard();
            }
            Path outPath = Path.of(outProp);
            if (outPath.getParent() != null) {
                Files.createDirectories(outPath.getParent());
            }
            Files.writeString(outPath,
                    new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(root),
                    StandardCharsets.UTF_8);
            LOGGER.info("[PERSISTENT-FABRIC] Wrote report -> {}", outPath);
        } catch (Throwable t) {
            LOGGER.error("[PERSISTENT-FABRIC] Failed executing Fabric persistent test", t);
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
            if ("true".equalsIgnoreCase(System.getProperty("artynis.t23.halt", "true"))) {
                server.halt(false);
            }
        }
    }
}
