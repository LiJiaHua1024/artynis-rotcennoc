package io.github.lijiahua1024.rotcennoc.errcases;

import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.fml.common.Mod;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Enumeration;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Pure Forge test mod (D15) for Task 18 Item 4:
 * Verifies ClassLoader.getResource / getResourceAsStream / getResources / resources with a
 * leading '/' (matching Forge's ModuleClassLoader behavior as relied on by Embeddium's ShaderLoader).
 */
@Mod(ForgeResourceSlashReproMod.MOD_ID)
public final class ForgeResourceSlashReproMod {
    public static final String MOD_ID = "artynis_forge_resource_slash_repro";
    private static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);
    private static final String OUT_PATH = System.getProperty("artynis.t18.resourceOut", "");
    private static final String EXPECTED_MARKER = "// artynis-slash-probe-ok";

    private static final AtomicBoolean EXECUTED = new AtomicBoolean(false);

    public ForgeResourceSlashReproMod() {
        if (OUT_PATH.isBlank()) {
            return;
        }
        MinecraftForge.EVENT_BUS.addListener(this::onServerStarted);
    }

    private void onServerStarted(ServerStartedEvent event) {
        if (!EXECUTED.compareAndSet(false, true)) return;

        ClassLoader cl = ForgeResourceSlashReproMod.class.getClassLoader();
        String relPath = "assets/" + MOD_ID + "/shaders/probe.vsh";
        String leadingSlashPath = "/" + relPath;
        String multiSlashPath = "///" + relPath;
        String missingSlashPath = "/assets/" + MOD_ID + "/shaders/does_not_exist.vsh";

        boolean getResourceLeading = false;
        boolean getResourceAsStreamLeading = false;
        boolean getResourcesLeading = false;
        boolean resourcesStreamLeading = false;
        boolean multiSlashStream = false;
        boolean dynamicSlashStream = false;
        boolean noSlashControl = false;
        boolean classGetResourceControl = false;
        boolean missingReturnsNull = false;
        String error = "";

        try {
            URL url = cl.getResource(leadingSlashPath);
            getResourceLeading = (url != null);

            getResourceAsStreamLeading = readMatchesMarker(cl.getResourceAsStream(leadingSlashPath));

            Enumeration<URL> urls = cl.getResources(leadingSlashPath);
            getResourcesLeading = (urls != null && urls.hasMoreElements());

            long streamCount = cl.resources(leadingSlashPath).count();
            resourcesStreamLeading = (streamCount >= 1);

            multiSlashStream = readMatchesMarker(cl.getResourceAsStream(multiSlashPath));

            // Dynamic path (non-constant String) mimicking ShaderLoader.getShaderSource(String)
            String dyn = new StringBuilder().append('/').append("assets/").append(MOD_ID).append("/shaders/probe.vsh").toString();
            dynamicSlashStream = readMatchesMarker(cl.getResourceAsStream(dyn));

            noSlashControl = readMatchesMarker(cl.getResourceAsStream(relPath));
            classGetResourceControl = readMatchesMarker(ForgeResourceSlashReproMod.class.getResourceAsStream(leadingSlashPath));
            missingReturnsNull = (cl.getResourceAsStream(missingSlashPath) == null);
        } catch (Throwable t) {
            error = t.getClass().getName() + ": " + t.getMessage();
            LOGGER.error("[T18-RESOURCE-SLASH] Probe threw exception", t);
        }

        boolean passed = error.isEmpty()
                && getResourceLeading
                && getResourceAsStreamLeading
                && getResourcesLeading
                && resourcesStreamLeading
                && multiSlashStream
                && dynamicSlashStream
                && noSlashControl
                && classGetResourceControl
                && missingReturnsNull;

        LOGGER.info(
                "[T18-RESOURCE-SLASH] passed={} getResource={} getResourceAsStream={} getResources={} resources={} multiSlash={} dynamic={} noSlash={} classCtrl={} missingNull={}",
                passed, getResourceLeading, getResourceAsStreamLeading, getResourcesLeading,
                resourcesStreamLeading, multiSlashStream, dynamicSlashStream, noSlashControl,
                classGetResourceControl, missingReturnsNull
        );

        String json = "{\n"
                + "  \"passed\": " + passed + ",\n"
                + "  \"error\": " + jsonStr(error) + ",\n"
                + "  \"get_resource_leading\": " + getResourceLeading + ",\n"
                + "  \"get_resource_as_stream_leading\": " + getResourceAsStreamLeading + ",\n"
                + "  \"get_resources_leading\": " + getResourcesLeading + ",\n"
                + "  \"resources_stream_leading\": " + resourcesStreamLeading + ",\n"
                + "  \"multi_slash_stream\": " + multiSlashStream + ",\n"
                + "  \"dynamic_slash_stream\": " + dynamicSlashStream + ",\n"
                + "  \"no_slash_control\": " + noSlashControl + ",\n"
                + "  \"class_get_resource_control\": " + classGetResourceControl + ",\n"
                + "  \"missing_returns_null\": " + missingReturnsNull + "\n"
                + "}\n";
        try {
            Path p = Path.of(OUT_PATH);
            if (p.getParent() != null) Files.createDirectories(p.getParent());
            Files.writeString(p, json, StandardCharsets.UTF_8);
        } catch (IOException e) {
            LOGGER.error("[T18-RESOURCE-SLASH] Failed writing report to {}", OUT_PATH, e);
        }
        event.getServer().halt(false);
    }

    private static boolean readMatchesMarker(InputStream in) throws IOException {
        if (in == null) return false;
        try (InputStream closeable = in) {
            String text = new String(closeable.readAllBytes(), StandardCharsets.UTF_8).trim();
            return EXPECTED_MARKER.equals(text);
        }
    }

    private static String jsonStr(String s) {
        if (s == null) return "null";
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r") + "\"";
    }
}
