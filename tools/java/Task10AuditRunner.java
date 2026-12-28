import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.spongepowered.asm.mixin.MixinEnvironment;
import org.spongepowered.asm.mixin.Mixins;
import org.spongepowered.asm.mixin.extensibility.IMixinConfig;
import org.spongepowered.asm.mixin.transformer.Config;
import org.spongepowered.asm.mixin.transformer.ext.Extensions;
import org.spongepowered.asm.mixin.transformer.ext.IExtension;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * Runs inside KnotClassLoader after Knot.init() completes all PreLaunch entrypoints.
 * Installs Task10AuditExtension onto MixinProcessor's Extensions so every individual Mixin
 * injection (including require=0 silent misses and injection count changes) is recorded, then
 * forces loading of every Mixin target class from every registered config via env.audit() +
 * Class.forName(target, false, knotCl).
 */
public final class Task10AuditRunner {

    @SuppressWarnings("unchecked")
    private static boolean installAuditExtension(MixinEnvironment env, Task10AuditExtension ext) {
        try {
            Object transformer = env.getActiveTransformer();
            if (transformer == null) return false;
            Field procField = transformer.getClass().getDeclaredField("processor");
            procField.setAccessible(true);
            Object processor = procField.get(transformer);
            if (processor == null) return false;
            Field extField = processor.getClass().getDeclaredField("extensions");
            extField.setAccessible(true);
            Extensions extensions = (Extensions) extField.get(processor);
            if (extensions == null) return false;

            extensions.add(ext);
            // Also inject into activeExtensions in case Extensions.select(env) already ran
            Field activeField = Extensions.class.getDeclaredField("activeExtensions");
            activeField.setAccessible(true);
            List<IExtension> curActive = (List<IExtension>) activeField.get(extensions);
            if (curActive != null && !curActive.contains(ext)) {
                List<IExtension> updated = new ArrayList<>(curActive);
                updated.add(ext);
                activeField.set(extensions, Collections.unmodifiableList(updated));
            }
            return true;
        } catch (Throwable t) {
            System.err.println("[Task10AuditRunner] Failed to install Task10AuditExtension: " + t);
            return false;
        }
    }

