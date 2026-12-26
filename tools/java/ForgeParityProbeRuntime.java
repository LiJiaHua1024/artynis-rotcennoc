package artynis.parity;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

/**
 * Bootstrap-classloader-resident runtime probe for Task 05 Criterion 4.
 * Uses ONLY java.base APIs so it can live in the Bootstrap ClassLoader (accessible from all
 * JPMS named modules on Real Forge 47.4.32 and from KnotClassLoader on Fabric 0.20.1).
 */
public final class ForgeParityProbeRuntime {
    private static volatile String outPath = "";
    private static volatile String mode = "forge"; // "forge" | "vanilla_fabric"
    private static volatile String side = "server"; // "server" | "client"
    private static volatile boolean exitOnClientComplete = false;
    private static volatile Properties mappings = new Properties();

    private static volatile ClassLoader gameClassLoader;
    private static volatile Class<?> builtInRegistriesClass;

    private static final AtomicInteger SEQ = new AtomicInteger(0);
    private static final ConcurrentHashMap<Class<?>, Boolean> MOD_BUS_EVENT_CACHE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, AtomicInteger> ALL_EVENT_COUNTS = new ConcurrentHashMap<>();

    private static final List<EventRecord> MOD_BUS_EVENTS = Collections.synchronizedList(new ArrayList<>());
    private static final List<EventRecord> FORGE_LIFECYCLE_EVENTS = Collections.synchronizedList(new ArrayList<>());
    private static final List<String> PROBE_ERRORS = Collections.synchronizedList(new ArrayList<>());

    private static volatile Map<String, List<String>> builtinRegistriesSnapshot = null;
    private static volatile Map<String, List<String>> forgeRegistriesSnapshot = null;
    private static volatile Map<String, List<String>> serverRegistriesSnapshot = null;
    private static volatile boolean clientModLoadingCompleted = false;
    private static volatile boolean clientModLoadingHasErrors = false;
    private static volatile boolean builtInRegistriesFrozen = false;

    private static final AtomicBoolean WRITTEN = new AtomicBoolean(false);
    private static final AtomicBoolean HOOK_REGISTERED = new AtomicBoolean(false);

    private ForgeParityProbeRuntime() {}

    public static final class EventRecord {
        public final int seq;
        public final String eventClass;
        public final String detail;
        public final String thread;

        EventRecord(int seq, String eventClass, String detail, String thread) {
            this.seq = seq;
            this.eventClass = eventClass;
            this.detail = detail;
            this.thread = thread;
        }
    }

    public static void init(String out, String mapPath, String probeMode, String probeSide, boolean exitClient) {
        outPath = out == null ? "" : out;
        mode = probeMode == null ? "forge" : probeMode;
        side = probeSide == null ? "server" : probeSide;
        exitOnClientComplete = exitClient;
        Properties p = new Properties();
        if (mapPath != null && !mapPath.isBlank()) {
            try (InputStream in = Files.newInputStream(Path.of(mapPath))) {
                p.load(in);
            } catch (IOException e) {
                PROBE_ERRORS.add("Failed to load mapping properties from " + mapPath + ": " + e);
            }
        }
        mappings = p;
        if (HOOK_REGISTERED.compareAndSet(false, true)) {
            Runtime.getRuntime().addShutdownHook(new Thread(ForgeParityProbeRuntime::flushOutput, "Artynis-Parity-Dump"));
        }
    }

    public static void onEventBusPost(Object bus, Object event) {
        if (event == null) return;
        try {
            Class<?> evtClass = event.getClass();
            if (gameClassLoader == null && evtClass.getClassLoader() != null) {
                gameClassLoader = evtClass.getClassLoader();
            }
            String clsName = evtClass.getName();
            ALL_EVENT_COUNTS.computeIfAbsent(clsName, k -> new AtomicInteger()).incrementAndGet();

            boolean isModBus = isModBusEvent(evtClass);
            if (isModBus) {
                String detail = extractEventDetail(clsName, event);
                MOD_BUS_EVENTS.add(new EventRecord(
                        SEQ.incrementAndGet(),
                        clsName,
                        detail,
                        Thread.currentThread().getName()
                ));
            } else if (isForgeLifecycleEvent(clsName)) {
                String detail = extractEventDetail(clsName, event);
                FORGE_LIFECYCLE_EVENTS.add(new EventRecord(
                        SEQ.incrementAndGet(),
                        clsName,
                        detail,
                        Thread.currentThread().getName()
                ));
            }

            if ("net.minecraftforge.event.server.ServerStartedEvent".equals(clsName)) {
                try {
                    Object server = evtClass.getMethod("getServer").invoke(event);
                    captureAllSnapshots(evtClass.getClassLoader(), server);
                } catch (Throwable t) {
                    PROBE_ERRORS.add("ServerStartedEvent snapshot failed: " + t);
                }
            }
        } catch (Throwable t) {
            PROBE_ERRORS.add("onEventBusPost error: " + t);
        }
    }

