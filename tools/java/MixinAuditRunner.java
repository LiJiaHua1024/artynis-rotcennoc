import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.spongepowered.asm.mixin.MixinEnvironment;
import org.spongepowered.asm.mixin.Mixins;
import org.spongepowered.asm.mixin.extensibility.IMixinConfig;
import org.spongepowered.asm.mixin.transformer.Config;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * Runs inside KnotClassLoader after Knot.init() completes all PreLaunch entrypoints.
 * Forces every Mixin target class from every registered Mixin config to be transformed and loaded,
 * recording all Mixin prepare/apply failures and any class-loading/transform Throwables into JSON.
 */
public final class MixinAuditRunner {

    public static void run(String outPathStr, ClassLoader knotCl) throws Exception {
        long t0 = System.currentTimeMillis();
        MixinAuditErrorHandler.clear();
        Mixins.registerErrorHandlerClass(MixinAuditErrorHandler.class.getName());

        // Trigger Mixin's own audit() first (selects & prepares all configs, honors IMixinConfigPlugin)
        MixinEnvironment env = MixinEnvironment.getCurrentEnvironment();
        String auditException = null;
        try {
            env.audit();
        } catch (Throwable t) {
            auditException = t.getClass().getName() + ": " + t.getMessage();
        }

        // Collect every target class declared across all Mixin configs (both pending & selected inside MixinProcessor)
        // to guarantee 100% coverage even if env.audit() aborted early on a fatal Throwable.
        Set<String> allTargets = new TreeSet<>();
        Map<String, Set<String>> targetToMods = new HashMap<>();
        List<Object> allMixinConfigs = new ArrayList<>();

        for (Config cfgWrapper : Mixins.getConfigs()) {
            allMixinConfigs.add(cfgWrapper.getConfig());
        }
        try {
            Object transformer = env.getActiveTransformer();
            if (transformer != null) {
                Field procField = transformer.getClass().getDeclaredField("processor");
                procField.setAccessible(true);
                Object processor = procField.get(transformer);
                if (processor != null) {
                    Field cfgsField = processor.getClass().getDeclaredField("configs");
                    cfgsField.setAccessible(true);
                    Object cfgsObj = cfgsField.get(processor);
                    if (cfgsObj instanceof Collection<?> col) {
                        allMixinConfigs.addAll(col);
                    }
                }
            }
        } catch (Throwable t) {
            System.err.println("[MixinAuditRunner] Warning: failed to inspect MixinProcessor.configs: " + t);
        }

        int configCount = allMixinConfigs.size();
        for (Object cfgObj : allMixinConfigs) {
            String modId = (cfgObj instanceof IMixinConfig im) ? MixinAuditErrorHandler.resolveModId(im) : String.valueOf(cfgObj);
            boolean extracted = false;
            try {
                Method getTargets = cfgObj.getClass().getDeclaredMethod("getTargets");
                getTargets.setAccessible(true);
                Object res = getTargets.invoke(cfgObj);
                if (res instanceof Collection<?> col) {
                    for (Object o : col) {
                        if (o != null) {
                            String tgt = String.valueOf(o).replace('/', '.');
                            allTargets.add(tgt);
                            targetToMods.computeIfAbsent(tgt, k -> new LinkedHashSet<>()).add(modId);
                        }
                    }
                    extracted = true;
                }
            } catch (Throwable ignored) {}
            if (!extracted) {
                try {
                    Field f = cfgObj.getClass().getDeclaredField("mixinMapping");
                    f.setAccessible(true);
                    Object mapObj = f.get(cfgObj);
                    if (mapObj instanceof Map<?, ?> m) {
                        for (Object k : m.keySet()) {
                            String tgt = String.valueOf(k).replace('/', '.');
                            allTargets.add(tgt);
                            targetToMods.computeIfAbsent(tgt, x -> new LinkedHashSet<>()).add(modId);
                        }
                    }
                } catch (Throwable ignored2) {}
            }
        }

        int loadedOk = 0;
        List<JsonObject> loadErrors = new ArrayList<>();
        for (String targetDot : allTargets) {
            try {
                Class.forName(targetDot, false, knotCl);
                loadedOk++;
            } catch (ClassNotFoundException cnfe) {
                // Some mods target optional/cross-mod classes that are not installed
                JsonObject le = new JsonObject();
                le.addProperty("target_class", targetDot);
                le.addProperty("kind", "ClassNotFoundException");
                le.addProperty("mods", String.join(",", targetToMods.getOrDefault(targetDot, Set.of())));
                le.addProperty("message", String.valueOf(cnfe.getMessage()));
                loadErrors.add(le);
            } catch (Throwable t) {
                Throwable root = t;
                while (root.getCause() != null && root.getCause() != root) root = root.getCause();
                JsonObject le = new JsonObject();
                le.addProperty("target_class", targetDot);
                le.addProperty("kind", t.getClass().getName());
                le.addProperty("root_kind", root.getClass().getName());
                le.addProperty("mods", String.join(",", targetToMods.getOrDefault(targetDot, Set.of())));
                le.addProperty("message", String.valueOf(t.getMessage()));
                le.addProperty("root_message", String.valueOf(root.getMessage()));
                loadErrors.add(le);
            }
        }

        JsonObject root = new JsonObject();
        root.addProperty("elapsed_ms", System.currentTimeMillis() - t0);
        root.addProperty("side", System.getProperty("artynis.audit.side", "client"));
        root.addProperty("total_configs", configCount);
        root.addProperty("total_target_classes", allTargets.size());
        root.addProperty("loaded_ok", loadedOk);
        root.addProperty("audit_top_exception", auditException != null ? auditException : "");

        JsonArray failArr = new JsonArray();
        for (MixinAuditErrorHandler.Failure f : MixinAuditErrorHandler.failures()) {
            JsonObject o = new JsonObject();
            o.addProperty("phase", f.phase());
            o.addProperty("mod_id", f.modId());
            o.addProperty("config", f.configName());
            o.addProperty("mixin_class", f.mixinClass());
            o.addProperty("target_class", f.targetClass());
            o.addProperty("exception", f.exceptionClass());
            o.addProperty("message", f.message());
            failArr.add(o);
        }
        root.addProperty("mixin_failure_count", failArr.size());
        root.add("mixin_failures", failArr);

        JsonArray leArr = new JsonArray();
        int nonCnfeLoadErrors = 0;
        for (JsonObject le : loadErrors) {
            if (!"ClassNotFoundException".equals(le.get("kind").getAsString())) nonCnfeLoadErrors++;
            leArr.add(le);
        }
        root.addProperty("non_cnfe_load_error_count", nonCnfeLoadErrors);
        root.add("load_errors", leArr);

        Path out = Path.of(outPathStr);
        Files.createDirectories(out.getParent());
        Files.writeString(out, new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(root), StandardCharsets.UTF_8);
        System.out.printf("[MixinAuditRunner] configs=%d targets=%d loadedOk=%d mixinFailures=%d nonCnfeLoadErrors=%d in %dms%n",
                configCount, allTargets.size(), loadedOk, failArr.size(), nonCnfeLoadErrors, System.currentTimeMillis() - t0);
    }
}