    public static void run(String outPathStr, ClassLoader knotCl) throws Exception {
        long t0 = System.currentTimeMillis();
        Task10AuditErrorHandler.clear();
        Mixins.registerErrorHandlerClass(Task10AuditErrorHandler.class.getName());

        MixinEnvironment env = MixinEnvironment.getCurrentEnvironment();
        Task10AuditExtension ext = new Task10AuditExtension();
        boolean extInstalled = installAuditExtension(env, ext);

        String auditException = null;
        try {
            env.audit();
        } catch (Throwable t) {
            auditException = t.getClass().getName() + ": " + t.getMessage();
        }

        // Collect all target classes across all Mixin configs (both pending & selected)
        Set<String> allTargets = new TreeSet<>();
        Map<String, Set<String>> targetToMods = new HashMap<>();
        List<Object> allMixinConfigs = new ArrayList<>();
        Set<Object> seenCfg = Collections.newSetFromMap(new IdentityHashMap<>());

        for (Config cfgWrapper : Mixins.getConfigs()) {
            if (seenCfg.add(cfgWrapper.getConfig())) {
                allMixinConfigs.add(cfgWrapper.getConfig());
            }
        }
        try {
            Object transformer = env.getActiveTransformer();
            if (transformer != null) {
                Field procField = transformer.getClass().getDeclaredField("processor");
                procField.setAccessible(true);
                Object processor = procField.get(transformer);
                if (processor != null) {
                    for (String fName : new String[]{"configs", "pendingConfigs"}) {
                        Field cfgsField = processor.getClass().getDeclaredField(fName);
                        cfgsField.setAccessible(true);
                        Object cfgsObj = cfgsField.get(processor);
                        if (cfgsObj instanceof Collection<?> col) {
                            for (Object c : col) {
                                if (seenCfg.add(c)) allMixinConfigs.add(c);
                            }
                        }
                    }
                }
            }
        } catch (Throwable t) {
            System.err.println("[Task10AuditRunner] Warning: failed to inspect MixinProcessor configs: " + t);
        }

        int configCount = allMixinConfigs.size();
        for (Object cfgObj : allMixinConfigs) {
            String modId = (cfgObj instanceof IMixinConfig im) ? Task10AuditErrorHandler.resolveModId(im) : String.valueOf(cfgObj);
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

        // Check if auditException was merely an optional uninstalled third-party mod class
        boolean auditExOptionalDep = isOptionalExternalDepError(auditException, null);

        int loadedOk = 0;
        List<JsonObject> loadErrors = new ArrayList<>();
        for (String targetDot : allTargets) {
            try {
                Class.forName(targetDot, false, knotCl);
                loadedOk++;
            } catch (ClassNotFoundException cnfe) {
                JsonObject le = new JsonObject();
                le.addProperty("target_class", targetDot);
                le.addProperty("kind", "ClassNotFoundException");
                le.addProperty("mods", String.join(",", targetToMods.getOrDefault(targetDot, Set.of())));
                le.addProperty("message", String.valueOf(cnfe.getMessage()));
                loadErrors.add(le);
            } catch (Throwable t) {
                Throwable root = t;
                while (root.getCause() != null && root.getCause() != root) root = root.getCause();
                String rootKind = root.getClass().getName();
                String rootMsg = String.valueOf(root.getMessage());
                boolean optionalDep = isOptionalExternalDepError(rootKind + ": " + rootMsg, targetDot);
                JsonObject le = new JsonObject();
                le.addProperty("target_class", targetDot);
                le.addProperty("kind", optionalDep ? "OptionalDepMissing" : t.getClass().getName());
                le.addProperty("root_kind", rootKind);
                le.addProperty("mods", String.join(",", targetToMods.getOrDefault(targetDot, Set.of())));
                le.addProperty("message", String.valueOf(t.getMessage()));
                le.addProperty("root_message", rootMsg);
                loadErrors.add(le);
            }
        }

        JsonObject root = new JsonObject();
        root.addProperty("elapsed_ms", System.currentTimeMillis() - t0);
        root.addProperty("side", System.getProperty("artynis.audit.side", "client"));
        root.addProperty("strict_errors", Boolean.parseBoolean(System.getProperty("artynis.audit.strictErrors", "false")));
        root.addProperty("extension_installed", extInstalled);
        root.addProperty("total_configs", configCount);
        root.addProperty("total_target_classes", allTargets.size());
        root.addProperty("post_applied_targets_count", ext.postAppliedTargets().size());
        root.addProperty("loaded_ok", loadedOk);
        root.addProperty("audit_top_exception", auditException != null ? auditException : "");
        root.addProperty("audit_top_exception_optional_dep", auditExOptionalDep);

        JsonArray failArr = new JsonArray();
        for (Task10AuditErrorHandler.Failure f : Task10AuditErrorHandler.failures()) {
            JsonObject o = new JsonObject();
            o.addProperty("phase", f.phase());
            o.addProperty("mod_id", f.modId());
            o.addProperty("config", f.configName());
            o.addProperty("mixin_class", f.mixinClass());
            o.addProperty("target_class", f.targetClass());
            o.addProperty("exception", f.exceptionClass());
            o.addProperty("message", f.message());
            o.addProperty("original_action", f.originalAction());
            failArr.add(o);
        }
        root.addProperty("mixin_failure_count", failArr.size());
        root.add("mixin_failures", failArr);

        JsonArray leArr = new JsonArray();
        int nonCnfeLoadErrors = 0;
        for (JsonObject le : loadErrors) {
            String k = le.get("kind").getAsString();
            if (!"ClassNotFoundException".equals(k) && !"OptionalDepMissing".equals(k)) nonCnfeLoadErrors++;
            leArr.add(le);
        }
        root.addProperty("non_cnfe_load_error_count", nonCnfeLoadErrors);
        root.add("load_errors", leArr);

        JsonArray injArr = new JsonArray();
        for (Task10AuditExtension.ObservedInjection oi : ext.observedInjections()) {
            JsonObject o = new JsonObject();
            o.addProperty("mod_id", oi.modId());
            o.addProperty("config", oi.config());
            o.addProperty("mixin_class", oi.mixinClass());
            o.addProperty("handler_name", oi.handlerName());
            o.addProperty("handler_desc", oi.handlerDesc());
            o.addProperty("annotation", oi.annotation());
            o.addProperty("require", oi.requireValue());
            o.addProperty("target_class", oi.targetClass());
            JsonArray dm = new JsonArray();
            for (String m : oi.declaredMethods()) dm.add(m);
            o.add("declared_methods", dm);
            o.addProperty("merged_handler_present", oi.mergedHandlerPresent());
            o.addProperty("applied_total_sites", oi.appliedTotalSites());
            JsonObject tm = new JsonObject();
            for (Map.Entry<String, Integer> e : oi.appliedTargetMethods().entrySet()) {
                tm.addProperty(e.getKey(), e.getValue());
            }
            o.add("applied_target_methods", tm);
            injArr.add(o);
        }
        root.addProperty("observed_injection_count", injArr.size());
        root.add("injections", injArr);

        Path out = Path.of(outPathStr);
        Files.createDirectories(out.getParent());
        Files.writeString(out, new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(root), StandardCharsets.UTF_8);
        System.out.printf(
                "[Task10AuditRunner] ext=%s configs=%d targets=%d postApplied=%d loadedOk=%d observedInj=%d mixinFailures=%d nonCnfeLoadErrors=%d in %dms%n",
                extInstalled, configCount, allTargets.size(), ext.postAppliedTargets().size(),
                loadedOk, injArr.size(), failArr.size(), nonCnfeLoadErrors, System.currentTimeMillis() - t0
        );
    }

    private static boolean isOptionalExternalDepError(String errText, String targetDot) {
        if (errText == null || errText.isEmpty()) return false;
        if (!errText.contains("NoClassDefFoundError") && !errText.contains("ClassNotFoundException")) {
            return false;
        }
        if (targetDot != null && (targetDot.startsWith("net.minecraft.") || targetDot.startsWith("com.mojang."))) {
            return false;
        }
        int colon = errText.lastIndexOf(": ");
        String missing = colon >= 0 ? errText.substring(colon + 2).trim() : errText;
        String norm = missing.replace('.', '/');
        if (norm.startsWith("net/minecraft/") || norm.startsWith("com/mojang/") || norm.startsWith("net/minecraftforge/")) {
            return false;
        }
        return true;
    }
}
