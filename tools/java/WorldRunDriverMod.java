package io.github.lijiahua1024.rotcennoc.worldrun;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.api.ModInitializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

/**
 * Criterion 3 test driver mod (runs identically on Vanilla Fabric and Fabric+Forge).
 * Uses runtime Intermediary mappings bundled in /worldrun_mappings.properties generated from
 * official Mojang + Intermediary mappings (zero hardcoded obfuscated IDs).
 */
public final class WorldRunDriverMod implements ModInitializer, ClientModInitializer {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis-worldrun-driver");

    private static final String MODE = System.getProperty("artynis.worldrun.mode", "create");
    private static final int TARGET_TICKS = Integer.getInteger("artynis.worldrun.ticks", 1200);
    private static final String WORLD_NAME = System.getProperty("artynis.worldrun.worldName", "artynis_test_world");
    private static final long MIN_INITIAL_GAME_TIME = Long.getLong("artynis.worldrun.minInitialGameTime", 0L);
    private static final int DISMISS_NON_TITLE_AFTER_TICKS = Integer.getInteger("artynis.worldrun.dismissNonTitleAfterTicks", 0);
    private static final String OUT_PATH = System.getProperty("artynis.worldrun.out", "");

    private static volatile Properties MAPPINGS;

    // Shared server/client state (volatile because IntegratedServer runs on a separate thread)
    private static volatile boolean isDedicatedServer = false;
    private static volatile boolean serverStarted = false;
    private static volatile long initialGameTime = -1L;
    private static volatile long finalGameTime = -1L;
    private static volatile int serverTicksCounted = 0;
    private static volatile boolean serverTargetReached = false;
    private static volatile boolean dedicatedSaveResult = false;

    private static volatile boolean clientTitleReached = false;
    private static volatile boolean clientLaunchRequested = false;
    private static volatile boolean clientEnteredWorld = false;
    private static volatile int clientTicksInWorld = 0;
    private static volatile int clientTitleWaitTicks = 0;
    private static volatile int clientNonTitleWaitTicks = 0;
    private static volatile String lastScreenClass = "<none>";
    private static volatile boolean clientDisconnectRequested = false;
    private static volatile boolean levelDatExists = false;
    private static volatile long levelDatBytes = -1L;
    private static volatile String failureReason = "";

    private static final AtomicBoolean REPORT_WRITTEN = new AtomicBoolean(false);

    // Cached reflective handles (server/common)
    private static Method mServerIsDedicated;
    private static Method mServerSaveEverything;
    private static Method mServerHalt;
    private static Method mServerOverworld;
    private static Method mServerGetServerDirectory;
    private static Method mLevelGetGameTime;

    // Cached reflective handles (client)
    private static Class<?> cTitleScreen;
    private static Class<?> cScreen;
    private static Class<?> cGenericDirtMessageScreen;
    private static Class<?> cWorldOpenFlows;
    private static Class<?> cLevelSettings;
    private static Class<?> cWorldOptions;
    private static Class<?> cWorldPresets;
    private static Class<?> cWorldDataConfiguration;
    private static Class<?> cGameType;
    private static Class<?> cDifficulty;
    private static Class<?> cGameRules;
    private static Class<?> cClientLevel;
    private static Class<?> cComponent;
    private static Class<?> cRegistryAccess;

    private static Method mMcGetOverlay;
    private static Method mMcCreateWorldOpenFlows;
    private static Method mMcClearLevelScreen;
    private static Method mMcSetScreen;
    private static Method mMcStop;
    private static Method mMcIsPaused;
    private static Field fMcScreen;
    private static Field fMcLevel;
    private static Field fMcPlayer;
    private static Field fMcGameDirectory;

    private static Method mFlowsCreateFreshLevel;
    private static Method mFlowsLoadLevel;
    private static Method mWorldPresetsCreateNormal;
    private static Method mClientLevelDisconnect;
    private static Method mComponentLiteral;

