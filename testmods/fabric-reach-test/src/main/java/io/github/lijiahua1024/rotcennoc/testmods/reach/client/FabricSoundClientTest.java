package io.github.lijiahua1024.rotcennoc.testmods.reach.client;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.resources.sounds.AbstractSoundInstance;
import net.minecraft.client.resources.sounds.Sound;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.client.sounds.WeighedSoundEvents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.util.valueproviders.ConstantFloat;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Client-side probe for the SoundEngine#play conflict method. Plays a streaming sound
 * instance at the title screen and asserts the fabric-sound-api-style redirect fired,
 * proving the vanilla getStream invocation anchor survives in the method body.
 */
public final class FabricSoundClientTest implements ClientModInitializer {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis_fabric_sound_client");

    private int titleTicks;
    private boolean finished;

    @Override
    public void onInitializeClient() {
        String outProp = System.getProperty("artynis.reach.out");
        if (outProp == null || outProp.isBlank() || !parseGroups().contains("csound")) {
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
            LOGGER.error("[SOUND-FABRIC-CLIENT] failed", t);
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

        int before = SoundProbeState.STREAM_REDIRECT_INVOKED.get();
        SoundManager sm = mc.getSoundManager();
        ProbeStreamingSound sound = new ProbeStreamingSound();
        sm.play(sound);
        int after = SoundProbeState.STREAM_REDIRECT_INVOKED.get();
        sm.stop(sound);

        JsonObject group = new JsonObject();
        group.addProperty("streamRedirectBefore", before);
        group.addProperty("streamRedirectAfter", after);
        boolean ok = after > before;
        group.addProperty("ok", ok);
        writeReport(outProp, group);
        LOGGER.info("[SOUND-FABRIC-CLIENT] probe done ok={}", ok);
        finished = true;
        ProbeCoordinator.titleProbeFinished(mc, "csound");
    }

    private static final class ProbeStreamingSound extends AbstractSoundInstance {
        ProbeStreamingSound() {
            super(new ResourceLocation("artynis_fabric_reach", "stream_probe"),
                    SoundSource.MASTER, RandomSource.create(1L));
            this.volume = 1.0f;
            this.pitch = 1.0f;
            this.relative = true;
            this.attenuation = SoundInstance.Attenuation.NONE;
        }

        @Override
        public WeighedSoundEvents resolve(SoundManager manager) {
            this.sound = new Sound("minecraft:dig/stone1", ConstantFloat.of(1.0f), ConstantFloat.of(1.0f),
                    1, Sound.Type.FILE, true, false, 16);
            return new WeighedSoundEvents(this.getLocation(), null);
        }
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
            root.add("csound", group);
            Files.writeString(outPath,
                    new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(root),
                    StandardCharsets.UTF_8);
        } catch (Throwable t) {
            throw new RuntimeException("failed to write sound client report", t);
        }
    }

    private static Set<String> parseGroups() {
        String csv = System.getProperty("artynis.reach.groups", "all");
        Set<String> groups = new LinkedHashSet<>(Arrays.asList(csv.split(",")));
        return groups.contains("all") ? Set.of("all", "rserver", "rclient", "ccolors", "csound") : groups;
    }
}
