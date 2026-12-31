package io.github.lijiahua1024.rotcennoc.kernel.compat;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.kernel.cache.CacheStamp;
import io.github.lijiahua1024.rotcennoc.kernel.adapt.MixinAutoAdapter;
import net.fabricmc.loader.impl.launch.FabricLauncherBase;
import org.spongepowered.asm.mixin.extensibility.IMixinConfig;
import io.github.lijiahua1024.rotcennoc.kernel.adapt.VanillaFallbackManager;
import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatAdapter;
import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatClassTransformer;
import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatContext;
import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatHooks;
import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatModView;
import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatTransformContext;
import io.github.lijiahua1024.rotcennoc.kernel.mod.ForgeModDiscoverer;
import io.github.lijiahua1024.rotcennoc.kernel.patch.SafeClassWriter;
import io.github.lijiahua1024.rotcennoc.kernel.remap.SrgToIntermediaryMapper;
import net.fabricmc.api.EnvType;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.impl.launch.FabricLauncher;
import net.fabricmc.loader.impl.launch.FabricLauncherBase;
import net.minecraftforge.forgespi.language.IModInfo;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.commons.Remapper;
import org.objectweb.asm.tree.ClassNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Mixins;
import org.spongepowered.asm.mixin.transformer.Config;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Runtime lifecycle manager for the D30 per-mod compatibility layer ({@code compat/} directories
 * and standalone {@code .jar} adapters sharing the exact same loading path).
 *
 * <p>Execution order during startup:
 * <ol>
 *   <li>Discover all compat packs ({@link CompatPackLoader#discoverAll}).</li>
 *   <li>Evaluate environment + mod ID + version-range targets; skip mismatches with WARN logs and
 *       never add inactive packs to the classpath.</li>
 *   <li>Phase 1 (pre-AutoAdapt): add active code/mixin packs to classpath, invoke
 *       {@link CompatAdapter#register(CompatContext)}, apply {@code keep_vanilla},
 *       {@code skip_injection}, {@code rename}, and stash {@code retarget_injection}.</li>
 *   <li>Phase 2 (post-AutoAdapt): commit stashed {@code retarget_injection} and run code
 *       {@link CompatClassTransformer}s on currently resolvable classes.</li>
 *   <li>Phase 3 (post-Forge-remap): retry any deferred rules/transformers targeting external Forge
 *       mod classes that entered {@code KnotClassLoader} in Step 7.</li>
 *   <li>Phase 4 (PreLaunch): register conditional Mixin configs of active packs and invoke
 *       {@link CompatAdapter#onPreLaunch(CompatContext)}.</li>
 * </ol>
 */
public final class CompatManager {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis-compat");

    public enum PackStatus {
        ACTIVE,
        SKIPPED_DISABLED,
        SKIPPED_ENV,
        SKIPPED_MOD_NOT_INSTALLED,
        SKIPPED_VERSION_MISMATCH,
        SKIPPED_INVALID_VERSION_RANGE,
        SKIPPED_DUPLICATE_ID
    }

    public record PackDecision(
            String adapterId,
            String version,
            String sourceLabel,
            boolean directory,
            PackStatus status,
            String reason
    ) {}

    public record PendingKeepVanilla(String adapterId, CompatDescriptor.KeepVanillaRule rule) {}
    public record PendingSkip(String adapterId, CompatDescriptor.SkipInjectionRule rule) {}
    public record PendingRetarget(String adapterId, CompatDescriptor.RetargetInjectionRule rule) {}
    public record PendingRename(String adapterId, CompatDescriptor.RenameRule rule, List<String> remainingScope) {}
    public record RegisteredTransformer(
            String adapterId,
            Set<String> targetInternals,
            CompatClassTransformer transformer,
            Set<String> appliedInternals
    ) {}

    private record ActiveAdapterInstance(
            String adapterId,
            CompatAdapter adapter,
            CompatContext context
    ) {}

    public record MixinRegistration(String adapterId, String configPath, Path sourcePath) {
        public MixinRegistration(String adapterId, String configPath) {
            this(adapterId, configPath, null);
        }
    }

    private final boolean enabled;
    private final String currentEnv;
    private final CompatModView modView;
    private final Map<String, byte[]> vanillaBytesByInter;
    private final Map<String, byte[]> patchedClassesByDot;
    private final SafeClassWriter.ClassByteSource byteSource;
    private final SrgToIntermediaryMapper mapper;
    private final Remapper baseRemapper;
    private final CompatRuleEngine ruleEngine;

    private final List<PackDecision> decisions = new ArrayList<>();
    private final List<CompatPackLoader.LoadError> loadErrors = new ArrayList<>();
    private final List<ActiveAdapterInstance> activeAdapters = new ArrayList<>();
    private final List<MixinRegistration> registeredMixins = new ArrayList<>();
    private final List<RegisteredTransformer> registeredTransformers = new ArrayList<>();
    private final List<PendingKeepVanilla> extraKeepVanillas = new ArrayList<>();
    private final List<PendingSkip> deferredSkips = new ArrayList<>();
    private final List<PendingRetarget> deferredRetargets = new ArrayList<>();
    private final List<PendingRename> deferredRenames = new ArrayList<>();
    private final List<CompatRuleEngine.RuleActionRecord> transformerRecords = new ArrayList<>();

    private boolean inAdapterRegister = false;
    private boolean postForgeRemapCompleted = false;
    private boolean mixinsRegistered = false;
    private java.util.function.Consumer<Path> classpathAdder;
    private ClassLoader runtimeClassLoader;
    private boolean inPreLaunch = false;
    private boolean preLaunchCompleted = false;
    private final Set<String> addedSpongeMixinConfigs = new LinkedHashSet<>();
    private final Set<MixinRegistration> handledMixinRegistrations = new LinkedHashSet<>();

    private CompatManager(
            boolean enabled,
            String currentEnv,
            CompatModView modView,
            Map<String, byte[]> vanillaBytesByInter,
            Map<String, byte[]> patchedClassesByDot,
            SafeClassWriter.ClassByteSource byteSource,
            VanillaFallbackManager fallbackManager,
            SrgToIntermediaryMapper mapper
    ) {
        this.enabled = enabled;
        this.currentEnv = currentEnv;
        this.modView = modView;
        this.vanillaBytesByInter = vanillaBytesByInter;
        this.patchedClassesByDot = patchedClassesByDot;
        this.byteSource = byteSource;
        this.mapper = mapper;
        this.baseRemapper = mapper != null ? mapper.createRemapper() : null;
        this.ruleEngine = new CompatRuleEngine(patchedClassesByDot, byteSource, fallbackManager, mapper);
        if (enabled && fallbackManager != null) {
            fallbackManager.addPostAutoAdaptMixinReplayer(this::replayPostAutoAdaptOnMixin);
        }
    }

    private byte[] replayPostAutoAdaptOnMixin(String mixinInternal, byte[] mixinBytes) {
        if (!enabled || mixinInternal == null || mixinBytes == null) {
            return mixinBytes;
        }
        byte[] cur = ruleEngine.replayCommittedRetargets(mixinInternal, mixinBytes);
        for (RegisteredTransformer rt : registeredTransformers) {
            if (!rt.appliedInternals().contains(mixinInternal)) continue;
            ClassNode cn = new ClassNode();
            new ClassReader(cur).accept(cn, 0);
            if (rt.transformer().transform(mixinInternal, cn, createTransformContext(rt.adapterId()))) {
                ClassWriter cw = rt.transformer().requiresComputeFrames()
                    ? new SafeClassWriter(ClassWriter.COMPUTE_FRAMES, byteSource)
                    : new ClassWriter(ClassWriter.COMPUTE_MAXS);
                cn.accept(cw);
                cur = cw.toByteArray();
            }
        }
        return cur;
    }

    /**
     * Production runtime entry invoked from {@code ArtynisPatchInstaller} right before
     * {@code MixinAutoAdapter.adaptRegisteredConfigs}.
     */
    public static CompatManager initializeAndApplyPreAutoAdapt(
            Path gameDir,
            FabricLauncher launcher,
            ForgeModDiscoverer.DiscoveryResult forgeDiscovery,
            SrgToIntermediaryMapper mapper,
            Map<String, byte[]> vanillaBytesByInter,
            Map<String, byte[]> patchedClassesByDot,
            VanillaFallbackManager fallbackManager,
            SafeClassWriter.ClassByteSource byteSource,
            Set<String> modifiedInternals
    ) {
        String env = launcher.getEnvironmentType() == EnvType.CLIENT ? "client" : "server";
        CompatModView modView = buildRuntimeModView(forgeDiscovery);
        boolean enabled = CompatConfig.isEnabled();
        CompatManager mgr = new CompatManager(
                enabled, env, modView, vanillaBytesByInter, patchedClassesByDot,
                byteSource, fallbackManager, mapper
        );
        CompatPackLoader.DiscoveryOutcome discovered = CompatPackLoader.discoverAll(
                gameDir, CompatConfig.extraCompatPaths(), launcher.getTargetClassLoader()
        );
        mgr.loadErrors.addAll(discovered.errors());

        if (!enabled) {
            for (CompatPackLoader.DiscoveredPack p : discovered.packs()) {
                mgr.decisions.add(new PackDecision(
                        p.descriptor().id(), p.descriptor().version(), p.sourceLabel(),
                        p.directory(), PackStatus.SKIPPED_DISABLED, "disabled via -Dartynis.compat.enabled=false"
                ));
            }
            LOGGER.info("[ArtynisCompat] Compatibility layer disabled via -Dartynis.compat.enabled=false ({} pack(s) discovered)",
                    discovered.packs().size());
            return mgr;
        }

        mgr.ruleEngine.indexRegisteredRefmaps(launcher.getTargetClassLoader());
        mgr.activateAndRunPhase1(
                discovered.packs(),
                launcher::addToClassPath,
                launcher.getTargetClassLoader(),
                modifiedInternals
        );
        return mgr;
    }

    /**
     * Testable factory allowing JUnit tests to exercise full discovery, version matching, rules,
     * and code SPI without a live FabricLauncher.
     */
    public static CompatManager createForTest(
            String env,
            CompatModView modView,
            Map<String, byte[]> vanillaBytesByInter,
            Map<String, byte[]> patchedClassesByDot,
            SafeClassWriter.ClassByteSource byteSource,
            VanillaFallbackManager fallbackManager,
            SrgToIntermediaryMapper mapper,
            boolean enabled
    ) {
        return new CompatManager(
                enabled, env, modView, vanillaBytesByInter, patchedClassesByDot,
                byteSource, fallbackManager, mapper
        );
    }

    public CompatRuleEngine ruleEngine() {
        return ruleEngine;
    }

    public List<PackDecision> decisions() {
        return Collections.unmodifiableList(decisions);
    }

    public List<MixinRegistration> registeredMixins() {
        return Collections.unmodifiableList(registeredMixins);
    }

    public List<CompatRuleEngine.RuleActionRecord> allActionRecords() {
        List<CompatRuleEngine.RuleActionRecord> out = new ArrayList<>(ruleEngine.records());
        out.addAll(transformerRecords);
        return Collections.unmodifiableList(out);
    }

    public void activateAndRunPhase1(
            List<CompatPackLoader.DiscoveredPack> packs,
            java.util.function.Consumer<Path> addToClasspath,
            ClassLoader classLoader,
            Set<String> modifiedInternals
    ) {
        if (!enabled) {
            for (CompatPackLoader.DiscoveredPack p : packs) {
                decisions.add(new PackDecision(
                        p.descriptor().id(), p.descriptor().version(), p.sourceLabel(),
                        p.directory(), PackStatus.SKIPPED_DISABLED, "disabled via -Dartynis.compat.enabled=false"
                ));
            }
            return;
        }

        this.classpathAdder = addToClasspath;
        this.runtimeClassLoader = classLoader;
        Set<String> activatedIds = new HashSet<>();
        List<CompatPackLoader.DiscoveredPack> activePacks = new ArrayList<>();

        for (CompatPackLoader.DiscoveredPack pack : packs) {
            CompatDescriptor d = pack.descriptor();
            PackDecision decision = evaluatePack(pack, activatedIds);
            decisions.add(decision);
            if (decision.status() != PackStatus.ACTIVE) {
                continue;
            }
            activatedIds.add(d.id());
            activePacks.add(pack);
            LOGGER.info(
                    "[ArtynisCompat] ENABLE adapter={} version={} source={} rules={} mixins={} entrypoints={}",
                    d.id(), d.version(), pack.sourceLabel(), d.rules().size(), d.mixins().size(), d.entrypoints().size()
            );

            boolean needsClasspath = !d.entrypoints().isEmpty() || !d.mixins().isEmpty();
            if (needsClasspath && !pack.alreadyOnClasspath() && addToClasspath != null) {
                addToClasspath.accept(pack.sourcePath());
            }

            for (String mixinCfg : d.mixins()) {
                registeredMixins.add(new MixinRegistration(d.id(), mixinCfg, pack.sourcePath()));
            }

            if (!d.entrypoints().isEmpty()) {
                CompatContext ctx = createContext(d, pack.sourcePath());
                for (String epClass : d.entrypoints()) {
                    CompatAdapter adapter = instantiateAdapter(d.id(), epClass, classLoader);
                    inAdapterRegister = true;
                    try {
                        adapter.register(ctx);
                    } finally {
                        inAdapterRegister = false;
                    }
                    activeAdapters.add(new ActiveAdapterInstance(d.id(), adapter, ctx));
                }
            }
        }

        // Phase 1a: keep_vanilla (from data rules + SPI keepMethodVanilla/keepFieldVanilla)
        for (CompatPackLoader.DiscoveredPack pack : activePacks) {
            for (CompatDescriptor.RuleSpec r : pack.descriptor().rules()) {
                if (r instanceof CompatDescriptor.KeepVanillaRule kv) {
                    ruleEngine.applyKeepVanilla(pack.descriptor().id(), kv, modifiedInternals);
                }
            }
        }
        for (PendingKeepVanilla pkv : extraKeepVanillas) {
            ruleEngine.applyKeepVanilla(pkv.adapterId(), pkv.rule(), modifiedInternals);
        }
        extraKeepVanillas.clear();

        // Phase 1b: skip_injection, stash retarget_injection, and rename on currently resolvable classes
        for (CompatPackLoader.DiscoveredPack pack : activePacks) {
            String id = pack.descriptor().id();
            for (CompatDescriptor.RuleSpec r : pack.descriptor().rules()) {
                if (r instanceof CompatDescriptor.SkipInjectionRule sk) {
                    if (!ruleEngine.applySkipInjection(id, sk, modifiedInternals)) {
                        deferredSkips.add(new PendingSkip(id, sk));
                    }
                } else if (r instanceof CompatDescriptor.RetargetInjectionRule rt) {
                    if (!ruleEngine.stashRetargetInjection(id, rt, modifiedInternals)) {
                        deferredRetargets.add(new PendingRetarget(id, rt));
                    }
                } else if (r instanceof CompatDescriptor.RenameRule rn) {
                    List<String> unresolved = ruleEngine.applyRename(id, rn, rn.scope(), modifiedInternals);
                    if (!unresolved.isEmpty()) {
                        deferredRenames.add(new PendingRename(id, rn, unresolved));
                    }
                }
            }
        }
    }

    /**
     * Phase 2 (Post-AutoAdapt): commits stashed {@code retarget_injection} annotations and applies
     * code {@link CompatClassTransformer}s to all currently resolvable target classes.
     */
    public void applyPostAutoAdapt(Set<String> modifiedInternals) {
        if (!enabled) return;
        ruleEngine.commitStashedRetargets(modifiedInternals);
        runClassTransformers(modifiedInternals, false);
    }

    /**
     * Phase 3 (Post-Forge-Remap): retries any rules or code transformers targeting classes loaded
     * from external Forge mod jars in Step 7, returning the set of newly modified internal names.
     */
    public Set<String> applyPostForgeRemap() {
        Set<String> modified = new HashSet<>();
        if (!enabled) {
            postForgeRemapCompleted = true;
            return modified;
        }

        if (!deferredSkips.isEmpty()) {
            List<PendingSkip> copy = List.copyOf(deferredSkips);
            deferredSkips.clear();
            for (PendingSkip ps : copy) {
                if (!ruleEngine.applySkipInjection(ps.adapterId(), ps.rule(), modified)) {
                    LOGGER.warn("[ArtynisCompat] adapter={} rule=skip_injection target={} status=CLASS_NOT_FOUND",
                            ps.adapterId(), ps.rule().mixin());
                }
            }
        }
        if (!deferredRetargets.isEmpty()) {
            List<PendingRetarget> copy = List.copyOf(deferredRetargets);
            deferredRetargets.clear();
            for (PendingRetarget pr : copy) {
                if (!ruleEngine.applyRetargetInjectionDirect(pr.adapterId(), pr.rule(), modified)) {
                    LOGGER.warn("[ArtynisCompat] adapter={} rule=retarget_injection target={} status=CLASS_NOT_FOUND",
                            pr.adapterId(), pr.rule().mixin());
                }
            }
        }
        if (!deferredRenames.isEmpty()) {
            List<PendingRename> copy = List.copyOf(deferredRenames);
            deferredRenames.clear();
            for (PendingRename pr : copy) {
                List<String> stillMissing = ruleEngine.applyRename(pr.adapterId(), pr.rule(), pr.remainingScope(), modified);
                if (!stillMissing.isEmpty()) {
                    LOGGER.warn("[ArtynisCompat] adapter={} rule=rename unresolvedClasses={}",
                            pr.adapterId(), stillMissing);
                }
            }
        }
        runClassTransformers(modified, true);
        postForgeRemapCompleted = true;
        return modified;
    }

    public synchronized void registerMixins() {
        if (!enabled || mixinsRegistered) return;
        mixinsRegistered = true;
        for (MixinRegistration reg : List.copyOf(registeredMixins)) {
            registerMixinWithSpongeIfLive(reg);
        }
    }

    public synchronized void invokePreLaunch() {
        if (!enabled || preLaunchCompleted) return;
        inPreLaunch = true;
        try {
            for (ActiveAdapterInstance inst : activeAdapters) {
                inst.adapter().onPreLaunch(inst.context());
                LOGGER.info("[ArtynisCompat] Invoked onPreLaunch for adapter '{}'", inst.adapterId());
            }
        } finally {
            inPreLaunch = false;
            preLaunchCompleted = true;
        }
    }

    /**
     * Phase 4 (PreLaunch): registers conditional Mixin configs of active compat packs and invokes
     * {@link CompatAdapter#onPreLaunch(CompatContext)}.
     */
    public synchronized void registerMixinsAndPreLaunch() {
        registerMixins();
        invokePreLaunch();
    }

    private void registerMixinWithSpongeIfLive(MixinRegistration reg) {
        if (!handledMixinRegistrations.add(reg)) return;
        if (FabricLauncherBase.getLauncher() == null) {
            return;
        }
        ClassLoader cl = runtimeClassLoader != null
                ? runtimeClassLoader : FabricLauncherBase.getLauncher().getTargetClassLoader();
        java.util.function.Consumer<Path> adder = classpathAdder != null
                ? classpathAdder : FabricLauncherBase.getLauncher()::addToClassPath;
        for (IMixinConfig existing : MixinAutoAdapter.collectAllRegisteredConfigs()) {
            if (existing != null && existing.getName() != null) {
                String name = existing.getName();
                addedSpongeMixinConfigs.add(name);
                addedSpongeMixinConfigs.add(name.startsWith("/") ? name.substring(1) : name);
            }
        }
        String rawCfg = reg.configPath();
        String normCfg = rawCfg.startsWith("/") ? rawCfg.substring(1) : rawCfg;
        boolean collides = addedSpongeMixinConfigs.contains(rawCfg)
                || addedSpongeMixinConfigs.contains(normCfg)
                || countClasspathResources(cl, normCfg) > 1;
        String targetCfg = rawCfg;
        if (collides && reg.sourcePath() != null) {
            String isolated = materializeIsolatedCompatMixinJar(reg.adapterId(), normCfg, reg.sourcePath(), adder);
            if (isolated != null) {
                targetCfg = isolated;
            }
        }
        if (!addedSpongeMixinConfigs.add(targetCfg)) return;
        addedSpongeMixinConfigs.add(normCfg);
        Mixins.addConfiguration(targetCfg);
        String compatModId = "artynis-compat:" + reg.adapterId();
        for (Config cfg : allKnownSpongeConfigs()) {
            if (targetCfg.equals(cfg.getName())) {
                if (!cfg.getConfig().hasDecoration("modId")) {
                    cfg.getConfig().decorate("modId", compatModId);
                }
                if (!cfg.getConfig().hasDecoration("fabric-modId")) {
                    cfg.getConfig().decorate("fabric-modId", compatModId);
                }
            }
        }
        LOGGER.info("[ArtynisCompat] Registered conditional Mixin config '{}' (declared '{}') for adapter '{}'",
                targetCfg, rawCfg, reg.adapterId());
    }

    @SuppressWarnings("unchecked")
    private static java.util.Collection<Config> allKnownSpongeConfigs() {
        Map<String, Config> out = new LinkedHashMap<>();
        for (Config cfg : Mixins.getConfigs()) {
            if (cfg != null) {
                out.put(cfg.getName(), cfg);
            }
        }
        try {
            java.lang.reflect.Field allField = Config.class.getDeclaredField("allConfigs");
            allField.setAccessible(true);
            Map<String, Config> allMap = (Map<String, Config>) allField.get(null);
            if (allMap != null) {
                for (Config cfg : allMap.values()) {
                    if (cfg != null) {
                        out.putIfAbsent(cfg.getName(), cfg);
                    }
                }
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Failed to inspect Sponge Mixin Config.allConfigs", e);
        }
        return out.values();
    }

    private void runClassTransformers(Set<String> modifiedInternals, boolean finalPass) {
        for (RegisteredTransformer rt : new ArrayList<>(registeredTransformers)) {
            CompatTransformContext tctx = createTransformContext(rt.adapterId());
            for (String targetInternal : rt.targetInternals()) {
                if (rt.appliedInternals().contains(targetInternal)) continue;
                String dot = targetInternal.replace('/', '.');
                byte[] bytes = patchedClassesByDot.get(dot);
                if (bytes == null && byteSource != null) {
                    bytes = byteSource.findClassBytes(targetInternal);
                }
                if (bytes == null) {
                    if (finalPass) {
                        transformerRecords.add(new CompatRuleEngine.RuleActionRecord(
                                rt.adapterId(), "code_transformer", targetInternal, "CLASS_NOT_FOUND",
                                "target class not resolvable"
                        ));
                        LOGGER.warn("[ArtynisCompat] adapter={} transformer target={} status=CLASS_NOT_FOUND",
                                rt.adapterId(), targetInternal);
                    }
                    continue;
                }
                rt.appliedInternals().add(targetInternal);
                ClassNode cn = new ClassNode();
                new ClassReader(bytes).accept(cn, 0);
                boolean changed = rt.transformer().transform(targetInternal, cn, tctx);
                if (changed) {
                    ClassWriter cw = rt.transformer().requiresComputeFrames()
                            ? new SafeClassWriter(ClassWriter.COMPUTE_FRAMES, byteSource)
                            : new ClassWriter(ClassWriter.COMPUTE_MAXS);
                    cn.accept(cw);
                    patchedClassesByDot.put(dot, cw.toByteArray());
                    modifiedInternals.add(targetInternal);
                    transformerRecords.add(new CompatRuleEngine.RuleActionRecord(
                            rt.adapterId(), "code_transformer", targetInternal, "APPLIED",
                            rt.transformer().getClass().getName()
                    ));
                    LOGGER.info("[ArtynisCompat] adapter={} transformer={} target={} status=APPLIED",
                            rt.adapterId(), rt.transformer().getClass().getName(), targetInternal);
                } else {
                    transformerRecords.add(new CompatRuleEngine.RuleActionRecord(
                            rt.adapterId(), "code_transformer", targetInternal, "NOOP",
                            rt.transformer().getClass().getName()
                    ));
                }
            }
        }
    }

    private PackDecision evaluatePack(CompatPackLoader.DiscoveredPack pack, Set<String> activatedIds) {
        CompatDescriptor d = pack.descriptor();
        if (activatedIds.contains(d.id())) {
            String msg = "duplicate adapter id already activated";
            LOGGER.warn("[ArtynisCompat] SKIP adapter={} reason=DUPLICATE_ID source={}", d.id(), pack.sourceLabel());
            return new PackDecision(d.id(), d.version(), pack.sourceLabel(), pack.directory(),
                    PackStatus.SKIPPED_DUPLICATE_ID, msg);
        }
        if (!"*".equals(d.environment()) && !d.environment().equalsIgnoreCase(currentEnv)) {
            String msg = "environment '" + d.environment() + "' does not match current '" + currentEnv + "'";
            LOGGER.info("[ArtynisCompat] SKIP adapter={} reason=ENV_MISMATCH required={} current={} source={}",
                    d.id(), d.environment(), currentEnv, pack.sourceLabel());
            return new PackDecision(d.id(), d.version(), pack.sourceLabel(), pack.directory(),
                    PackStatus.SKIPPED_ENV, msg);
        }

        for (CompatDescriptor.TargetMod target : d.targets()) {
            Optional<String> installed = lookupModVersion(target.modId(), target.loader());
            if (installed.isEmpty()) {
                String msg = "mod '" + target.modId() + "' (loader=" + target.loader() + ") is not installed";
                LOGGER.info("[ArtynisCompat] SKIP adapter={} reason=MOD_NOT_INSTALLED mod={} loader={} source={}",
                        d.id(), target.modId(), target.loader(), pack.sourceLabel());
                return new PackDecision(d.id(), d.version(), pack.sourceLabel(), pack.directory(),
                        PackStatus.SKIPPED_MOD_NOT_INSTALLED, msg);
            }
            CompatVersionMatcher.MatchResult mr = CompatVersionMatcher.matches(installed.get(), target.versionRange());
            if (!mr.validSpec()) {
                String msg = "invalid version_range '" + target.versionRange() + "' for mod '" + target.modId() + "': " + mr.detail();
                LOGGER.warn("[ArtynisCompat] SKIP adapter={} reason=INVALID_VERSION_RANGE mod={} installed={} required={} detail={} source={}",
                        d.id(), target.modId(), installed.get(), target.versionRange(), mr.detail(), pack.sourceLabel());
                return new PackDecision(d.id(), d.version(), pack.sourceLabel(), pack.directory(),
                        PackStatus.SKIPPED_INVALID_VERSION_RANGE, msg);
            }
            if (!mr.matched()) {
                String msg = "mod '" + target.modId() + "' version " + installed.get()
                        + " does not satisfy required range '" + target.versionRange() + "'";
                LOGGER.warn("[ArtynisCompat] SKIP adapter={} reason=VERSION_MISMATCH mod={} installed={} required={} source={}",
                        d.id(), target.modId(), installed.get(), target.versionRange(), pack.sourceLabel());
                return new PackDecision(d.id(), d.version(), pack.sourceLabel(), pack.directory(),
                        PackStatus.SKIPPED_VERSION_MISMATCH, msg);
            }
        }

        return new PackDecision(d.id(), d.version(), pack.sourceLabel(), pack.directory(),
                PackStatus.ACTIVE, "all target mod IDs and version ranges matched");
    }

    private Optional<String> lookupModVersion(String modId, String loader) {
        return switch (loader.toLowerCase(Locale.ROOT)) {
            case "fabric" -> modView.getFabricModVersion(modId);
            case "forge" -> modView.getForgeModVersion(modId);
            default -> modView.isModLoaded(modId) ? modView.getModVersion(modId) : Optional.empty();
        };
    }

    private CompatAdapter instantiateAdapter(String adapterId, String className, ClassLoader cl) {
        try {
            ClassLoader loader = cl != null ? cl : CompatManager.class.getClassLoader();
            Class<?> cls = Class.forName(className, true, loader);
            if (!CompatAdapter.class.isAssignableFrom(cls)) {
                throw new IllegalArgumentException("Compat entrypoint " + className
                        + " in adapter '" + adapterId + "' does not implement " + CompatAdapter.class.getName());
            }
            return (CompatAdapter) cls.getDeclaredConstructor().newInstance();
        } catch (InvocationTargetException ite) {
            Throwable cause = ite.getTargetException() != null ? ite.getTargetException() : ite;
            if (cause instanceof RuntimeException re) {
                throw re;
            }
            if (cause instanceof Error err) {
                throw err;
            }
            throw new RuntimeException("Failed to instantiate CompatAdapter '" + className
                    + "' for adapter '" + adapterId + "'", cause);
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable t) {
            throw new RuntimeException("Failed to instantiate CompatAdapter '" + className
                    + "' for adapter '" + adapterId + "'", t);
        }
    }

    private static int countClasspathResources(ClassLoader cl, String resourcePath) {
        if (cl == null || resourcePath == null || resourcePath.isEmpty()) return 0;
        try {
            int count = 0;
            java.util.Enumeration<java.net.URL> en = cl.getResources(resourcePath);
            while (en.hasMoreElements()) {
                en.nextElement();
                count++;
                if (count > 1) return count;
            }
            return count;
        } catch (IOException e) {
            return 0;
        }
    }

    private static byte[] readEntryFromPackSource(Path sourcePath, String relPath) throws IOException {
        String norm = relPath.startsWith("/") ? relPath.substring(1) : relPath;
        if (Files.isDirectory(sourcePath)) {
            Path p = sourcePath.resolve(norm);
            return Files.isRegularFile(p) ? Files.readAllBytes(p) : null;
        }
        if (Files.isRegularFile(sourcePath)) {
            try (java.util.zip.ZipFile zf = new java.util.zip.ZipFile(sourcePath.toFile())) {
                java.util.zip.ZipEntry ze = zf.getEntry(norm);
                if (ze == null || ze.isDirectory()) return null;
                try (java.io.InputStream is = zf.getInputStream(ze)) {
                    return is.readAllBytes();
                }
            }
        }
        return null;
    }

    private static String materializeIsolatedCompatMixinJar(
            String adapterId,
            String normCfg,
            Path sourcePath,
            java.util.function.Consumer<Path> adder
    ) {
        byte[] cfgBytes;
        try {
            cfgBytes = readEntryFromPackSource(sourcePath, normCfg);
        } catch (IOException e) {
            throw new IllegalStateException("Failed reading declared Mixin config '" + normCfg
                    + "' in active compat pack '" + adapterId + "' (" + sourcePath + ")", e);
        }
        if (cfgBytes == null) {
            throw new IllegalStateException("Declared Mixin config '" + normCfg
                    + "' not found in active compat pack '" + adapterId + "' (" + sourcePath + ")");
        }

        JsonObject cfgObj;
        try {
            JsonElement parsed = JsonParser.parseString(new String(cfgBytes, StandardCharsets.UTF_8));
            if (!parsed.isJsonObject()) {
                throw new IllegalStateException("Declared Mixin config '" + normCfg
                        + "' in active compat pack '" + adapterId + "' is not a JSON object");
            }
            cfgObj = parsed.getAsJsonObject();
        } catch (IllegalStateException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new IllegalStateException("Malformed Mixin config JSON '" + normCfg
                    + "' in active compat pack '" + adapterId + "'", e);
        }

        String normRm = null;
        byte[] rmBytes = null;
        if (cfgObj.has("refmap") && cfgObj.get("refmap").isJsonPrimitive()) {
            String origRm = cfgObj.get("refmap").getAsString().trim();
            normRm = origRm.startsWith("/") ? origRm.substring(1) : origRm;
            try {
                rmBytes = readEntryFromPackSource(sourcePath, normRm);
            } catch (IOException e) {
                throw new IllegalStateException("Failed reading refmap '" + normRm
                        + "' declared by '" + normCfg + "' in compat pack '" + adapterId + "'", e);
            }
        }

        // Content hashes in the tag so an updated pack never reuses a stale isolated jar.
        String cfgSha = CacheStamp.sha256Bytes(cfgBytes);
        String rmSha = rmBytes != null ? CacheStamp.sha256Bytes(rmBytes) : "no-refmap";
        String tagSeed = adapterId + "|" + sourcePath.toAbsolutePath().normalize()
                + "|" + normCfg + "|cfg=" + cfgSha + "|rm=" + rmSha;
        String tag = CacheStamp.sha256Bytes(tagSeed.getBytes(StandardCharsets.UTF_8)).substring(0, 12);
        String flatCfg = normCfg.replaceAll("[^a-zA-Z0-9._-]", "_");
        if (!flatCfg.endsWith(".json")) flatCfg = flatCfg + ".json";
        String isoCfgName = "artynis_compat_" + tag + "_" + flatCfg;

        Map<String, byte[]> jarEntries = new LinkedHashMap<>();
        byte[] outCfgBytes = cfgBytes;
        if (rmBytes != null) {
            String flatRm = normRm.replaceAll("[^a-zA-Z0-9._-]", "_");
            if (!flatRm.endsWith(".json")) flatRm = flatRm + ".json";
            String isoRmName = "artynis_compat_refmap_" + tag + "_" + flatRm;
            jarEntries.put(isoRmName, rmBytes);
            cfgObj.addProperty("refmap", isoRmName);
            outCfgBytes = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create()
                    .toJson(cfgObj).getBytes(StandardCharsets.UTF_8);
        }
        jarEntries.put(isoCfgName, outCfgBytes);

        try {
            Path outDir = KernelConfig.remappedCacheDir().resolve("compat-mixins");
            Files.createDirectories(outDir);
            Path outJar = outDir.resolve(isoCfgName.substring(0, isoCfgName.length() - 5) + ".jar");
            Path stampFile = outDir.resolve(outJar.getFileName().toString() + ".stamp");
            String expectedPrefix = CacheStamp.kernelFingerprint("compat-mixin-v1")
                    + "|tag=" + tag + "|cfg=" + cfgSha + "|rm=" + rmSha;
            if (!CacheStamp.matches(stampFile, expectedPrefix, outJar)) {
                Path tmpJar = CacheStamp.createTempSibling(outJar, ".tmp");
                try {
                    try (java.util.zip.ZipOutputStream zos = new java.util.zip.ZipOutputStream(Files.newOutputStream(tmpJar))) {
                        for (Map.Entry<String, byte[]> e : jarEntries.entrySet()) {
                            java.util.zip.ZipEntry ze = new java.util.zip.ZipEntry(e.getKey());
                            ze.setTime(0L);
                            zos.putNextEntry(ze);
                            zos.write(e.getValue());
                            zos.closeEntry();
                        }
                    }
                    CacheStamp.moveAtomically(tmpJar, outJar);
                    CacheStamp.writeAtomically(stampFile, CacheStamp.stampFor(expectedPrefix, outJar));
                } catch (IOException | RuntimeException writeErr) {
                    Files.deleteIfExists(tmpJar);
                    throw writeErr;
                }
            }
            adder.accept(outJar);
            return isoCfgName;
        } catch (IOException e) {
            throw new IllegalStateException("Failed materializing isolated Mixin config jar for compat pack '"
                    + adapterId + "' (" + normCfg + ")", e);
        }
    }

    private CompatContext createContext(CompatDescriptor d, Path packSourcePath) {
        return new CompatContext() {
            @Override public String adapterId() { return d.id(); }
            @Override public String adapterVersion() { return d.version(); }
            @Override public String environment() { return currentEnv; }
            @Override public CompatModView mods() { return modView; }

            @Override
            public void keepMethodVanilla(String targetClass, String methodSig, String reason) {
                Objects.requireNonNull(targetClass, "targetClass");
                Objects.requireNonNull(methodSig, "methodSig");
                if (!inAdapterRegister || postForgeRemapCompleted) {
                    throw new IllegalStateException("Cannot call keepMethodVanilla outside CompatAdapter.register(CompatContext) (adapter=" + d.id() + ")");
                }
                extraKeepVanillas.add(new PendingKeepVanilla(
                        d.id(),
                        new CompatDescriptor.KeepVanillaRule(
                                targetClass, methodSig, null,
                                reason != null && !reason.isBlank() ? reason : "compat SPI keepMethodVanilla"
                        )
                ));
            }

            @Override
            public void keepFieldVanilla(String targetClass, String fieldName, String reason) {
                Objects.requireNonNull(targetClass, "targetClass");
                Objects.requireNonNull(fieldName, "fieldName");
                if (!inAdapterRegister || postForgeRemapCompleted) {
                    throw new IllegalStateException("Cannot call keepFieldVanilla outside CompatAdapter.register(CompatContext) (adapter=" + d.id() + ")");
                }
                extraKeepVanillas.add(new PendingKeepVanilla(
                        d.id(),
                        new CompatDescriptor.KeepVanillaRule(
                                targetClass, null, fieldName,
                                reason != null && !reason.isBlank() ? reason : "compat SPI keepFieldVanilla"
                        )
                ));
            }

            @Override
            public void registerMixinConfig(String configPath) {
                Objects.requireNonNull(configPath, "configPath");
                if (configPath.isBlank()) throw new IllegalArgumentException("configPath must not be blank");
                if (preLaunchCompleted) {
                    throw new IllegalStateException("Cannot call registerMixinConfig after onPreLaunch has completed (adapter=" + d.id() + ")");
                }
                MixinRegistration reg = new MixinRegistration(d.id(), configPath.trim(), packSourcePath);
                registeredMixins.add(reg);
                if (mixinsRegistered || inPreLaunch) {
                    registerMixinWithSpongeIfLive(reg);
                }
            }

            @Override
            public void registerClassTransformer(Set<String> targetClasses, CompatClassTransformer transformer) {
                Objects.requireNonNull(targetClasses, "targetClasses");
                Objects.requireNonNull(transformer, "transformer");
                if (targetClasses.isEmpty()) {
                    throw new IllegalArgumentException("targetClasses must not be empty");
                }
                if (!inAdapterRegister || postForgeRemapCompleted) {
                    throw new IllegalStateException("Cannot call registerClassTransformer outside CompatAdapter.register(CompatContext) (adapter=" + d.id() + ")");
                }
                Set<String> mapped = new LinkedHashSet<>();
                for (String tc : targetClasses) {
                    mapped.add(ruleEngine.mapClassToInter(tc));
                }
                registeredTransformers.add(new RegisteredTransformer(
                        d.id(), Collections.unmodifiableSet(mapped), transformer, new HashSet<>()
                ));
            }

            @Override
            public <T> void registerHook(String hookId, Class<T> hookType, T implementation) {
                CompatHooks.register(hookId, hookType, implementation);
            }

            @Override
            public String mapClassToIntermediary(String mojOrInterClass) {
                return ruleEngine.mapClassToInter(mojOrInterClass);
            }

            @Override
            public String mapFieldToIntermediary(String mojOrInterOwner, String srgOrInterField) {
                return ruleEngine.mapFieldToInter(mojOrInterOwner, srgOrInterField);
            }

            @Override
            public String mapMethodToIntermediary(String mojOrInterOwner, String srgOrInterMethod, String mojOrInterDesc) {
                if (mapper == null || mojOrInterDesc == null) return srgOrInterMethod;
                String mojOwner = mapper.interToMoj(CompatRuleEngine.normalizeInternal(mojOrInterOwner));
                return mapper.mapMethodNameWithFallback(mojOwner, srgOrInterMethod, mojOrInterDesc);
            }

            @Override
            public String mapMethodDescToIntermediary(String mojOrInterDesc) {
                return baseRemapper != null && mojOrInterDesc != null
                        ? baseRemapper.mapMethodDesc(mojOrInterDesc) : mojOrInterDesc;
            }
        };
    }

    private CompatTransformContext createTransformContext(String adapterId) {
        return new CompatTransformContext() {
            @Override public String adapterId() { return adapterId; }
            @Override public String environment() { return currentEnv; }
            @Override public CompatModView mods() { return modView; }

            @Override
            public String mapClassToIntermediary(String mojOrInterClass) {
                return ruleEngine.mapClassToInter(mojOrInterClass);
            }

            @Override
            public String mapFieldToIntermediary(String mojOrInterOwner, String srgOrInterField) {
                return ruleEngine.mapFieldToInter(mojOrInterOwner, srgOrInterField);
            }

            @Override
            public String mapMethodToIntermediary(String mojOrInterOwner, String srgOrInterMethod, String mojOrInterDesc) {
                if (mapper == null || mojOrInterDesc == null) return srgOrInterMethod;
                String mojOwner = mapper.interToMoj(CompatRuleEngine.normalizeInternal(mojOrInterOwner));
                return mapper.mapMethodNameWithFallback(mojOwner, srgOrInterMethod, mojOrInterDesc);
            }

            @Override
            public String mapMethodDescToIntermediary(String mojOrInterDesc) {
                return baseRemapper != null && mojOrInterDesc != null
                        ? baseRemapper.mapMethodDesc(mojOrInterDesc) : mojOrInterDesc;
            }

            @Override
            public Optional<byte[]> getVanillaClassBytes(String interOrDotClass) {
                if (vanillaBytesByInter == null || interOrDotClass == null) return Optional.empty();
                String inter = ruleEngine.mapClassToInter(interOrDotClass);
                byte[] b = vanillaBytesByInter.get(inter);
                return b != null ? Optional.of(b.clone()) : Optional.empty();
            }
        };
    }

    public void writeReportIfConfigured() {
        String outStr = CompatConfig.reportOutPath();
        if (outStr == null || outStr.isBlank()) return;
        try {
            writeReportTo(Path.of(outStr).toAbsolutePath());
        } catch (IOException e) {
            throw new RuntimeException("Failed to write compat report to " + outStr, e);
        }
    }

    public void writeReportTo(Path path) throws IOException {
        JsonObject root = new JsonObject();
        root.addProperty("enabled", enabled);
        root.addProperty("environment", currentEnv);

        JsonArray packsArr = new JsonArray();
        for (PackDecision pd : decisions) {
            JsonObject o = new JsonObject();
            o.addProperty("id", pd.adapterId());
            o.addProperty("version", pd.version());
            o.addProperty("source", pd.sourceLabel());
            o.addProperty("directory", pd.directory());
            o.addProperty("status", pd.status().name());
            o.addProperty("reason", pd.reason());
            packsArr.add(o);
        }
        root.add("packs", packsArr);

        JsonArray actionsArr = new JsonArray();
        for (CompatRuleEngine.RuleActionRecord rec : allActionRecords()) {
            JsonObject o = new JsonObject();
            o.addProperty("adapter_id", rec.adapterId());
            o.addProperty("rule_type", rec.ruleType());
            o.addProperty("target", rec.target());
            o.addProperty("status", rec.status());
            o.addProperty("detail", rec.detail());
            actionsArr.add(o);
        }
        root.add("actions", actionsArr);

        JsonArray mixinsArr = new JsonArray();
        for (MixinRegistration reg : registeredMixins) {
            JsonObject o = new JsonObject();
            o.addProperty("adapter_id", reg.adapterId());
            o.addProperty("config", reg.configPath());
            mixinsArr.add(o);
        }
        root.add("mixins", mixinsArr);

        JsonArray errsArr = new JsonArray();
        for (CompatPackLoader.LoadError err : loadErrors) {
            JsonObject o = new JsonObject();
            o.addProperty("source", err.sourceLabel());
            o.addProperty("error", err.errorMessage());
            errsArr.add(o);
        }
        root.add("load_errors", errsArr);

        if (path.getParent() != null) Files.createDirectories(path.getParent());
        Files.writeString(
                path,
                new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(root),
                StandardCharsets.UTF_8
        );
    }

    private static CompatModView buildRuntimeModView(ForgeModDiscoverer.DiscoveryResult forgeDiscovery) {
        Map<String, String> fabricMods = new LinkedHashMap<>();
        try {
            java.util.Collection<ModContainer> allFabricMods = FabricLoader.getInstance().getAllMods();
            for (ModContainer mc : allFabricMods) {
                fabricMods.put(mc.getMetadata().getId(), mc.getMetadata().getVersion().getFriendlyString());
            }
            for (ModContainer mc : allFabricMods) {
                java.util.Collection<String> provides = mc.getMetadata().getProvides();
                if (provides == null || provides.isEmpty()) continue;
                String ver = mc.getMetadata().getVersion().getFriendlyString();
                for (String providedId : provides) {
                    if (providedId != null && !providedId.isBlank()) {
                        fabricMods.putIfAbsent(providedId, ver);
                    }
                }
            }
        } catch (Throwable t) {
            LOGGER.warn("[ArtynisCompat] Could not query FabricLoader mod list: {}", t.toString());
        }

        Map<String, String> forgeMods = new LinkedHashMap<>();
        if (forgeDiscovery != null && forgeDiscovery.sortedOrErrorList() != null) {
            try {
                for (IModInfo mi : forgeDiscovery.sortedOrErrorList().getMods()) {
                    forgeMods.put(mi.getModId(), mi.getVersion().toString());
                }
            } catch (Throwable t) {
                LOGGER.warn("[ArtynisCompat] Could not query Forge LoadingModList mods: {}", t.toString());
            }
        }
        return new SimpleModView(fabricMods, forgeMods);
    }

    public static final class SimpleModView implements CompatModView {
        private final Map<String, String> fabricMods;
        private final Map<String, String> forgeMods;

        public SimpleModView(Map<String, String> fabricMods, Map<String, String> forgeMods) {
            this.fabricMods = fabricMods != null ? Map.copyOf(fabricMods) : Map.of();
            this.forgeMods = forgeMods != null ? Map.copyOf(forgeMods) : Map.of();
        }

        @Override
        public boolean isModLoaded(String modId) {
            return fabricMods.containsKey(modId) || forgeMods.containsKey(modId);
        }

        @Override
        public boolean isFabricModLoaded(String modId) {
            return fabricMods.containsKey(modId);
        }

        @Override
        public boolean isForgeModLoaded(String modId) {
            return forgeMods.containsKey(modId);
        }

        @Override
        public Optional<String> getModVersion(String modId) {
            String f = fabricMods.get(modId);
            if (f != null) return Optional.of(f);
            return Optional.ofNullable(forgeMods.get(modId));
        }

        @Override
        public Optional<String> getFabricModVersion(String modId) {
            return Optional.ofNullable(fabricMods.get(modId));
        }

        @Override
        public Optional<String> getForgeModVersion(String modId) {
            return Optional.ofNullable(forgeMods.get(modId));
        }
    }
}