    @Override
    public void onInitialize() {
        loadMappings();
        initServerReflection();
        registerFabricEvent(
                "net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents",
                "SERVER_STARTED",
                "net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents$ServerStarted",
                this::onServerStarted
        );
        registerFabricEvent(
                "net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents",
                "END_SERVER_TICK",
                "net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents$EndTick",
                this::onEndServerTick
        );
        Runtime.getRuntime().addShutdownHook(new Thread(WorldRunDriverMod::writeReportOnce, "Artynis-WorldRun-Report"));
        LOGGER.info("[WORLDRUN] Initialized common driver (mode={}, targetTicks={}, worldName={}, minInitialGameTime={})",
                MODE, TARGET_TICKS, WORLD_NAME, MIN_INITIAL_GAME_TIME);
    }

    @Override
    public void onInitializeClient() {
        loadMappings();
        initClientReflection();
        registerFabricEvent(
                "net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents",
                "END_CLIENT_TICK",
                "net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents$EndTick",
                this::onEndClientTick
        );
        LOGGER.info("[WORLDRUN] Initialized client driver (mode={}, targetTicks={}, worldName={})",
                MODE, TARGET_TICKS, WORLD_NAME);
    }

    private void onServerStarted(Object server) {
        try {
            isDedicatedServer = (Boolean) mServerIsDedicated.invoke(server);
            initialGameTime = getOverworldGameTime(server);
            serverStarted = true;
            LOGGER.info("[WORLDRUN] SERVER_STARTED dedicated={} initialGameTime={} minRequired={}",
                    isDedicatedServer, initialGameTime, MIN_INITIAL_GAME_TIME);
            if (initialGameTime < MIN_INITIAL_GAME_TIME) {
                fail("Initial overworld gameTime " + initialGameTime + " < expected minimum " + MIN_INITIAL_GAME_TIME
                        + " (world did not resume saved state)");
                if (isDedicatedServer) {
                    writeReportOnce();
                    mServerHalt.invoke(server, false);
                }
            }
        } catch (Throwable t) {
            fail("onServerStarted failed: " + unwrapMessage(t));
            LOGGER.error("[WORLDRUN] onServerStarted failed", t);
        }
    }

    private void onEndServerTick(Object server) {
        if (!serverStarted || serverTargetReached) {
            return;
        }
        if (!isDedicatedServer && !clientEnteredWorld) {
            return;
        }
        try {
            serverTicksCounted++;
            if (serverTicksCounted == 1 || serverTicksCounted % 300 == 0 || serverTicksCounted == TARGET_TICKS) {
                long gt = getOverworldGameTime(server);
                LOGGER.info("[WORLDRUN] SERVER_TICK progress={}/{} gameTime={} clientTicks={}",
                        serverTicksCounted, TARGET_TICKS, gt, clientTicksInWorld);
            }
            if (serverTicksCounted >= TARGET_TICKS) {
                serverTargetReached = true;
                finalGameTime = getOverworldGameTime(server);
                if (isDedicatedServer) {
                    dedicatedSaveResult = (Boolean) mServerSaveEverything.invoke(server, false, true, true);
                    File srvDir = (File) mServerGetServerDirectory.invoke(server);
                    Path levelDat = srvDir.toPath().resolve(WORLD_NAME).resolve("level.dat");
                    if (!Files.isRegularFile(levelDat)) {
                        levelDat = Path.of(WORLD_NAME, "level.dat").toAbsolutePath();
                    }
                    levelDatExists = Files.isRegularFile(levelDat);
                    levelDatBytes = levelDatExists ? Files.size(levelDat) : -1L;
                    LOGGER.info("[WORLDRUN] SERVER_SAVED ticks={} initialGameTime={} finalGameTime={} saveOk={} levelDatExists={} levelDatBytes={}",
                            serverTicksCounted, initialGameTime, finalGameTime, dedicatedSaveResult, levelDatExists, levelDatBytes);
                    writeReportOnce();
                    mServerHalt.invoke(server, false);
                } else {
                    LOGGER.info("[WORLDRUN] INTEGRATED_SERVER_TARGET_REACHED ticks={} initialGameTime={} finalGameTime={}; signaling client disconnect",
                            serverTicksCounted, initialGameTime, finalGameTime);
                }
            }
        } catch (Throwable t) {
            fail("onEndServerTick failed: " + unwrapMessage(t));
            LOGGER.error("[WORLDRUN] onEndServerTick failed", t);
        }
    }

