package io.github.lijiahua1024.rotcennoc.testmods.reach.client;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.particles.ParticleTypes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Client-side probe for the ParticleEngine conflict group. Creates a cloud particle at
 * the title screen and asserts the probe provider registered through the shadowed
 * Int2ObjectMap was consulted, proving the vanilla field type survived.
 */
public final class FabricParticleClientTest implements ClientModInitializer {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis_fabric_particle_client");

    private int titleTicks;
    private boolean finished;

    @Override
    public void onInitializeClient() {
        String outProp = System.getProperty("artynis.reach.out");
        if (outProp == null || outProp.isBlank() || !parseGroups().contains("cparticles")) {
            return;
        }
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            if (!finished) {
                tickSafely(mc, outProp);
            }
        });
    }

    private void tickSafely(Minecraft mc, String outProp) {
        try {
            tick(mc, outProp);
        } catch (Throwable t) {
            LOGGER.error("[PARTICLE-FABRIC-CLIENT] failed", t);
            writeReport(outProp, errorReport(t));
            finished = true;
            mc.stop();
        }
    }

    private void tick(Minecraft mc, String outProp) {
        if (mc.getOverlay() != null || !(mc.screen instanceof TitleScreen)) {
            return;
        }
        titleTicks++;
        if (titleTicks < 5) {
            return;
        }

        int before = ParticleProbeState.FACTORY_INVOKED.get();
        mc.particleEngine.createParticle(ParticleTypes.CLOUD, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0);
        int after = ParticleProbeState.FACTORY_INVOKED.get();

        JsonObject group = new JsonObject();
        group.addProperty("factoryInvokedBefore", before);
        group.addProperty("factoryInvokedAfter", after);
        boolean ok = after > before;
        group.addProperty("ok", ok);
        writeReport(outProp, group);
        LOGGER.info("[PARTICLE-FABRIC-CLIENT] probe done ok={}", ok);
        finished = true;
        ProbeCoordinator.titleProbeFinished(mc, "cparticles");
    }

    private static JsonObject errorReport(Throwable t) {
        JsonObject group = new JsonObject();
        group.addProperty("error", t.getClass().getName() + ": " + t.getMessage());
        group.addProperty("ok", false);
        return group;
    }

    private static void writeReport(String outProp, JsonObject group) {
        try {
            Path outPath = Path.of(outProp);
            if (outPath.getParent() != null) {
                Files.createDirectories(outPath.getParent());
            }
            JsonObject root = new JsonObject();
            if (Files.isRegularFile(outPath)) {
                try {
                    JsonObject existing = JsonParser.parseString(
                            Files.readString(outPath, StandardCharsets.UTF_8)).getAsJsonObject();
                    for (String key : existing.keySet()) {
                        root.add(key, existing.get(key));
                    }
                } catch (Throwable ignored) {
                    // unreadable partial report: overwrite below
                }
            }
            root.add("cparticles", group);
            Files.writeString(outPath,
                    new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(root),
                    StandardCharsets.UTF_8);
        } catch (Throwable t) {
            throw new RuntimeException("failed to write particle client report", t);
        }
    }

    private static Set<String> parseGroups() {
        String csv = System.getProperty("artynis.reach.groups", "all");
        Set<String> groups = new LinkedHashSet<>(Arrays.asList(csv.split(",")));
        return groups.contains("all") ? Set.of("all", "rserver", "rclient", "ccolors", "csound", "cparticles") : groups;
    }
}
