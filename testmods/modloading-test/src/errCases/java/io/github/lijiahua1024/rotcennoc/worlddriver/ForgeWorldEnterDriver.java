package io.github.lijiahua1024.rotcennoc.worlddriver;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.GenericDirtMessageScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.common.Mod;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Minimal pure-Forge world-entry driver used symmetrically on BOTH Real Forge 47.4.32
 * and Fabric+Artynis for Criterion 6 real-mod runs.
 * Inactive unless -Dartynis.forgeworld.out=<path> is set.
 */
@Mod(ForgeWorldEnterDriver.MOD_ID)
public final class ForgeWorldEnterDriver {
    public static final String MOD_ID = "artynis_forge_world_driver";
    private static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    private static final String OUT_PATH = System.getProperty("artynis.forgeworld.out", "");
    private static final int TARGET_TICKS = Integer.getInteger("artynis.forgeworld.ticks", 40);
    private static final String WORLD_NAME = System.getProperty("artynis.forgeworld.worldName", "artynis_c6_world");
    private static final int FALLBACK_SCREEN_TICKS = Integer.getInteger("artynis.forgeworld.fallbackScreenTicks", 140);

    private static volatile boolean isDedicated = false;
    private static volatile boolean serverStarted = false;
    private static volatile long initialGameTime = -1L;
    private static volatile long finalGameTime = -1L;
    private static volatile int serverTicks = 0;
    private static volatile boolean serverTargetReached = false;

    private static volatile boolean clientTitleReached = false;
    private static volatile boolean clientLaunchRequested = false;
    private static volatile boolean clientEnteredWorld = false;
    private static volatile int clientTicks = 0;
    private static volatile int clientTitleWaitTicks = 0;
    private static volatile int clientNonTitleWaitTicks = 0;
    private static volatile boolean clientDisconnectRequested = false;
    private static volatile String lastScreenClass = "<none>";
    private static volatile String failureReason = "";

    private static final AtomicBoolean REPORT_WRITTEN = new AtomicBoolean(false);

