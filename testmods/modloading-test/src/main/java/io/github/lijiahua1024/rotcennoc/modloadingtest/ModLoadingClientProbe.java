package io.github.lijiahua1024.rotcennoc.modloadingtest;

import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Optional;

@Mod.EventBusSubscriber(modid = ModLoadingTestMod.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class ModLoadingClientProbe {
    private static final Logger LOGGER = LoggerFactory.getLogger("rotcennoc_modloading_client_probe");
    private static boolean done = false;
    private static int titleTicks = 0;

    private ModLoadingClientProbe() {}

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || done) return;
        String outProp = System.getProperty("artynis.modloading.clientOut", "");
        if (outProp.isBlank()) return;

        Minecraft mc = Minecraft.getInstance();
        if (mc.getOverlay() != null || !(mc.screen instanceof TitleScreen)) {
            return;
        }
        titleTicks++;
        if (titleTicks < 2) return;
        done = true;

        try {
            JsonObject root = new JsonObject();
            root.addProperty("side", "client");
            root.add("common", ModLoadingProbeRecorder.runCommonProbes());

            // Client resource pack probe: read assets/rotcennoc_modloading_test/probe.txt and lang
            JsonObject res = new JsonObject();
            ResourceLocation probeResId = new ResourceLocation(ModLoadingTestMod.MOD_ID, "probe.txt");
            Optional<Resource> opt = mc.getResourceManager().getResource(probeResId);
            res.addProperty("probeResourceFound", opt.isPresent());
            if (opt.isPresent()) {
                try (InputStream is = opt.get().open()) {
                    res.addProperty("probeResourceText", new String(is.readAllBytes(), StandardCharsets.UTF_8).trim());
                }
            }
            ResourceLocation langId = new ResourceLocation(ModLoadingTestMod.MOD_ID, "lang/en_us.json");
            res.addProperty("langResourceFound", mc.getResourceManager().getResource(langId).isPresent());
            root.add("resourcePack", res);

            ModLoadingProbeRecorder.writeJson(Path.of(outProp), root);
            LOGGER.info("Wrote ModLoadingTestMod client probe record -> {}", outProp);
        } catch (Throwable t) {
            LOGGER.error("ModLoadingTestMod client probe failed", t);
        } finally {
            mc.execute(mc::stop);
        }
    }
}