    public static void onClientModLoadingComplete(Class<?> cmlClass, boolean hasErrors) {
        clientModLoadingCompleted = true;
        clientModLoadingHasErrors = hasErrors;
        if (cmlClass != null && cmlClass.getClassLoader() != null) {
            gameClassLoader = cmlClass.getClassLoader();
        }
        try {
            captureBuiltinAndForgeRegistries(gameClassLoader);
        } catch (Throwable t) {
            PROBE_ERRORS.add("onClientModLoadingComplete snapshot failed: " + t);
        }
        if (exitOnClientComplete) {
            scheduleMinecraftStop(gameClassLoader);
        }
    }

    public static void onBuiltInRegistriesFreeze(Class<?> birClass) {
        builtInRegistriesFrozen = true;
        if (birClass != null) {
            builtInRegistriesClass = birClass;
            if (birClass.getClassLoader() != null) {
                gameClassLoader = birClass.getClassLoader();
            }
        }
        if ("vanilla_fabric".equals(mode) && "client".equals(side)) {
            try {
                captureBuiltinRegistries(gameClassLoader);
            } catch (Throwable t) {
                PROBE_ERRORS.add("vanilla_fabric client freeze snapshot failed: " + t);
            }
            if (exitOnClientComplete) {
                scheduleMinecraftStop(gameClassLoader);
            }
        }
    }

    public static void onServerLoadLevelComplete(Object server) {
        if (server == null) return;
        ClassLoader cl = server.getClass().getClassLoader();
        if (cl != null) {
            gameClassLoader = cl;
        }
        if ("vanilla_fabric".equals(mode)) {
            try {
                captureBuiltinRegistries(cl);
                captureServerRegistries(cl, server);
            } catch (Throwable t) {
                PROBE_ERRORS.add("vanilla_fabric server loadLevel snapshot failed: " + t);
            }
        }
    }

    private static void scheduleMinecraftStop(ClassLoader cl) {
        try {
            String mcName = mappings.getProperty("cls.Minecraft", "net.minecraft.client.Minecraft");
            String getInstName = mappings.getProperty("m.Minecraft.getInstance", "getInstance");
            String stopName = mappings.getProperty("m.Minecraft.stop", "stop");
            Class<?> mcClass = Class.forName(mcName, false, cl);
            Object mc = mcClass.getMethod(getInstName).invoke(null);
            Method stopMethod = mcClass.getMethod(stopName);
            if (mc instanceof java.util.concurrent.Executor exec) {
                exec.execute(() -> {
                    try {
                        stopMethod.invoke(mc);
                    } catch (Throwable t) {
                        PROBE_ERRORS.add("Scheduled Minecraft.stop() failed: " + t);
                    }
                });
            } else {
                stopMethod.invoke(mc);
            }
        } catch (Throwable t) {
            PROBE_ERRORS.add("scheduleMinecraftStop failed: " + t);
        }
    }

    private static void captureAllSnapshots(ClassLoader cl, Object server) {
        captureBuiltinAndForgeRegistries(cl);
        if (server != null) {
            captureServerRegistries(cl, server);
        }
    }

    private static void captureBuiltinAndForgeRegistries(ClassLoader cl) {
        captureBuiltinRegistries(cl);
        if ("forge".equals(mode)) {
            captureForgeRegistries(cl);
        }
    }