    public ForgeWorldEnterDriver() {
        if (OUT_PATH.isBlank()) {
            return;
        }
        Runtime.getRuntime().addShutdownHook(new Thread(ForgeWorldEnterDriver::writeReportOnce, "Artynis-ForgeWorld-Report"));
        MinecraftForge.EVENT_BUS.addListener(this::onServerTick);
        DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () ->
                MinecraftForge.EVENT_BUS.addListener(ClientHooks::onClientTick));
        LOGGER.info("[FORGEWORLD] Activated (targetTicks={}, worldName={}, out={})", TARGET_TICKS, WORLD_NAME, OUT_PATH);
    }

    private void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || serverTargetReached) {
            return;
        }
        try {
            MinecraftServer server = event.getServer();
            if (!serverStarted) {
                isDedicated = server.isDedicatedServer();
                initialGameTime = server.overworld().getGameTime();
                serverStarted = true;
                LOGGER.info("[FORGEWORLD] SERVER_READY dedicated={} initialGameTime={}", isDedicated, initialGameTime);
                return;
            }
            if (!isDedicated && !clientEnteredWorld) {
                return;
            }
            serverTicks++;
            if (serverTicks >= TARGET_TICKS) {
                serverTargetReached = true;
                finalGameTime = server.overworld().getGameTime();
                if (isDedicated) {
                    LOGGER.info("[FORGEWORLD] DEDICATED_DONE ticks={} gameTime={}->{}", serverTicks, initialGameTime, finalGameTime);
                    writeReportOnce();
                    server.halt(false);
                } else {
                    LOGGER.info("[FORGEWORLD] INTEGRATED_DONE ticks={} gameTime={}->{}", serverTicks, initialGameTime, finalGameTime);
                }
            }
        } catch (Throwable t) {
            fail("onServerTick: " + t.getClass().getName() + ": " + t.getMessage());
            LOGGER.error("[FORGEWORLD] onServerTick error", t);
        }
    }

    private static final class ClientHooks {
        private static void onClientTick(TickEvent.ClientTickEvent event) {
            if (event.phase != TickEvent.Phase.END) {
                return;
            }
            try {
                Minecraft mc = Minecraft.getInstance();
                Screen screen = mc.screen;
                String screenName = screen == null ? "<null>" : screen.getClass().getName();
                if (!screenName.equals(lastScreenClass)) {
                    lastScreenClass = screenName;
                    LOGGER.info("[FORGEWORLD] CLIENT_SCREEN -> {}", screenName);
                }
                if (!clientLaunchRequested) {
                    if (mc.getOverlay() == null && screen != null) {
                        if (screen instanceof TitleScreen) {
                            clientTitleReached = true;
                            clientTitleWaitTicks++;
                            if (clientTitleWaitTicks >= 2) {
                                clientLaunchRequested = true;
                                mc.execute(() -> launchFreshWorld(mc));
                            }
                        } else if (FALLBACK_SCREEN_TICKS > 0) {
                            clientNonTitleWaitTicks++;
                            if (clientNonTitleWaitTicks >= FALLBACK_SCREEN_TICKS) {
                                clientTitleReached = true;
                                clientLaunchRequested = true;
                                LOGGER.info("[FORGEWORLD] Fallback world launch from screen {}", screenName);
                                mc.execute(() -> launchFreshWorld(mc));
                            }
                        }
                    }
                    return;
                }
                if (clientDisconnectRequested) {
                    return;
                }
                if (mc.level != null && mc.player != null) {
                    if (!clientEnteredWorld) {
                        clientEnteredWorld = true;
                        LOGGER.info("[FORGEWORLD] CLIENT_ENTERED_WORLD screen={}", screenName);
                    }
                    clientTicks++;
                }
                if (!failureReason.isEmpty() || (serverTargetReached && clientEnteredWorld)) {
                    clientDisconnectRequested = true;
                    mc.execute(() -> disconnectAndStop(mc));
                }
            } catch (Throwable t) {
                fail("onClientTick: " + t.getClass().getName() + ": " + t.getMessage());
                LOGGER.error("[FORGEWORLD] onClientTick error", t);
            }
        }

        private static void launchFreshWorld(Minecraft mc) {
            try {
                LevelSettings settings = new LevelSettings(
                        WORLD_NAME,
                        GameType.SURVIVAL,
                        false,
                        Difficulty.PEACEFUL,
                        true,
                        new GameRules(),
                        WorldDataConfiguration.DEFAULT
                );
                WorldOptions options = new WorldOptions(123456789L, true, false);
                LOGGER.info("[FORGEWORLD] Creating fresh singleplayer world {}", WORLD_NAME);
                mc.createWorldOpenFlows().createFreshLevel(
                        WORLD_NAME, settings, options, WorldPresets::createNormalWorldDimensions
                );
            } catch (Throwable t) {
                fail("launchFreshWorld: " + t.getClass().getName() + ": " + t.getMessage());
                LOGGER.error("[FORGEWORLD] launchFreshWorld error", t);
                writeReportOnce();
                mc.stop();
            }
        }

        private static void disconnectAndStop(Minecraft mc) {
            try {
                if (mc.level != null) {
                    mc.level.disconnect();
                }
                mc.clearLevel(new GenericDirtMessageScreen(Component.literal("Saving world")));
                mc.setScreen(new TitleScreen());
                writeReportOnce();
                mc.stop();
            } catch (Throwable t) {
                fail("disconnectAndStop: " + t.getClass().getName() + ": " + t.getMessage());
                LOGGER.error("[FORGEWORLD] disconnectAndStop error", t);
                writeReportOnce();
                mc.stop();
            }
        }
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
            List<String> loadedModIds = new ArrayList<>();
            try {
                ModList.get().getMods().forEach(info -> loadedModIds.add(info.getModId()));
                Collections.sort(loadedModIds);
            } catch (Throwable ignored) {
                // ModList may not be ready on early shutdown
            }
            boolean passed = failureReason.isEmpty()
                    && serverStarted
                    && serverTargetReached
                    && serverTicks >= TARGET_TICKS
                    && finalGameTime >= initialGameTime + TARGET_TICKS
                    && (isDedicated || (clientTitleReached && clientEnteredWorld && clientTicks > 0));

            StringBuilder sb = new StringBuilder();
            sb.append("{\n");
            sb.append("  \"passed\": ").append(passed).append(",\n");
            sb.append("  \"is_dedicated\": ").append(isDedicated).append(",\n");
            sb.append("  \"server_started\": ").append(serverStarted).append(",\n");
            sb.append("  \"server_ticks\": ").append(serverTicks).append(",\n");
            sb.append("  \"target_ticks\": ").append(TARGET_TICKS).append(",\n");
            sb.append("  \"initial_game_time\": ").append(initialGameTime).append(",\n");
            sb.append("  \"final_game_time\": ").append(finalGameTime).append(",\n");
            sb.append("  \"client_title_reached\": ").append(clientTitleReached).append(",\n");
            sb.append("  \"client_entered_world\": ").append(clientEnteredWorld).append(",\n");
            sb.append("  \"client_ticks\": ").append(clientTicks).append(",\n");
            sb.append("  \"last_screen_class\": ").append(jsonStr(lastScreenClass)).append(",\n");
            sb.append("  \"loaded_mod_ids\": [");
            for (int i = 0; i < loadedModIds.size(); i++) {
                if (i > 0) sb.append(", ");
                sb.append(jsonStr(loadedModIds.get(i)));
            }
            sb.append("],\n");
            sb.append("  \"failure_reason\": ").append(jsonStr(failureReason)).append("\n");
            sb.append("}\n");

            Path out = Path.of(OUT_PATH);
            if (out.getParent() != null) {
                Files.createDirectories(out.getParent());
            }
            Files.writeString(out, sb.toString(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            LOGGER.error("[FORGEWORLD] Failed writing report to {}", OUT_PATH, e);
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
                default -> {
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
                }
            }
        }
        sb.append('"');
        return sb.toString();
    }
}