    private void onEndClientTick(Object mc) {
        try {
            Object screen = fMcScreen.get(mc);
            String screenName = screen == null ? "<null>" : screen.getClass().getName();
            if (!screenName.equals(lastScreenClass)) {
                lastScreenClass = screenName;
                LOGGER.info("[WORLDRUN] CLIENT_SCREEN -> {}", screenName);
            }

            if (!clientLaunchRequested) {
                Object overlay = mMcGetOverlay.invoke(mc);
                if (overlay == null && screen != null && cTitleScreen.isInstance(screen)) {
                    clientTitleReached = true;
                    clientTitleWaitTicks++;
                    if (clientTitleWaitTicks >= 2) {
                        clientLaunchRequested = true;
                        final Object titleScreen = screen;
                        LOGGER.info("[WORLDRUN] CLIENT_TITLE_READY mode={} worldName={}", MODE, WORLD_NAME);
                        ((Executor) mc).execute(() -> launchClientWorld(mc, titleScreen));
                    }
                } else if (DISMISS_NON_TITLE_AFTER_TICKS > 0 && overlay == null && screen != null && "create".equals(MODE)) {
                    clientNonTitleWaitTicks++;
                    if (clientNonTitleWaitTicks >= DISMISS_NON_TITLE_AFTER_TICKS) {
                        clientTitleReached = true;
                        clientLaunchRequested = true;
                        final Object curScreen = screen;
                        LOGGER.info("[WORLDRUN] CLIENT_FALLBACK_SCREEN_READY screen={} afterTicks={} worldName={}",
                                screenName, clientNonTitleWaitTicks, WORLD_NAME);
                        ((Executor) mc).execute(() -> launchClientWorld(mc, curScreen));
                    }
                }
                return;
            }

            if (clientDisconnectRequested) {
                return;
            }

            Object level = fMcLevel.get(mc);
            Object player = fMcPlayer.get(mc);
            if (level != null && player != null) {
                if (!clientEnteredWorld) {
                    clientEnteredWorld = true;
                    LOGGER.info("[WORLDRUN] CLIENT_ENTERED_WORLD mode={} worldName={} screen={} paused={}",
                            MODE, WORLD_NAME, screenName, mMcIsPaused.invoke(mc));
                }
                clientTicksInWorld++;
            }

            if (!failureReason.isEmpty()) {
                clientDisconnectRequested = true;
                ((Executor) mc).execute(() -> disconnectAndStopClient(mc));
                return;
            }

            if (serverTargetReached && clientEnteredWorld) {
                clientDisconnectRequested = true;
                ((Executor) mc).execute(() -> disconnectAndStopClient(mc));
            }
        } catch (Throwable t) {
            fail("onEndClientTick failed: " + unwrapMessage(t));
            LOGGER.error("[WORLDRUN] onEndClientTick failed", t);
        }
    }

    private void launchClientWorld(Object mc, Object titleScreen) {
        try {
            Object flows = mMcCreateWorldOpenFlows.invoke(mc);
            if ("create".equals(MODE)) {
                Object survival = getStaticField(cGameType, map("f.GameType.SURVIVAL"));
                Object peaceful = getStaticField(cDifficulty, map("f.Difficulty.PEACEFUL"));
                Object gameRules = cGameRules.getConstructor().newInstance();
                Object dataConfig = getStaticField(cWorldDataConfiguration, map("f.WorldDataConfiguration.DEFAULT"));

                Constructor<?> lsCtor = cLevelSettings.getConstructor(
                        String.class, cGameType, boolean.class, cDifficulty, boolean.class, cGameRules, cWorldDataConfiguration
                );
                Object levelSettings = lsCtor.newInstance(
                        WORLD_NAME, survival, false, peaceful, true, gameRules, dataConfig
                );

                Constructor<?> woCtor = cWorldOptions.getConstructor(long.class, boolean.class, boolean.class);
                Object worldOptions = woCtor.newInstance(123456789L, true, false);

                Function<Object, Object> dimsFn = regAccess -> {
                    try {
                        return mWorldPresetsCreateNormal.invoke(null, regAccess);
                    } catch (Throwable t) {
                        throw new RuntimeException("WorldPresets.createNormalWorldDimensions failed", t);
                    }
                };
                LOGGER.info("[WORLDRUN] Invoking WorldOpenFlows.createFreshLevel({})", WORLD_NAME);
                mFlowsCreateFreshLevel.invoke(flows, WORLD_NAME, levelSettings, worldOptions, dimsFn);
            } else if ("reenter".equals(MODE)) {
                LOGGER.info("[WORLDRUN] Invoking WorldOpenFlows.loadLevel({})", WORLD_NAME);
                mFlowsLoadLevel.invoke(flows, titleScreen, WORLD_NAME);
            } else {
                throw new IllegalArgumentException("Unknown artynis.worldrun.mode: " + MODE);
            }
        } catch (Throwable t) {
            fail("launchClientWorld failed: " + unwrapMessage(t));
            LOGGER.error("[WORLDRUN] launchClientWorld failed", t);
            writeReportOnce();
            try {
                mMcStop.invoke(mc);
            } catch (Throwable ignored) {
                LOGGER.error("[WORLDRUN] Failed to stop Minecraft after launch error", ignored);
            }
        }
    }