    private static void captureBuiltinRegistries(ClassLoader cl) {
        try {
            Class<?> birCls = builtInRegistriesClass;
            if (birCls == null) {
                String birName = mappings.getProperty("cls.BuiltInRegistries", "net.minecraft.core.registries.BuiltInRegistries");
                birCls = Class.forName(birName, false, cl);
                builtInRegistriesClass = birCls;
            }
            Field regField = getAccessibleField(birCls, mappings.getProperty("f.BuiltInRegistries.REGISTRY", "REGISTRY"));
            Object rootReg = regField.get(null);
            if (rootReg == null) return;

            Class<?> regIface = Class.forName(mappings.getProperty("cls.Registry", "net.minecraft.core.Registry"), false, cl);
            Class<?> rlClass = Class.forName(mappings.getProperty("cls.ResourceLocation", "net.minecraft.resources.ResourceLocation"), false, cl);
            Method mKeySet = regIface.getMethod(mappings.getProperty("m.Registry.keySet", "keySet"));
            Method mGetByRl = regIface.getMethod(mappings.getProperty("m.Registry.getByLocation", "get"), rlClass);

            Map<String, List<String>> out = new TreeMap<>();
            Set<?> rootKeys = (Set<?>) mKeySet.invoke(rootReg);
            for (Object rl : rootKeys) {
                String regId = String.valueOf(rl);
                Object childReg = mGetByRl.invoke(rootReg, rl);
                List<String> entries = new ArrayList<>();
                if (childReg != null) {
                    Set<?> childKeys = (Set<?>) mKeySet.invoke(childReg);
                    TreeSet<String> sorted = new TreeSet<>();
                    for (Object k : childKeys) {
                        sorted.add(String.valueOf(k));
                    }
                    entries.addAll(sorted);
                }
                out.put(regId, entries);
            }
            builtinRegistriesSnapshot = out;
        } catch (Throwable t) {
            PROBE_ERRORS.add("captureBuiltinRegistries failed: " + t);
        }
    }

    private static void captureForgeRegistries(ClassLoader cl) {
        try {
            Class<?> rmCls = Class.forName("net.minecraftforge.registries.RegistryManager", false, cl);
            Object active = rmCls.getField("ACTIVE").get(null);
            Field registriesField = getAccessibleField(rmCls, "registries");
            Map<?, ?> regMap = (Map<?, ?>) registriesField.get(active);
            Map<String, List<String>> out = new TreeMap<>();
            if (regMap != null) {
                for (Map.Entry<?, ?> e : regMap.entrySet()) {
                    String regId = String.valueOf(e.getKey());
                    Object forgeReg = e.getValue();
                    TreeSet<String> sorted = new TreeSet<>();
                    if (forgeReg != null) {
                        Method mGetKeys = forgeReg.getClass().getMethod("getKeys");
                        Set<?> keys = (Set<?>) mGetKeys.invoke(forgeReg);
                        if (keys != null) {
                            for (Object k : keys) {
                                sorted.add(String.valueOf(k));
                            }
                        }
                    }
                    out.put(regId, new ArrayList<>(sorted));
                }
            }
            forgeRegistriesSnapshot = out;
        } catch (Throwable t) {
            PROBE_ERRORS.add("captureForgeRegistries failed: " + t);
        }
    }

    private static void captureServerRegistries(ClassLoader cl, Object server) {
        try {
            Class<?> srvCls = Class.forName(mappings.getProperty("cls.MinecraftServer", "net.minecraft.server.MinecraftServer"), false, cl);
            Class<?> raCls = Class.forName(mappings.getProperty("cls.RegistryAccess", "net.minecraft.core.RegistryAccess"), false, cl);
            Class<?> entryCls = Class.forName(mappings.getProperty("cls.RegistryEntry", "net.minecraft.core.RegistryAccess$RegistryEntry"), false, cl);
            Class<?> regIface = Class.forName(mappings.getProperty("cls.Registry", "net.minecraft.core.Registry"), false, cl);
            Class<?> rkCls = Class.forName(mappings.getProperty("cls.ResourceKey", "net.minecraft.resources.ResourceKey"), false, cl);

            Method mRegAccess = srvCls.getMethod(mappings.getProperty("m.MinecraftServer.registryAccess", "registryAccess"));
            Method mRegistries = raCls.getMethod(mappings.getProperty("m.RegistryAccess.registries", "registries"));
            Method mEntryKey = entryCls.getMethod(mappings.getProperty("m.RegistryEntry.key", "key"));
            Method mEntryVal = entryCls.getMethod(mappings.getProperty("m.RegistryEntry.value", "value"));
            Method mRkLoc = rkCls.getMethod(mappings.getProperty("m.ResourceKey.location", "location"));
            Method mKeySet = regIface.getMethod(mappings.getProperty("m.Registry.keySet", "keySet"));

            Object ra = mRegAccess.invoke(server);
            Stream<?> stream = (Stream<?>) mRegistries.invoke(ra);
            Map<String, List<String>> out = new TreeMap<>();
            stream.forEach(entry -> {
                try {
                    Object rk = mEntryKey.invoke(entry);
                    Object reg = mEntryVal.invoke(entry);
                    String regId = String.valueOf(mRkLoc.invoke(rk));
                    TreeSet<String> sorted = new TreeSet<>();
                    Set<?> keys = (Set<?>) mKeySet.invoke(reg);
                    for (Object k : keys) {
                        sorted.add(String.valueOf(k));
                    }
                    out.put(regId, new ArrayList<>(sorted));
                } catch (Throwable t) {
                    PROBE_ERRORS.add("captureServerRegistries entry failed: " + t);
                }
            });
            serverRegistriesSnapshot = out;
        } catch (Throwable t) {
            PROBE_ERRORS.add("captureServerRegistries failed: " + t);
        }
    }

