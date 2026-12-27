package io.github.lijiahua1024.rotcennoc.testmods.d28;

import fuzs.forgeconfigapiport.api.config.v2.ForgeConfigRegistry;
import fuzs.forgeconfigapiport.api.config.v2.ModConfigEvents;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.StringRepresentable;
import net.minecraftforge.common.ForgeConfigSpec;
import net.minecraftforge.fml.config.ConfigTracker;
import net.minecraftforge.fml.config.ModConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Pure Fabric test mod (D15: depends only on Fabric API + Forge Config API Port) verifying D28:
 * registers COMMON and SERVER configs via ForgeConfigRegistry, observes ModConfigEvents.Loading,
 * exercises ModConfig.Type StringRepresentable + ConfigTracker.getConfigFileNames, and reads
 * both config values during init and after server startup.
 */
public final class FabricD28ReproMod implements ModInitializer {
    public static final String MOD_ID = "artynis_fabric_d28_repro";
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis-d28-repro");
    private static final String OUT_PATH = System.getProperty("artynis.d28.out", "");
    private static final int TARGET_TICKS = Integer.getInteger("artynis.d28.ticks", 5);

    private static final ForgeConfigSpec COMMON_SPEC;
    private static final ForgeConfigSpec.IntValue COMMON_ANSWER;
    private static final ForgeConfigSpec.ConfigValue<String> COMMON_LABEL;

    private static final ForgeConfigSpec SERVER_SPEC;
    private static final ForgeConfigSpec.IntValue SERVER_FACTOR;

    static {
        ForgeConfigSpec.Builder commonBuilder = new ForgeConfigSpec.Builder();
        commonBuilder.push("general");
        COMMON_ANSWER = commonBuilder.defineInRange("commonAnswer", 77, 1, 1000);
        COMMON_LABEL = commonBuilder.define("commonLabel", "fabric_d28_ok");
        commonBuilder.pop();
        COMMON_SPEC = commonBuilder.build();

        ForgeConfigSpec.Builder serverBuilder = new ForgeConfigSpec.Builder();
        serverBuilder.push("server");
        SERVER_FACTOR = serverBuilder.defineInRange("serverFactor", 19, 1, 1000);
        serverBuilder.pop();
        SERVER_SPEC = serverBuilder.build();
    }

    private static final List<String> loadedEvents = new CopyOnWriteArrayList<>();
    private static volatile boolean initCommonLoaded = false;
    private static volatile int initCommonAnswer = -1;
    private static volatile String initCommonLabel = "";
    private static volatile boolean typeImplementsStringRepresentable = false;
    private static volatile String typeSerializedName = "";
    private static volatile int initTrackedFileCount = -1;
    private static volatile boolean serverConfigLoaded = false;
    private static volatile int runtimeCommonAnswer = -1;
    private static volatile int runtimeServerFactor = -1;
    private static volatile int ticksObserved = 0;
    private static volatile boolean passed = false;
    private static volatile String failureReason = "";
    private static final AtomicBoolean REPORT_WRITTEN = new AtomicBoolean(false);

    @Override
    public void onInitialize() {
        LOGGER.info("[D28-REPRO] Registering Fabric configs via Forge Config API Port");

        ModConfigEvents.loading(MOD_ID).register(config -> {
            String tag = config.getType().extension() + ":" + config.getFileName();
            loadedEvents.add(tag);
            LOGGER.info("[D28-REPRO] ModConfigEvents.loading fired for {} (modId={})", tag, config.getModId());
        });

        Object commonType = ModConfig.Type.COMMON;
        if (commonType instanceof StringRepresentable sr) {
            typeImplementsStringRepresentable = true;
            typeSerializedName = sr.getSerializedName();
        }

        ModConfig commonCfg = ForgeConfigRegistry.INSTANCE.register(MOD_ID, ModConfig.Type.COMMON, COMMON_SPEC);
        ModConfig serverCfg = ForgeConfigRegistry.INSTANCE.register(MOD_ID, ModConfig.Type.SERVER, SERVER_SPEC);

        initCommonLoaded = COMMON_SPEC.isLoaded();
        if (initCommonLoaded) {
            initCommonAnswer = COMMON_ANSWER.get();
            initCommonLabel = COMMON_LABEL.get();
        }
        List<String> commonFiles = ConfigTracker.INSTANCE.getConfigFileNames(MOD_ID, ModConfig.Type.COMMON);
        initTrackedFileCount = commonFiles.size();

        LOGGER.info("[D28-REPRO] Registered common={} (loaded={}, val={}, label={}, files={}), server={}",
                commonCfg.getFileName(), initCommonLoaded, initCommonAnswer, initCommonLabel, commonFiles,
                serverCfg.getFileName());

        ServerLifecycleEvents.SERVER_STARTED.register(this::onServerStarted);
        ServerTickEvents.END_SERVER_TICK.register(this::onEndServerTick);
        Runtime.getRuntime().addShutdownHook(new Thread(FabricD28ReproMod::writeReportOnce, "D28-Repro-Report"));
    }