    private void disconnectAndStopClient(Object mc) {
        try {
            Object level = fMcLevel.get(mc);
            if (level != null) {
                mClientLevelDisconnect.invoke(level);
            }
            Object msg = mComponentLiteral.invoke(null, "Saving world");
            Object savingScreen = cGenericDirtMessageScreen.getConstructor(cComponent).newInstance(msg);
            mMcClearLevelScreen.invoke(mc, savingScreen);
            Object title = cTitleScreen.getConstructor().newInstance();
            mMcSetScreen.invoke(mc, title);

            File gameDir = (File) fMcGameDirectory.get(mc);
            Path levelDat = gameDir.toPath().resolve("saves").resolve(WORLD_NAME).resolve("level.dat");
            levelDatExists = Files.isRegularFile(levelDat);
            levelDatBytes = levelDatExists ? Files.size(levelDat) : -1L;
            LOGGER.info("[WORLDRUN] CLIENT_SAVED_AND_DISCONNECTED serverTicks={} clientTicks={} initialGameTime={} finalGameTime={} levelDatExists={} levelDatBytes={}",
                    serverTicksCounted, clientTicksInWorld, initialGameTime, finalGameTime, levelDatExists, levelDatBytes);
            writeReportOnce();
            mMcStop.invoke(mc);
        } catch (Throwable t) {
            fail("disconnectAndStopClient failed: " + unwrapMessage(t));
            LOGGER.error("[WORLDRUN] disconnectAndStopClient failed", t);
            writeReportOnce();
            try {
                mMcStop.invoke(mc);
            } catch (Throwable ignored) {
                LOGGER.error("[WORLDRUN] Failed to stop Minecraft after disconnect error", ignored);
            }
        }
    }