    private static boolean isModBusEvent(Class<?> cls) {
        return MOD_BUS_EVENT_CACHE.computeIfAbsent(cls, ForgeParityProbeRuntime::implementsModBusEvent);
    }

    private static boolean implementsModBusEvent(Class<?> cls) {
        Class<?> cur = cls;
        while (cur != null) {
            for (Class<?> iface : cur.getInterfaces()) {
                if ("net.minecraftforge.fml.event.IModBusEvent".equals(iface.getName())
                        || implementsModBusEvent(iface)) {
                    return true;
                }
            }
            cur = cur.getSuperclass();
        }
        return false;
    }

    private static boolean isForgeLifecycleEvent(String clsName) {
        return clsName.startsWith("net.minecraftforge.event.server.")
                || clsName.equals("net.minecraftforge.event.AddReloadListenerEvent")
                || clsName.equals("net.minecraftforge.event.RegisterCommandsEvent")
                || clsName.equals("net.minecraftforge.event.TagsUpdatedEvent")
                || clsName.equals("net.minecraftforge.event.OnDatapackSyncEvent")
                || clsName.startsWith("net.minecraftforge.registries.")
                || clsName.startsWith("net.minecraftforge.fml.event.");
    }

    private static String extractEventDetail(String clsName, Object event) {
        try {
            if ("net.minecraftforge.registries.RegisterEvent".equals(clsName)) {
                Object rk = event.getClass().getMethod("getRegistryKey").invoke(event);
                return resourceKeyLocation(rk);
            }
            if (clsName.startsWith("net.minecraftforge.fml.event.config.ModConfigEvent$")) {
                Object cfg = event.getClass().getMethod("getConfig").invoke(event);
                if (cfg != null) {
                    return String.valueOf(cfg.getClass().getMethod("getFileName").invoke(cfg));
                }
            }
            if ("net.minecraftforge.event.BuildCreativeModeTabContentsEvent".equals(clsName)) {
                Object rk = event.getClass().getMethod("getTabKey").invoke(event);
                return resourceKeyLocation(rk);
            }
        } catch (Throwable ignored) {
            return "";
        }
        return "";
    }