    private void onServerStarted(MinecraftServer server) {
        try {
            serverConfigLoaded = SERVER_SPEC.isLoaded();
            if (COMMON_SPEC.isLoaded()) {
                runtimeCommonAnswer = COMMON_ANSWER.get();
            }
            if (serverConfigLoaded) {
                runtimeServerFactor = SERVER_FACTOR.get();
            }
            LOGGER.info("[D28-REPRO] Server started: commonAnswer={}, serverLoaded={}, serverFactor={}, events={}",
                    runtimeCommonAnswer, serverConfigLoaded, runtimeServerFactor, loadedEvents);
            evaluateChecks();
        } catch (Throwable t) {
            fail("onServerStarted failed: " + t.getClass().getName() + ": " + t.getMessage());
            LOGGER.error("[D28-REPRO] onServerStarted failed", t);
            writeReportOnce();
            server.halt(false);
        }
    }

    private void onEndServerTick(MinecraftServer server) {
        if (REPORT_WRITTEN.get()) {
            return;
        }
        ticksObserved++;
        if (ticksObserved < TARGET_TICKS) {
            return;
        }
        try {
            evaluateChecks();
        } catch (Throwable t) {
            fail("Tick verification failed: " + t.getClass().getName() + ": " + t.getMessage());
            LOGGER.error("[D28-REPRO] Tick verification failed", t);
        } finally {
            writeReportOnce();
            server.halt(false);
        }
    }

    private void evaluateChecks() {
        if (!initCommonLoaded || initCommonAnswer != 77 || !"fabric_d28_ok".equals(initCommonLabel)) {
            fail("COMMON config not loaded/matched in onInitialize: loaded=" + initCommonLoaded
                    + ", answer=" + initCommonAnswer + ", label=" + initCommonLabel);
        } else if (!typeImplementsStringRepresentable || !"common".equals(typeSerializedName)) {
            fail("ModConfig.Type StringRepresentable check failed: impl=" + typeImplementsStringRepresentable
                    + ", name=" + typeSerializedName);
        } else if (initTrackedFileCount < 1) {
            fail("ConfigTracker.getConfigFileNames returned " + initTrackedFileCount + " entries");
        } else if (!serverConfigLoaded || runtimeServerFactor != 19) {
            fail("SERVER config not loaded/matched on server start: loaded=" + serverConfigLoaded
                    + ", factor=" + runtimeServerFactor);
        } else if (runtimeCommonAnswer != 77) {
            fail("COMMON config value changed at runtime: " + runtimeCommonAnswer);
        } else if (!hasEventPrefix("common:") || !hasEventPrefix("server:")) {
            fail("ModConfigEvents.loading missing expected events: " + loadedEvents);
        } else if (failureReason.isEmpty()) {
            passed = true;
        }
    }

    private static boolean hasEventPrefix(String prefix) {
        for (String e : loadedEvents) {
            if (e.startsWith(prefix)) return true;
        }
        return false;
    }

    private static void fail(String reason) {
        if (failureReason.isEmpty()) {
            failureReason = reason;
        }
    }

    private static void writeReportOnce() {
        if (OUT_PATH.isBlank() || !REPORT_WRITTEN.compareAndSet(false, true)) {
            return;
        }
        try {
            Path p = Path.of(OUT_PATH);
            if (p.getParent() != null) {
                Files.createDirectories(p.getParent());
            }
            StringBuilder eventsJson = new StringBuilder("[");
            for (int i = 0; i < loadedEvents.size(); i++) {
                if (i > 0) eventsJson.append(", ");
                eventsJson.append(jsonStr(loadedEvents.get(i)));
            }
            eventsJson.append("]");
            String json = "{\n"
                    + "  \"passed\": " + passed + ",\n"
                    + "  \"init_common_loaded\": " + initCommonLoaded + ",\n"
                    + "  \"init_common_answer\": " + initCommonAnswer + ",\n"
                    + "  \"init_common_label\": " + jsonStr(initCommonLabel) + ",\n"
                    + "  \"type_implements_string_representable\": " + typeImplementsStringRepresentable + ",\n"
                    + "  \"type_serialized_name\": " + jsonStr(typeSerializedName) + ",\n"
                    + "  \"init_tracked_file_count\": " + initTrackedFileCount + ",\n"
                    + "  \"server_config_loaded\": " + serverConfigLoaded + ",\n"
                    + "  \"runtime_common_answer\": " + runtimeCommonAnswer + ",\n"
                    + "  \"runtime_server_factor\": " + runtimeServerFactor + ",\n"
                    + "  \"loaded_events\": " + eventsJson + ",\n"
                    + "  \"ticks_observed\": " + ticksObserved + ",\n"
                    + "  \"failure_reason\": " + jsonStr(failureReason) + "\n"
                    + "}\n";
            Files.writeString(p, json, StandardCharsets.UTF_8);
            LOGGER.info("[D28-REPRO] Wrote report passed={} to {}", passed, p);
        } catch (IOException e) {
            LOGGER.error("[D28-REPRO] Failed to write report to {}", OUT_PATH, e);
        }
    }

    private static String jsonStr(String s) {
        if (s == null) return "null";
        StringBuilder sb = new StringBuilder(s.length() + 2);
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> sb.append(c);
            }
        }
        sb.append('"');
        return sb.toString();
    }
}