    private static long getOverworldGameTime(Object server) throws ReflectiveOperationException {
        Object overworld = mServerOverworld.invoke(server);
        return (Long) mLevelGetGameTime.invoke(overworld);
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
            boolean passed = failureReason.isEmpty()
                    && serverStarted
                    && serverTargetReached
                    && serverTicksCounted >= TARGET_TICKS
                    && initialGameTime >= MIN_INITIAL_GAME_TIME
                    && finalGameTime >= initialGameTime + TARGET_TICKS
                    && levelDatExists
                    && levelDatBytes > 0
                    && (isDedicatedServer || (clientTitleReached && clientEnteredWorld && clientTicksInWorld > 0));

            StringBuilder sb = new StringBuilder();
            sb.append("{\n");
            sb.append("  \"passed\": ").append(passed).append(",\n");
            sb.append("  \"mode\": ").append(jsonStr(MODE)).append(",\n");
            sb.append("  \"world_name\": ").append(jsonStr(WORLD_NAME)).append(",\n");
            sb.append("  \"target_ticks\": ").append(TARGET_TICKS).append(",\n");
            sb.append("  \"min_initial_game_time\": ").append(MIN_INITIAL_GAME_TIME).append(",\n");
            sb.append("  \"is_dedicated_server\": ").append(isDedicatedServer).append(",\n");
            sb.append("  \"server_started\": ").append(serverStarted).append(",\n");
            sb.append("  \"server_ticks_counted\": ").append(serverTicksCounted).append(",\n");
            sb.append("  \"server_target_reached\": ").append(serverTargetReached).append(",\n");
            sb.append("  \"initial_game_time\": ").append(initialGameTime).append(",\n");
            sb.append("  \"final_game_time\": ").append(finalGameTime).append(",\n");
            sb.append("  \"dedicated_save_result\": ").append(dedicatedSaveResult).append(",\n");
            sb.append("  \"client_title_reached\": ").append(clientTitleReached).append(",\n");
            sb.append("  \"client_entered_world\": ").append(clientEnteredWorld).append(",\n");
            sb.append("  \"client_ticks_in_world\": ").append(clientTicksInWorld).append(",\n");
            sb.append("  \"last_screen_class\": ").append(jsonStr(lastScreenClass)).append(",\n");
            sb.append("  \"level_dat_exists\": ").append(levelDatExists).append(",\n");
            sb.append("  \"level_dat_bytes\": ").append(levelDatBytes).append(",\n");
            sb.append("  \"failure_reason\": ").append(jsonStr(failureReason)).append("\n");
            sb.append("}\n");
            Files.writeString(p, sb.toString(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            LOGGER.error("[WORLDRUN] Failed to write report to {}", OUT_PATH, e);
        }
    }

    private static void registerFabricEvent(
            String holderClassName,
            String eventFieldName,
            String listenerInterfaceName,
            java.util.function.Consumer<Object> callback
    ) {
        try {
            ClassLoader cl = WorldRunDriverMod.class.getClassLoader();
            Class<?> holder = Class.forName(holderClassName, true, cl);
            Object eventObj = holder.getField(eventFieldName).get(null);
            Class<?> listenerIface = Class.forName(listenerInterfaceName, true, cl);
            Object proxy = Proxy.newProxyInstance(
                    cl,
                    new Class<?>[]{listenerIface},
                    (p, method, args) -> {
                        String name = method.getName();
                        if ("toString".equals(name)) return "ArtynisWorldRunListener(" + eventFieldName + ")";
                        if ("hashCode".equals(name)) return System.identityHashCode(p);
                        if ("equals".equals(name)) return p == args[0];
                        callback.accept(args != null && args.length > 0 ? args[0] : null);
                        return null;
                    }
            );
            Class<?> eventApiClass = Class.forName("net.fabricmc.fabric.api.event.Event", true, cl);
            Method register = eventApiClass.getMethod("register", Object.class);
            register.invoke(eventObj, proxy);
        } catch (Throwable t) {
            throw new RuntimeException("Failed to register Fabric event " + holderClassName + "." + eventFieldName, t);
        }
    }

    private static synchronized void loadMappings() {
        if (MAPPINGS != null) return;
        Properties props = new Properties();
        try (InputStream in = WorldRunDriverMod.class.getResourceAsStream("/worldrun_mappings.properties")) {
            if (in == null) {
                throw new IllegalStateException("Missing /worldrun_mappings.properties in driver jar");
            }
            props.load(in);
        } catch (IOException e) {
            throw new RuntimeException("Failed to load /worldrun_mappings.properties", e);
        }
        MAPPINGS = props;
    }

    private static void initServerReflection() {
        try {
            Class<?> cServer = loadMappedClass("cls.MinecraftServer");
            Class<?> cLevel = loadMappedClass("cls.Level");
            mServerIsDedicated = cServer.getMethod(map("m.MinecraftServer.isDedicatedServer"));
            mServerSaveEverything = cServer.getMethod(
                    map("m.MinecraftServer.saveEverything"), boolean.class, boolean.class, boolean.class
            );
            mServerHalt = cServer.getMethod(map("m.MinecraftServer.halt"), boolean.class);
            mServerOverworld = cServer.getMethod(map("m.MinecraftServer.overworld"));
            mServerGetServerDirectory = cServer.getMethod(map("m.MinecraftServer.getServerDirectory"));
            mLevelGetGameTime = cLevel.getMethod(map("m.Level.getGameTime"));
        } catch (Throwable t) {
            throw new RuntimeException("Failed to resolve server reflection handles", t);
        }
    }

    private static void initClientReflection() {
        try {
            Class<?> cMc = loadMappedClass("cls.Minecraft");
            cTitleScreen = loadMappedClass("cls.TitleScreen");
            cScreen = loadMappedClass("cls.Screen");
            cGenericDirtMessageScreen = loadMappedClass("cls.GenericDirtMessageScreen");
            cWorldOpenFlows = loadMappedClass("cls.WorldOpenFlows");
            cLevelSettings = loadMappedClass("cls.LevelSettings");
            cWorldOptions = loadMappedClass("cls.WorldOptions");
            cWorldPresets = loadMappedClass("cls.WorldPresets");
            cWorldDataConfiguration = loadMappedClass("cls.WorldDataConfiguration");
            cGameType = loadMappedClass("cls.GameType");
            cDifficulty = loadMappedClass("cls.Difficulty");
            cGameRules = loadMappedClass("cls.GameRules");
            cClientLevel = loadMappedClass("cls.ClientLevel");
            cComponent = loadMappedClass("cls.Component");
            cRegistryAccess = loadMappedClass("cls.RegistryAccess");

            mMcGetOverlay = getAccessibleMethod(cMc, map("m.Minecraft.getOverlay"));
            mMcCreateWorldOpenFlows = getAccessibleMethod(cMc, map("m.Minecraft.createWorldOpenFlows"));
            mMcClearLevelScreen = getAccessibleMethod(cMc, map("m.Minecraft.clearLevelScreen"), cScreen);
            mMcSetScreen = getAccessibleMethod(cMc, map("m.Minecraft.setScreen"), cScreen);
            mMcStop = getAccessibleMethod(cMc, map("m.Minecraft.stop"));
            mMcIsPaused = getAccessibleMethod(cMc, map("m.Minecraft.isPaused"));

            fMcScreen = getAccessibleField(cMc, map("f.Minecraft.screen"));
            fMcLevel = getAccessibleField(cMc, map("f.Minecraft.level"));
            fMcPlayer = getAccessibleField(cMc, map("f.Minecraft.player"));
            fMcGameDirectory = getAccessibleField(cMc, map("f.Minecraft.gameDirectory"));

            mFlowsCreateFreshLevel = getAccessibleMethod(
                    cWorldOpenFlows,
                    map("m.WorldOpenFlows.createFreshLevel"),
                    String.class, cLevelSettings, cWorldOptions, Function.class
            );
            mFlowsLoadLevel = getAccessibleMethod(
                    cWorldOpenFlows,
                    map("m.WorldOpenFlows.loadLevel"),
                    cScreen, String.class
            );
            mWorldPresetsCreateNormal = getAccessibleMethod(
                    cWorldPresets,
                    map("m.WorldPresets.createNormalWorldDimensions"),
                    cRegistryAccess
            );
            mClientLevelDisconnect = getAccessibleMethod(cClientLevel, map("m.ClientLevel.disconnect"));
            mComponentLiteral = getAccessibleMethod(cComponent, map("m.Component.literal"), String.class);
        } catch (Throwable t) {
            throw new RuntimeException("Failed to resolve client reflection handles", t);
        }
    }

    private static Class<?> loadMappedClass(String key) throws ClassNotFoundException {
        return Class.forName(map(key), false, WorldRunDriverMod.class.getClassLoader());
    }

    private static String map(String key) {
        String val = MAPPINGS.getProperty(key);
        if (val == null || val.isBlank()) {
            throw new IllegalStateException("Missing mapping property: " + key);
        }
        return val;
    }

    private static Method getAccessibleMethod(Class<?> cls, String name, Class<?>... params) throws NoSuchMethodException {
        try {
            return cls.getMethod(name, params);
        } catch (NoSuchMethodException ignored) {
            Class<?> cur = cls;
            while (cur != null) {
                try {
                    Method m = cur.getDeclaredMethod(name, params);
                    m.setAccessible(true);
                    return m;
                } catch (NoSuchMethodException ignored2) {
                    cur = cur.getSuperclass();
                }
            }
            throw new NoSuchMethodException(cls.getName() + "#" + name);
        }
    }

    private static Field getAccessibleField(Class<?> cls, String name) throws NoSuchFieldException {
        try {
            return cls.getField(name);
        } catch (NoSuchFieldException ignored) {
            Field f = cls.getDeclaredField(name);
            f.setAccessible(true);
            return f;
        }
    }

    private static Object getStaticField(Class<?> cls, String name) throws ReflectiveOperationException {
        return getAccessibleField(cls, name).get(null);
    }

    private static String unwrapMessage(Throwable t) {
        Throwable cur = t;
        while (cur instanceof InvocationTargetException ite && ite.getCause() != null) {
            cur = ite.getCause();
        }
        return cur.getClass().getName() + ": " + cur.getMessage();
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
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        sb.append('"');
        return sb.toString();
    }
}