    private static String resourceKeyLocation(Object rk) throws ReflectiveOperationException {
        if (rk == null) return "";
        String locMethod = mappings.getProperty("m.ResourceKey.location", "location");
        return String.valueOf(rk.getClass().getMethod(locMethod).invoke(rk));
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

    public static void flushOutput() {
        if (outPath.isBlank() || !WRITTEN.compareAndSet(false, true)) {
            return;
        }
        try {
            // Final refresh on client (e.g. after Fabric+Forge deferred BuiltInRegistries.freeze())
            if ("client".equals(side) && gameClassLoader != null) {
                captureBuiltinAndForgeRegistries(gameClassLoader);
            } else if (builtinRegistriesSnapshot == null && gameClassLoader != null) {
                captureBuiltinAndForgeRegistries(gameClassLoader);
            }

            Path p = Path.of(outPath);
            if (p.getParent() != null) {
                Files.createDirectories(p.getParent());
            }

            StringBuilder sb = new StringBuilder(1 << 18);
            sb.append("{\n");
            sb.append("  \"mode\": ").append(jsonStr(mode)).append(",\n");
            sb.append("  \"side\": ").append(jsonStr(side)).append(",\n");
            sb.append("  \"client_mod_loading_completed\": ").append(clientModLoadingCompleted).append(",\n");
            sb.append("  \"client_mod_loading_has_errors\": ").append(clientModLoadingHasErrors).append(",\n");
            sb.append("  \"builtin_registries_frozen\": ").append(builtInRegistriesFrozen).append(",\n");

            sb.append("  \"probe_errors\": ");
            appendStringList(sb, new ArrayList<>(PROBE_ERRORS), "  ");
            sb.append(",\n");

            sb.append("  \"mod_bus_events\": ");
            appendEventList(sb, snapshotEvents(MOD_BUS_EVENTS), "  ");
            sb.append(",\n");

            sb.append("  \"forge_lifecycle_events\": ");
            appendEventList(sb, snapshotEvents(FORGE_LIFECYCLE_EVENTS), "  ");
            sb.append(",\n");

            TreeMap<String, Integer> sortedCounts = new TreeMap<>();
            for (Map.Entry<String, AtomicInteger> e : ALL_EVENT_COUNTS.entrySet()) {
                sortedCounts.put(e.getKey(), e.getValue().get());
            }
            sb.append("  \"all_event_counts\": ");
            appendIntMap(sb, sortedCounts, "  ");
            sb.append(",\n");

            sb.append("  \"builtin_registries\": ");
            appendRegistryMap(sb, builtinRegistriesSnapshot, "  ");
            sb.append(",\n");

            sb.append("  \"forge_registries\": ");
            appendRegistryMap(sb, forgeRegistriesSnapshot, "  ");
            sb.append(",\n");

            sb.append("  \"server_registries\": ");
            appendRegistryMap(sb, serverRegistriesSnapshot, "  ");
            sb.append("\n}\n");

            Files.writeString(p, sb.toString(), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            System.err.println("[ForgeParityProbeRuntime] Failed to write output: " + t);
            t.printStackTrace(System.err);
        }
    }

    private static List<EventRecord> snapshotEvents(List<EventRecord> list) {
        synchronized (list) {
            return new ArrayList<>(list);
        }
    }

    private static void appendEventList(StringBuilder sb, List<EventRecord> events, String indent) {
        if (events.isEmpty()) {
            sb.append("[]");
            return;
        }
        sb.append("[\n");
        for (int i = 0; i < events.size(); i++) {
            EventRecord r = events.get(i);
            sb.append(indent).append("  {\"seq\": ").append(r.seq)
                    .append(", \"event_class\": ").append(jsonStr(r.eventClass))
                    .append(", \"detail\": ").append(jsonStr(r.detail))
                    .append(", \"thread\": ").append(jsonStr(r.thread)).append("}");
            if (i + 1 < events.size()) sb.append(',');
            sb.append('\n');
        }
        sb.append(indent).append(']');
    }

    private static void appendIntMap(StringBuilder sb, Map<String, Integer> map, String indent) {
        if (map.isEmpty()) {
            sb.append("{}");
            return;
        }
        sb.append("{\n");
        int idx = 0;
        for (Map.Entry<String, Integer> e : map.entrySet()) {
            sb.append(indent).append("  ").append(jsonStr(e.getKey())).append(": ").append(e.getValue());
            if (++idx < map.size()) sb.append(',');
            sb.append('\n');
        }
        sb.append(indent).append('}');
    }

    private static void appendRegistryMap(StringBuilder sb, Map<String, List<String>> map, String indent) {
        if (map == null) {
            sb.append("null");
            return;
        }
        if (map.isEmpty()) {
            sb.append("{}");
            return;
        }
        sb.append("{\n");
        int idx = 0;
        for (Map.Entry<String, List<String>> e : map.entrySet()) {
            sb.append(indent).append("  ").append(jsonStr(e.getKey())).append(": [");
            List<String> vals = e.getValue();
            for (int i = 0; i < vals.size(); i++) {
                if (i > 0) sb.append(", ");
                sb.append(jsonStr(vals.get(i)));
            }
            sb.append(']');
            if (++idx < map.size()) sb.append(',');
            sb.append('\n');
        }
        sb.append(indent).append('}');
    }

    private static void appendStringList(StringBuilder sb, List<String> vals, String indent) {
        if (vals.isEmpty()) {
            sb.append("[]");
            return;
        }
        sb.append("[\n");
        for (int i = 0; i < vals.size(); i++) {
            sb.append(indent).append("  ").append(jsonStr(vals.get(i)));
            if (i + 1 < vals.size()) sb.append(',');
            sb.append('\n');
        }
        sb.append(indent).append(']');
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
