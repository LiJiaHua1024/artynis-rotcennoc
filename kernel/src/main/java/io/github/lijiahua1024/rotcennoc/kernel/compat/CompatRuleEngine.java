package io.github.lijiahua1024.rotcennoc.kernel.compat;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.lijiahua1024.rotcennoc.kernel.adapt.AdaptModels;
import io.github.lijiahua1024.rotcennoc.kernel.adapt.BridgeEmitter;
import io.github.lijiahua1024.rotcennoc.kernel.adapt.MixinAutoAdapter;
import io.github.lijiahua1024.rotcennoc.kernel.adapt.VanillaFallbackManager;
import io.github.lijiahua1024.rotcennoc.kernel.patch.SafeClassWriter;
import io.github.lijiahua1024.rotcennoc.kernel.remap.SrgToIntermediaryMapper;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.Remapper;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.extensibility.IMixinConfig;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Executes D30 declarative compatibility rules ({@code keep_vanilla}, {@code skip_injection},
 * {@code retarget_injection}, {@code rename}) in coordination with {@link MixinAutoAdapter}
 * without modifying {@code MixinAutoAdapter.java} or generic {@code Rule*} classes.
 *
 * <p>Two-phase protocol for {@code retarget_injection}:
 * <ul>
 *   <li>Phase 1 (pre-AutoAdapt): resolves original refmap targets to Intermediary, stashes the
 *       targeted injector annotation, and temporarily detaches it from the Mixin class so generic
 *       auto-adaptation skips that handler (no Layer A fallback, no ordinal overwrite) while still
 *       adapting any other handlers on the same Mixin.</li>
 *   <li>Phase 2 (post-AutoAdapt): re-attaches the stashed annotation onto the latest Mixin
 *       ClassNode with all declarative retarget mutations applied.</li>
 * </ul>
 */
public final class CompatRuleEngine {
    public static final String COMPAT_RETARGETED_DESC = "Lio/github/lijiahua1024/rotcennoc/kernel/compat/ArtynisCompatRetargeted;";
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis-compat");

    private static final String SLICE_DESC = "Lorg/spongepowered/asm/mixin/injection/Slice;";
    private static final String CONSTANT_DESC = "Lorg/spongepowered/asm/mixin/injection/Constant;";
    private static final String AT_SHIFT_DESC = "Lorg/spongepowered/asm/mixin/injection/At$Shift;";
    private static final String CONSTANT_COND_DESC = "Lorg/spongepowered/asm/mixin/injection/Constant$Condition;";

    private static final Set<String> SINGLE_AT_DESCS = Set.of(
            AdaptModels.REDIRECT_DESC,
            AdaptModels.MODIFY_ARG_DESC,
            AdaptModels.MODIFY_ARGS_DESC,
            AdaptModels.MODIFY_VARIABLE_DESC
    );

    private static final Set<String> SINGLE_SLICE_DESCS = Set.of(
            AdaptModels.REDIRECT_DESC,
            AdaptModels.MODIFY_ARG_DESC,
            AdaptModels.MODIFY_ARGS_DESC,
            AdaptModels.MODIFY_VARIABLE_DESC,
            AdaptModels.MODIFY_CONSTANT_DESC
    );

    private static final Map<String, String> SHORT_ANN_TO_DESC = Map.ofEntries(
            Map.entry("@inject", AdaptModels.INJECT_DESC),
            Map.entry("inject", AdaptModels.INJECT_DESC),
            Map.entry("@redirect", AdaptModels.REDIRECT_DESC),
            Map.entry("redirect", AdaptModels.REDIRECT_DESC),
            Map.entry("@modifyarg", AdaptModels.MODIFY_ARG_DESC),
            Map.entry("modifyarg", AdaptModels.MODIFY_ARG_DESC),
            Map.entry("@modifyargs", AdaptModels.MODIFY_ARGS_DESC),
            Map.entry("modifyargs", AdaptModels.MODIFY_ARGS_DESC),
            Map.entry("@modifyvariable", AdaptModels.MODIFY_VARIABLE_DESC),
            Map.entry("modifyvariable", AdaptModels.MODIFY_VARIABLE_DESC),
            Map.entry("@modifyconstant", AdaptModels.MODIFY_CONSTANT_DESC),
            Map.entry("modifyconstant", AdaptModels.MODIFY_CONSTANT_DESC),
            Map.entry("@overwrite", AdaptModels.OVERWRITE_DESC),
            Map.entry("overwrite", AdaptModels.OVERWRITE_DESC),
            Map.entry("@wrapoperation", AdaptModels.ME_WRAP_OP_DESC),
            Map.entry("wrapoperation", AdaptModels.ME_WRAP_OP_DESC),
            Map.entry("@wrapwithcondition", AdaptModels.ME_WRAP_COND_V2_DESC),
            Map.entry("wrapwithcondition", AdaptModels.ME_WRAP_COND_V2_DESC),
            Map.entry("@modifyexpressionvalue", AdaptModels.ME_MODIFY_EXPR_DESC),
            Map.entry("modifyexpressionvalue", AdaptModels.ME_MODIFY_EXPR_DESC),
            Map.entry("@modifyreturnvalue", AdaptModels.ME_MODIFY_RET_DESC),
            Map.entry("modifyreturnvalue", AdaptModels.ME_MODIFY_RET_DESC),
            Map.entry("@modifyreceiver", AdaptModels.ME_MODIFY_RECV_DESC),
            Map.entry("modifyreceiver", AdaptModels.ME_MODIFY_RECV_DESC),
            Map.entry("@wrapmethod", AdaptModels.ME_WRAP_METHOD_DESC),
            Map.entry("wrapmethod", AdaptModels.ME_WRAP_METHOD_DESC)
    );

    public record RuleActionRecord(
            String adapterId,
            String ruleType,
            String target,
            String status,
            String detail
    ) {}

    public record StashedRetarget(
            String adapterId,
            CompatDescriptor.RetargetInjectionRule rule,
            String mixinInternal,
            String methodName,
            String methodDesc,
            AnnotationNode resolvedAnnotation,
            boolean visible
    ) {}

    private record MixinRefmapEntry(AdaptModels.Refmap refmap, boolean defaultRemap) {}

    private final Map<String, byte[]> patchedClassesByDot;
    private final SafeClassWriter.ClassByteSource byteSource;
    private final VanillaFallbackManager fallbackManager;
    private final SrgToIntermediaryMapper mapper;
    private final Remapper baseRemapper;
    private final Map<String, MixinRefmapEntry> refmapByMixin = new HashMap<>();
    private final Set<Path> scannedRefmapContainers = new HashSet<>();
    private ClassLoader indexedClassLoader;
    private final List<StashedRetarget> stashedRetargets = new ArrayList<>();
    private final Map<String, List<StashedRetarget>> committedRetargetsByMixin = new LinkedHashMap<>();
    private final List<RuleActionRecord> records = new ArrayList<>();

    public CompatRuleEngine(
            Map<String, byte[]> patchedClassesByDot,
            SafeClassWriter.ClassByteSource byteSource,
            VanillaFallbackManager fallbackManager,
            SrgToIntermediaryMapper mapper
    ) {
        this.patchedClassesByDot = patchedClassesByDot;
        this.byteSource = byteSource;
        this.fallbackManager = fallbackManager;
        this.mapper = mapper;
        this.baseRemapper = mapper != null ? mapper.createRemapper() : null;
    }

    public List<RuleActionRecord> records() {
        return Collections.unmodifiableList(records);
    }

    /**
     * Indexes refmaps for all currently registered Fabric Mixin configs so {@code retarget_injection}
     * can preserve untouched refmap-bound fields in Intermediary form before disabling remap.
     */
    public void indexRegisteredRefmaps(ClassLoader cl) {
        if (cl == null) return;
        this.indexedClassLoader = cl;
        for (IMixinConfig cfg : MixinAutoAdapter.collectAllRegisteredConfigs()) {
            if (cfg == null || cfg.getName() == null) continue;
            String normCfg = cfg.getName().startsWith("/") ? cfg.getName().substring(1) : cfg.getName();
            java.net.URL cfgUrl = cl.getResource(normCfg);
            String cfgText = readTextFromUrlOrClasspath(cfgUrl, cl, normCfg);
            if (cfgText == null) continue;
            try {
                JsonObject cfgObj = JsonParser.parseString(cfgText).getAsJsonObject();
                String pkg = cfgObj.has("package") && cfgObj.get("package").isJsonPrimitive()
                        ? cfgObj.get("package").getAsString().replace('.', '/') : "";
                boolean defaultRemap = true;
                if (cfgObj.has("remap") && cfgObj.get("remap").isJsonPrimitive()) {
                    defaultRemap = cfgObj.get("remap").getAsBoolean();
                }
                AdaptModels.Refmap refmap = AdaptModels.Refmap.empty();
                if (cfgObj.has("refmap") && cfgObj.get("refmap").isJsonPrimitive()) {
                    String rmPath = cfgObj.get("refmap").getAsString();
                    if (rmPath.startsWith("/")) rmPath = rmPath.substring(1);
                    String rmText = readColocatedTextResource(cfgUrl, cl, rmPath);
                    if (rmText != null) {
                        refmap = AdaptModels.Refmap.parse(rmText);
                    }
                }
                List<String> relMixins = new ArrayList<>();
                collectConfigSection(cfgObj, "mixins", relMixins);
                collectConfigSection(cfgObj, "client", relMixins);
                collectConfigSection(cfgObj, "server", relMixins);
                MixinRefmapEntry entry = new MixinRefmapEntry(refmap, defaultRemap);
                for (String rel : relMixins) {
                    String internal = (pkg.isEmpty() ? "" : pkg + "/") + rel.replace('.', '/');
                    refmapByMixin.putIfAbsent(internal, entry);
                }
            } catch (Throwable t) {
                LOGGER.debug("[ArtynisCompat] Could not index refmap for config {}: {}", cfg.getName(), t.toString());
            }
        }
    }

    public void registerRefmapForTest(String mixinInternal, AdaptModels.Refmap refmap, boolean defaultRemap) {
        refmapByMixin.put(normalizeInternal(mixinInternal), new MixinRefmapEntry(refmap, defaultRemap));
    }

    // ---- Rule 1: keep_vanilla ----

    public boolean applyKeepVanilla(
            String adapterId,
            CompatDescriptor.KeepVanillaRule rule,
            Set<String> modifiedInternals
    ) {
        if (fallbackManager == null) {
            records.add(new RuleActionRecord(adapterId, "keep_vanilla", rule.targetClass(), "FAILED", "VanillaFallbackManager unavailable"));
            return false;
        }
        String targetInter = mapClassToInter(rule.targetClass());
        String layer = "COMPAT:" + adapterId;
        String mixinTag = "<compat:" + adapterId + ">";

        if (rule.field() != null && !rule.field().isBlank()) {
            String interField = mapFieldToInter(rule.targetClass(), rule.field());
            byte[] res = fallbackManager.revertChangedFieldAndCoupledMethods(
                    layer, adapterId, mixinTag, targetInter, interField, rule.reason()
            );
            if (res != null) {
                modifiedInternals.add(targetInter);
                records.add(new RuleActionRecord(
                        adapterId, "keep_vanilla", targetInter + "#" + interField,
                        "APPLIED", "reverted changed_field and coupled methods: " + rule.reason()
                ));
                LOGGER.info("[ArtynisCompat] adapter={} rule=keep_vanilla field={}#{} status=APPLIED",
                        adapterId, targetInter, interField);
                return true;
            }
            records.add(new RuleActionRecord(
                    adapterId, "keep_vanilla", targetInter + "#" + interField,
                    "NOOP", "target class or field not patched by Forge"
            ));
            LOGGER.warn("[ArtynisCompat] adapter={} rule=keep_vanilla field={}#{} status=NOOP",
                    adapterId, targetInter, interField);
            return false;
        }

        String interMethodSig = mapMethodSigToInter(rule.targetClass(), rule.method());
        byte[] res = fallbackManager.revertMethodToVanilla(
                layer, adapterId, mixinTag, targetInter, interMethodSig, rule.reason()
        );
        if (res != null) {
            modifiedInternals.add(targetInter);
            records.add(new RuleActionRecord(
                    adapterId, "keep_vanilla", targetInter + "#" + interMethodSig,
                    "APPLIED", "reverted method to vanilla: " + rule.reason()
            ));
            LOGGER.info("[ArtynisCompat] adapter={} rule=keep_vanilla method={}#{} status=APPLIED",
                    adapterId, targetInter, interMethodSig);
            return true;
        }
        records.add(new RuleActionRecord(
                adapterId, "keep_vanilla", targetInter + "#" + interMethodSig,
                "NOOP", "target class or method not patched by Forge"
        ));
        LOGGER.warn("[ArtynisCompat] adapter={} rule=keep_vanilla method={}#{} status=NOOP",
                adapterId, targetInter, interMethodSig);
        return false;
    }

    // ---- Rule 2: skip_injection ----

    /**
     * Strips matching injector annotation(s) from the specified Mixin handler(s) and demotes the
     * method to private {@code @Unique} so Mixin ignores it and {@link MixinAutoAdapter} does not
     * trigger Layer A fallback. Returns {@code true} if the target class was found (even if
     * matching failed); returns {@code false} only if the class bytes are not yet resolvable
     * (so Phase 3 can retry after external Forge mods load).
     */
    public boolean applySkipInjection(
            String adapterId,
            CompatDescriptor.SkipInjectionRule rule,
            Set<String> modifiedInternals
    ) {
        String mixinInternal = normalizeInternal(rule.mixin());
        byte[] bytes = loadClassBytes(mixinInternal);
        if (bytes == null) {
            return false;
        }
        ClassNode cn = new ClassNode();
        new ClassReader(bytes).accept(cn, 0);

        String wantedAnnDesc = resolveAnnotationDesc(rule.annotation());
        int skippedCount = 0;
        for (MethodNode mn : cn.methods) {
            if (rule.handler() != null && !rule.handler().equals(mn.name)) continue;
            if (rule.handlerDesc() != null && !rule.handlerDesc().equals(mn.desc)) continue;

            List<AnnotationNode> toRemove = new ArrayList<>();
            for (AnnotationNode an : AdaptModels.allAnnotations(mn)) {
                if (!AdaptModels.MIXIN_ANNS.containsKey(an.desc)) continue;
                if (wantedAnnDesc != null && !annotationMatches(an.desc, wantedAnnDesc)) continue;
                toRemove.add(an);
            }
            if (toRemove.isEmpty()) continue;

            for (AnnotationNode an : toRemove) {
                AdaptModels.removeAnnotation(mn, an);
                skippedCount++;
            }

            if (!hasAnyInjectorAnnotation(mn) && (mn.access & Opcodes.ACC_ABSTRACT) == 0) {
                int isStatic = mn.access & Opcodes.ACC_STATIC;
                mn.access = Opcodes.ACC_PRIVATE | isStatic | Opcodes.ACC_SYNTHETIC;
                mn.visibleParameterAnnotations = null;
                mn.invisibleParameterAnnotations = null;
                mn.visibleAnnotableParameterCount = 0;
                mn.invisibleAnnotableParameterCount = 0;
                if (AdaptModels.findAnnotation(mn.visibleAnnotations, mn.invisibleAnnotations, AdaptModels.UNIQUE_DESC) == null) {
                    AdaptModels.addAnnotation(mn, new AnnotationNode(Opcodes.ASM9, AdaptModels.UNIQUE_DESC), true);
                }
            }
        }

        if (skippedCount > 0) {
            ClassWriter cw = new ClassWriter(0);
            cn.accept(cw);
            patchedClassesByDot.put(mixinInternal.replace('/', '.'), cw.toByteArray());
            modifiedInternals.add(mixinInternal);
            String tgt = mixinInternal + (rule.handler() != null ? "#" + rule.handler() : "#*");
            records.add(new RuleActionRecord(
                    adapterId, "skip_injection", tgt, "APPLIED",
                    "stripped " + skippedCount + " injector annotation(s): " + rule.reason()
            ));
            LOGGER.info("[ArtynisCompat] adapter={} rule=skip_injection target={} stripped={} status=APPLIED",
                    adapterId, tgt, skippedCount);
        } else {
            String tgt = mixinInternal + (rule.handler() != null ? "#" + rule.handler() : "#*");
            records.add(new RuleActionRecord(
                    adapterId, "skip_injection", tgt, "NOOP", "no matching injector annotation found"
            ));
            LOGGER.warn("[ArtynisCompat] adapter={} rule=skip_injection target={} status=NOOP", adapterId, tgt);
        }
        return true;
    }

    // ---- Rule 3: retarget_injection (Phase 1 stash + Phase 2 commit, or direct in Phase 3) ----

    /**
     * Phase 1 (Pre-AutoAdapt): resolves refmap bindings, stashes the targeted injector annotation,
     * and detaches it temporarily so {@link MixinAutoAdapter} does not touch or fallback this
     * handler. Returns {@code false} if the Mixin class is not yet on classpath (deferred to Phase 3).
     */
    public boolean stashRetargetInjection(
            String adapterId,
            CompatDescriptor.RetargetInjectionRule rule,
            Set<String> modifiedInternals
    ) {
        String mixinInternal = normalizeInternal(rule.mixin());
        byte[] bytes = loadClassBytes(mixinInternal);
        if (bytes == null) {
            return false;
        }
        ClassNode cn = new ClassNode();
        new ClassReader(bytes).accept(cn, 0);

        String wantedAnnDesc = resolveAnnotationDesc(rule.annotation());
        MixinRefmapEntry rmEntry = resolveOrDiscoverRefmapEntry(mixinInternal);
        boolean classRemap = resolveClassDefaultRemap(cn, rmEntry.defaultRemap());

        int stashedHere = 0;
        for (MethodNode mn : cn.methods) {
            if (!rule.handler().equals(mn.name)) continue;
            if (rule.handlerDesc() != null && !rule.handlerDesc().equals(mn.desc)) continue;

            AnnotationNode matched = findFirstMatchingInjector(mn, wantedAnnDesc);
            if (matched == null) continue;

            boolean visible = AdaptModels.isAnnotationVisible(mn, matched);
            AnnotationNode cloned = AdaptModels.cloneAnnotation(matched);
            BridgeEmitter.resolveAllToIntermediaryAndDisableRemap(cloned, rmEntry.refmap(), mixinInternal, classRemap);
            AdaptModels.removeAnnotation(mn, matched);
            stashedRetargets.add(new StashedRetarget(
                    adapterId, rule, mixinInternal, mn.name, mn.desc, cloned, visible
            ));
            stashedHere++;
        }

        if (stashedHere > 0) {
            ClassWriter cw = new ClassWriter(0);
            cn.accept(cw);
            patchedClassesByDot.put(mixinInternal.replace('/', '.'), cw.toByteArray());
            modifiedInternals.add(mixinInternal);
        } else {
            String tgt = mixinInternal + "#" + rule.handler();
            records.add(new RuleActionRecord(
                    adapterId, "retarget_injection", tgt, "NOOP", "no matching handler/injector found"
            ));
            LOGGER.warn("[ArtynisCompat] adapter={} rule=retarget_injection target={} status=NOOP", adapterId, tgt);
        }
        return true;
    }

    /**
     * Phase 2 (Post-AutoAdapt): re-attaches all stashed {@code retarget_injection} annotations onto
     * the post-auto-adapt Mixin ClassNodes with all rule mutations applied.
     */
    public void commitStashedRetargets(Set<String> modifiedInternals) {
        if (stashedRetargets.isEmpty()) return;

        Map<String, List<StashedRetarget>> byMixin = new LinkedHashMap<>();
        for (StashedRetarget st : stashedRetargets) {
            byMixin.computeIfAbsent(st.mixinInternal(), k -> new ArrayList<>()).add(st);
        }
        stashedRetargets.clear();

        for (Map.Entry<String, List<StashedRetarget>> e : byMixin.entrySet()) {
            String mixinInternal = e.getKey();
            byte[] bytes = loadClassBytes(mixinInternal);
            if (bytes == null) continue;
            ClassNode cn = new ClassNode();
            new ClassReader(bytes).accept(cn, 0);
            String defaultTargetOwnerMoj = inferSingleTargetOwnerMoj(cn);

            boolean changed = false;
            for (StashedRetarget st : e.getValue()) {
                MethodNode mn = AdaptModels.findMethod(cn, st.methodName(), st.methodDesc());
                if (mn == null) {
                    records.add(new RuleActionRecord(
                            st.adapterId(), "retarget_injection",
                            mixinInternal + "#" + st.methodName(), "FAILED",
                            "handler method disappeared after MixinAutoAdapter"
                    ));
                    continue;
                }
                AnnotationNode mutated = mutateInjectorAnnotation(
                    AdaptModels.cloneAnnotation(st.resolvedAnnotation()), mn, st.rule(), defaultTargetOwnerMoj
                );
                AdaptModels.addAnnotation(mn, mutated, st.visible());
                committedRetargetsByMixin.computeIfAbsent(mixinInternal, k -> new ArrayList<>()).add(st);
                markHandlerCompatRetargeted(mn, mutated.desc);
                changed = true;
                String tgt = mixinInternal + "#" + mn.name + mn.desc;
                records.add(new RuleActionRecord(
                        st.adapterId(), "retarget_injection", tgt, "APPLIED",
                        "retargeted " + AdaptModels.MIXIN_ANNS.getOrDefault(mutated.desc, mutated.desc)
                ));
                LOGGER.info("[ArtynisCompat] adapter={} rule=retarget_injection target={} ann={} status=APPLIED",
                        st.adapterId(), tgt, mutated.desc);
            }

            if (changed) {
                ClassWriter cw = new ClassWriter(0);
                cn.accept(cw);
                patchedClassesByDot.put(mixinInternal.replace('/', '.'), cw.toByteArray());
                modifiedInternals.add(mixinInternal);
            }
        }
    }

    /**
     * Re-applies previously committed {@code retarget_injection} annotations onto a Mixin class
     * byte array if fallback reconciliation rebuilt that Mixin from its Phase-1 detached snapshot.
     */
    public byte[] replayCommittedRetargets(String mixinInternal, byte[] mixinBytes) {
        if (mixinInternal == null || mixinBytes == null) {
            return mixinBytes;
        }
        List<StashedRetarget> committed = committedRetargetsByMixin.get(mixinInternal);
        if (committed == null || committed.isEmpty()) {
            return mixinBytes;
        }
        ClassNode cn = new ClassNode();
        new ClassReader(mixinBytes).accept(cn, 0);
        String defaultTargetOwnerMoj = inferSingleTargetOwnerMoj(cn);
        boolean changed = false;
        for (StashedRetarget st : committed) {
            MethodNode mn = AdaptModels.findMethod(cn, st.methodName(), st.methodDesc());
            if (mn == null) continue;
            AnnotationNode mutated = mutateInjectorAnnotation(
                AdaptModels.cloneAnnotation(st.resolvedAnnotation()), mn, st.rule(), defaultTargetOwnerMoj
            );
            if (!hasEquivalentAnnotation(mn, mutated, st.visible())) {
                AdaptModels.addAnnotation(mn, mutated, st.visible());
                // Without the marker a later auto-adapt pass would rewrite the replayed target again.
                markHandlerCompatRetargeted(mn, mutated.desc);
                changed = true;
            }
        }
        if (!changed) {
            return mixinBytes;
        }
        ClassWriter cw = new ClassWriter(0);
        cn.accept(cw);
        return cw.toByteArray();
    }

    private static boolean hasEquivalentAnnotation(MethodNode mn, AnnotationNode target, boolean visible) {
        List<AnnotationNode> list = visible ? mn.visibleAnnotations : mn.invisibleAnnotations;
        if (list == null) return false;
        for (AnnotationNode existing : list) {
            if (existing != null && java.util.Objects.equals(existing.desc, target.desc)
                    && java.util.Objects.equals(existing.values, target.values)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Direct one-step {@code retarget_injection} used in Phase 3 (post-Forge-remap) or standalone
     * unit tests when {@link MixinAutoAdapter} does not run between stash and commit.
     */
    public boolean applyRetargetInjectionDirect(
            String adapterId,
            CompatDescriptor.RetargetInjectionRule rule,
            Set<String> modifiedInternals
    ) {
        if (!stashRetargetInjection(adapterId, rule, modifiedInternals)) {
            return false;
        }
        commitStashedRetargets(modifiedInternals);
        return true;
    }

    private AnnotationNode mutateInjectorAnnotation(
            AnnotationNode ann,
            MethodNode mn,
            CompatDescriptor.RetargetInjectionRule rule,
            String defaultTargetOwnerMoj
    ) {
        if (rule.convertTo() != null) {
            String targetDesc = resolveAnnotationDesc(rule.convertTo());
            if (targetDesc == null) {
                throw new IllegalArgumentException("Unknown convert_to annotation: " + rule.convertTo());
            }
            ann.desc = targetDesc;
        }

        boolean singleAt = SINGLE_AT_DESCS.contains(ann.desc);
        boolean singleSlice = SINGLE_SLICE_DESCS.contains(ann.desc);

        if (rule.methods() != null) {
            List<String> mappedMethods = new ArrayList<>(rule.methods().size());
            for (String m : rule.methods()) {
                mappedMethods.add(mapSelectorToInter(m, defaultTargetOwnerMoj, false));
            }
            AdaptModels.setAnnValue(ann, "method", mappedMethods);
        }

        if (rule.ats() != null) {
            List<AnnotationNode> atNodes = new ArrayList<>(rule.ats().size());
            for (CompatDescriptor.AtData ad : rule.ats()) {
                atNodes.add(buildAtAnnotation(ad, defaultTargetOwnerMoj));
            }
            if (singleAt) {
                if (atNodes.isEmpty()) {
                    AdaptModels.removeAnnValue(ann, "at");
                } else {
                    AdaptModels.setAnnValue(ann, "at", atNodes.get(0));
                }
            } else {
                AdaptModels.setAnnValue(ann, "at", atNodes);
            }
        } else {
            // If convert_to switched between single-@At and @At[] schema, normalize existing 'at' value
            Object existingAt = AdaptModels.getAnnValue(ann, "at");
            if (singleAt && existingAt instanceof List<?> list && !list.isEmpty()) {
                AdaptModels.setAnnValue(ann, "at", list.get(0));
            } else if (!singleAt && existingAt instanceof AnnotationNode single) {
                List<AnnotationNode> wrapped = new ArrayList<>();
                wrapped.add(single);
                AdaptModels.setAnnValue(ann, "at", wrapped);
            }
        }

        if (rule.slices() != null) {
            List<AnnotationNode> sliceNodes = new ArrayList<>(rule.slices().size());
            for (CompatDescriptor.SliceData sd : rule.slices()) {
                sliceNodes.add(buildSliceAnnotation(sd, defaultTargetOwnerMoj));
            }
            if (singleSlice) {
                if (sliceNodes.isEmpty()) {
                    AdaptModels.removeAnnValue(ann, "slice");
                } else {
                    AdaptModels.setAnnValue(ann, "slice", sliceNodes.get(0));
                }
            } else {
                AdaptModels.setAnnValue(ann, "slice", sliceNodes);
            }
        } else {
            Object existingSlice = AdaptModels.getAnnValue(ann, "slice");
            if (singleSlice && existingSlice instanceof List<?> list && !list.isEmpty()) {
                AdaptModels.setAnnValue(ann, "slice", list.get(0));
            } else if (!singleSlice && existingSlice instanceof AnnotationNode single) {
                List<AnnotationNode> wrapped = new ArrayList<>();
                wrapped.add(single);
                AdaptModels.setAnnValue(ann, "slice", wrapped);
            }
        }

        if (rule.constants() != null) {
            List<AnnotationNode> constNodes = new ArrayList<>(rule.constants().size());
            for (CompatDescriptor.ConstantData cd : rule.constants()) {
                constNodes.add(buildConstantAnnotation(cd));
            }
            AdaptModels.setAnnValue(ann, "constant", constNodes);
        }

        if (rule.variableIndex() != null) {
            AdaptModels.setAnnValue(ann, "index", rule.variableIndex());
            if (rule.variableOrdinal() == null) {
                AdaptModels.removeAnnValue(ann, "ordinal");
            }
        }
        if (rule.variableOrdinal() != null) {
            AdaptModels.setAnnValue(ann, "ordinal", rule.variableOrdinal());
            if (rule.variableIndex() == null) {
                AdaptModels.removeAnnValue(ann, "index");
            }
        }

        if (rule.cancellable() != null) {
            AdaptModels.setAnnValue(ann, "cancellable", rule.cancellable());
        }
        if (rule.require() != null) {
            AdaptModels.setAnnValue(ann, "require", rule.require());
        }

        if (rule.localParams() != null && !rule.localParams().isEmpty()) {
            applyLocalParamOverrides(mn, rule.localParams());
        }

        AdaptModels.setAnnValue(ann, "remap", Boolean.FALSE);
        return ann;
    }

    private AnnotationNode buildAtAnnotation(CompatDescriptor.AtData ad, String defaultTargetOwnerMoj) {
        AnnotationNode node = new AnnotationNode(Opcodes.ASM9, AdaptModels.AT_DESC);
        AdaptModels.setAnnValue(node, "value", ad.value());
        if (ad.target() != null) {
            boolean fieldKind = "FIELD".equalsIgnoreCase(ad.value());
            AdaptModels.setAnnValue(node, "target", mapSelectorToInter(ad.target(), defaultTargetOwnerMoj, fieldKind));
        }
        if (ad.ordinal() != null) {
            AdaptModels.setAnnValue(node, "ordinal", ad.ordinal());
        }
        if (ad.opcode() != null) {
            AdaptModels.setAnnValue(node, "opcode", ad.opcode());
        }
        if (ad.shift() != null) {
            AdaptModels.setAnnValue(node, "shift", new String[]{AT_SHIFT_DESC, ad.shift().toUpperCase(Locale.ROOT)});
        }
        if (ad.by() != null) {
            AdaptModels.setAnnValue(node, "by", ad.by());
        }
        if (ad.slice() != null) {
            AdaptModels.setAnnValue(node, "slice", ad.slice());
        }
        if (ad.args() != null && !ad.args().isEmpty()) {
            List<String> mappedArgs = new ArrayList<>(ad.args().size());
            for (String a : ad.args()) {
                if (a.startsWith("class=")) {
                    mappedArgs.add("class=" + mapClassToInter(a.substring(6)));
                } else {
                    mappedArgs.add(a);
                }
            }
            AdaptModels.setAnnValue(node, "args", mappedArgs);
        }
        AdaptModels.setAnnValue(node, "remap", Boolean.FALSE);
        return node;
    }

    private AnnotationNode buildSliceAnnotation(CompatDescriptor.SliceData sd, String defaultTargetOwnerMoj) {
        AnnotationNode node = new AnnotationNode(Opcodes.ASM9, SLICE_DESC);
        if (sd.id() != null && !sd.id().isEmpty()) {
            AdaptModels.setAnnValue(node, "id", sd.id());
        }
        if (sd.from() != null) {
            AdaptModels.setAnnValue(node, "from", buildAtAnnotation(sd.from(), defaultTargetOwnerMoj));
        }
        if (sd.to() != null) {
            AdaptModels.setAnnValue(node, "to", buildAtAnnotation(sd.to(), defaultTargetOwnerMoj));
        }
        return node;
    }

    private AnnotationNode buildConstantAnnotation(CompatDescriptor.ConstantData cd) {
        AnnotationNode node = new AnnotationNode(Opcodes.ASM9, CONSTANT_DESC);
        if (cd.intValue() != null) AdaptModels.setAnnValue(node, "intValue", cd.intValue());
        if (cd.floatValue() != null) AdaptModels.setAnnValue(node, "floatValue", cd.floatValue());
        if (cd.longValue() != null) AdaptModels.setAnnValue(node, "longValue", cd.longValue());
        if (cd.doubleValue() != null) AdaptModels.setAnnValue(node, "doubleValue", cd.doubleValue());
        if (cd.stringValue() != null) AdaptModels.setAnnValue(node, "stringValue", cd.stringValue());
        if (cd.classValue() != null) {
            AdaptModels.setAnnValue(node, "classValue", Type.getObjectType(mapClassToInter(cd.classValue())));
        }
        if (cd.nullValue() != null) AdaptModels.setAnnValue(node, "nullValue", cd.nullValue());
        if (cd.ordinal() != null) AdaptModels.setAnnValue(node, "ordinal", cd.ordinal());
        if (cd.slice() != null) AdaptModels.setAnnValue(node, "slice", cd.slice());
        if (cd.expandZeroConditions() != null && !cd.expandZeroConditions().isEmpty()) {
            List<String[]> conds = new ArrayList<>();
            for (String c : cd.expandZeroConditions()) {
                conds.add(new String[]{CONSTANT_COND_DESC, c.toUpperCase(Locale.ROOT)});
            }
            AdaptModels.setAnnValue(node, "expandZeroConditions", conds);
        }
        return node;
    }

    private void applyLocalParamOverrides(MethodNode mn, List<CompatDescriptor.LocalParamData> overrides) {
        for (CompatDescriptor.LocalParamData lp : overrides) {
            int pIdx = lp.paramIndex();
            AnnotationNode localAnn = findParamAnnotation(mn, pIdx, AdaptModels.ME_LOCAL_DESC);
            if (localAnn == null) continue;
            if (lp.index() != null) {
                AdaptModels.setAnnValue(localAnn, "index", lp.index());
                if (lp.ordinal() == null) AdaptModels.removeAnnValue(localAnn, "ordinal");
            }
            if (lp.ordinal() != null) {
                AdaptModels.setAnnValue(localAnn, "ordinal", lp.ordinal());
                if (lp.index() == null) AdaptModels.removeAnnValue(localAnn, "index");
            }
        }
    }

    private static AnnotationNode findParamAnnotation(MethodNode mn, int paramIndex, String desc) {
        if (paramIndex < 0) return null;
        if (mn.visibleParameterAnnotations != null && paramIndex < mn.visibleParameterAnnotations.length
                && mn.visibleParameterAnnotations[paramIndex] != null) {
            for (AnnotationNode an : mn.visibleParameterAnnotations[paramIndex]) {
                if (desc.equals(an.desc)) return an;
            }
        }
        if (mn.invisibleParameterAnnotations != null && paramIndex < mn.invisibleParameterAnnotations.length
                && mn.invisibleParameterAnnotations[paramIndex] != null) {
            for (AnnotationNode an : mn.invisibleParameterAnnotations[paramIndex]) {
                if (desc.equals(an.desc)) return an;
            }
        }
        return null;
    }

    // ---- Rule 4: rename ----

    /**
     * Applies a {@code rename} rule ({@code class}, {@code method}, or {@code field}) across all
     * classes listed in {@code rule.scope()} that are currently resolvable. Returns the list of
     * scope classes that were NOT yet resolvable (so Phase 3 can retry after Forge mods load).
     */
    public List<String> applyRename(
            String adapterId,
            CompatDescriptor.RenameRule rule,
            List<String> targetScope,
            Set<String> modifiedInternals
    ) {
        List<String> unresolved = new ArrayList<>();
        String kind = rule.kind();
        String targetOwnerInter = rule.owner() != null ? mapClassToInter(rule.owner()) : null;
        String fromMapped = "class".equals(kind) ? mapClassToInter(rule.from()) : rule.from();
        String toMapped = "class".equals(kind) ? mapClassToInter(rule.to()) : rule.to();
        String descMapped = rule.desc() != null ? mapDescToInter(rule.desc(), "field".equals(kind)) : null;

        for (String rawScopeClass : targetScope) {
            String scopeInternal = mapClassToInter(rawScopeClass);
            byte[] bytes = loadClassBytes(scopeInternal);
            if (bytes == null) {
                unresolved.add(rawScopeClass);
                continue;
            }

            ClassNode probeCn = new ClassNode();
            new ClassReader(bytes).accept(probeCn, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            boolean mixinTargetingOwner = targetOwnerInter != null && isMixinTargeting(probeCn, targetOwnerInter);

            final boolean[] hit = new boolean[]{false};
            Remapper remapper = new Remapper() {
                @Override
                public String map(String internalName) {
                    if ("class".equals(kind) && fromMapped.equals(internalName)) {
                        hit[0] = true;
                        return toMapped;
                    }
                    return internalName;
                }

                @Override
                public String mapMethodName(String owner, String name, String descriptor) {
                    if ("method".equals(kind) && matchesOwner(owner, scopeInternal, targetOwnerInter, mixinTargetingOwner)) {
                        if (fromMapped.equals(name) && (descMapped == null || descMapped.equals(descriptor))) {
                            hit[0] = true;
                            return toMapped;
                        }
                    }
                    return name;
                }

                @Override
                public String mapFieldName(String owner, String name, String descriptor) {
                    if ("field".equals(kind) && matchesOwner(owner, scopeInternal, targetOwnerInter, mixinTargetingOwner)) {
                        if (fromMapped.equals(name) && (descMapped == null || descMapped.equals(descriptor))) {
                            hit[0] = true;
                            return toMapped;
                        }
                    }
                    return name;
                }
            };

            ClassNode rewritten = new ClassNode();
            new ClassReader(bytes).accept(new ClassRemapper(rewritten, remapper), 0);

            // Also update @Invoker / @Accessor string value when renaming a target member on a Mixin
            if (mixinTargetingOwner && ("method".equals(kind) || "field".equals(kind))) {
                String annDesc = "method".equals(kind) ? AdaptModels.INVOKER_DESC : AdaptModels.ACCESSOR_DESC;
                for (MethodNode mn : rewritten.methods) {
                    AnnotationNode genAnn = AdaptModels.findAnnotation(mn.visibleAnnotations, mn.invisibleAnnotations, annDesc);
                    if (genAnn != null) {
                        Object val = AdaptModels.getAnnValue(genAnn, "value");
                        if (fromMapped.equals(val)) {
                            AdaptModels.setAnnValue(genAnn, "value", toMapped);
                            AdaptModels.setAnnValue(genAnn, "remap", Boolean.FALSE);
                            hit[0] = true;
                        }
                    }
                }
            }

            if (hit[0]) {
                ClassWriter cw = new ClassWriter(0);
                rewritten.accept(cw);
                patchedClassesByDot.put(scopeInternal.replace('/', '.'), cw.toByteArray());
                modifiedInternals.add(scopeInternal);
                records.add(new RuleActionRecord(
                        adapterId, "rename", scopeInternal + " (" + kind + " " + fromMapped + " -> " + toMapped + ")",
                        "APPLIED", "renamed references/declarations in " + scopeInternal
                ));
                LOGGER.info("[ArtynisCompat] adapter={} rule=rename kind={} scope={} {} -> {} status=APPLIED",
                        adapterId, kind, scopeInternal, fromMapped, toMapped);
            } else {
                records.add(new RuleActionRecord(
                        adapterId, "rename", scopeInternal + " (" + kind + " " + fromMapped + " -> " + toMapped + ")",
                        "NOOP", "no matching " + kind + " symbol found in " + scopeInternal
                ));
                LOGGER.warn("[ArtynisCompat] adapter={} rule=rename kind={} scope={} {} -> {} status=NOOP",
                        adapterId, kind, scopeInternal, fromMapped, toMapped);
            }
        }
        return unresolved;
    }

    private static boolean matchesOwner(
            String owner,
            String scopeInternal,
            String targetOwnerInter,
            boolean mixinTargetingOwner
    ) {
        if (owner == null || targetOwnerInter == null) return false;
        if (targetOwnerInter.equals(owner)) return true;
        return mixinTargetingOwner && scopeInternal.equals(owner);
    }

    private boolean isMixinTargeting(ClassNode cn, String targetOwnerInter) {
        AnnotationNode mixinAnn = AdaptModels.findAnnotation(cn.visibleAnnotations, cn.invisibleAnnotations, AdaptModels.MIXIN_DESC);
        if (mixinAnn == null) return false;
        Object val = AdaptModels.getAnnValue(mixinAnn, "value");
        if (val instanceof List<?> list) {
            for (Object o : list) {
                if (o instanceof Type t && targetOwnerInter.equals(t.getInternalName())) return true;
            }
        }
        Object targets = AdaptModels.getAnnValue(mixinAnn, "targets");
        if (targets instanceof List<?> list) {
            for (Object o : list) {
                String s = mapClassToInter(String.valueOf(o));
                if (targetOwnerInter.equals(s)) return true;
            }
        }
        return false;
    }

    private String inferSingleTargetOwnerMoj(ClassNode cn) {
        if (mapper == null) return null;
        AnnotationNode mixinAnn = AdaptModels.findAnnotation(cn.visibleAnnotations, cn.invisibleAnnotations, AdaptModels.MIXIN_DESC);
        if (mixinAnn == null) return null;
        Object val = AdaptModels.getAnnValue(mixinAnn, "value");
        if (val instanceof List<?> list && list.size() == 1 && list.get(0) instanceof Type t) {
            return mapper.interToMoj(t.getInternalName());
        }
        Object targets = AdaptModels.getAnnValue(mixinAnn, "targets");
        if (targets instanceof List<?> list && list.size() == 1) {
            return mapper.interToMoj(normalizeInternal(String.valueOf(list.get(0))));
        }
        return null;
    }

    // ---- Mapping & byte lookup helpers ----

    public String mapClassToInter(String raw) {
        if (raw == null) return null;
        String norm = normalizeInternal(raw);
        return mapper != null ? mapper.mapClass(norm) : norm;
    }

    public String mapFieldToInter(String rawOwner, String rawField) {
        if (rawField == null || mapper == null) return rawField;
        String normOwner = normalizeInternal(rawOwner);
        String mojOwner = mapper.interToMoj(normOwner);
        return mapper.mapFieldNameWithFallback(mojOwner, rawField);
    }

    public String mapMethodSigToInter(String rawOwner, String rawMethodSig) {
        if (rawMethodSig == null) return null;
        int paren = rawMethodSig.indexOf('(');
        if (paren <= 0) return rawMethodSig;
        String name = rawMethodSig.substring(0, paren);
        String desc = rawMethodSig.substring(paren);
        if (mapper == null) return rawMethodSig;
        String normOwner = normalizeInternal(rawOwner);
        String mojOwner = mapper.interToMoj(normOwner);
        String mappedName = mapper.mapMethodNameWithFallback(mojOwner, name, desc);
        String mappedDesc = baseRemapper.mapMethodDesc(desc);
        return mappedName + mappedDesc;
    }

    private String mapDescToInter(String desc, boolean isField) {
        if (desc == null || baseRemapper == null) return desc;
        return isField ? baseRemapper.mapDesc(desc) : baseRemapper.mapMethodDesc(desc);
    }

    private String mapSelectorToInter(String selector, String defaultOwnerMoj, boolean isField) {
        if (selector == null || mapper == null) return selector;
        String s = selector.trim();
        if (s.startsWith("L") && s.contains(";")) {
            int semi = s.indexOf(';');
            String rawOwner = normalizeInternal(s.substring(1, semi));
            String interOwner = mapper.mapClass(rawOwner);
            String mojOwner = mapper.interToMoj(interOwner);
            String rest = s.substring(semi + 1);
            if (rest.isEmpty()) {
                return "L" + interOwner + ";";
            }
            int paren = rest.indexOf('(');
            int colon = rest.indexOf(':');
            if (!isField && paren >= 0 && (colon < 0 || paren < colon)) {
                String mName = rest.substring(0, paren);
                String mDesc = rest.substring(paren);
                String mappedName = mapper.mapMethodNameWithFallback(mojOwner, mName, mDesc);
                String mappedDesc = baseRemapper.mapMethodDesc(mDesc);
                return "L" + interOwner + ";" + mappedName + mappedDesc;
            }
            if (colon >= 0) {
                String fName = rest.substring(0, colon);
                String fDesc = rest.substring(colon + 1);
                String mappedName = mapper.mapFieldNameWithFallback(mojOwner, fName);
                String mappedDesc = baseRemapper.mapDesc(fDesc);
                return "L" + interOwner + ";" + mappedName + ":" + mappedDesc;
            }
            String mapped = isField
                    ? mapper.mapFieldNameWithFallback(mojOwner, rest)
                    : mapper.mapMethodNameWithFallback(mojOwner, rest, null);
            return "L" + interOwner + ";" + mapped;
        }
        int paren = s.indexOf('(');
        if (!isField && paren > 0) {
            String mName = s.substring(0, paren);
            String mDesc = s.substring(paren);
            String mappedName = mapper.mapMethodNameWithFallback(defaultOwnerMoj, mName, mDesc);
            String mappedDesc = baseRemapper.mapMethodDesc(mDesc);
            return mappedName + mappedDesc;
        }
        return s;
    }

    private byte[] loadClassBytes(String internalName) {
        String dot = internalName.replace('/', '.');
        byte[] b = patchedClassesByDot.get(dot);
        if (b != null) return b;
        return byteSource != null ? byteSource.findClassBytes(internalName) : null;
    }

    private static boolean hasAnyInjectorAnnotation(MethodNode mn) {
        for (AnnotationNode an : AdaptModels.allAnnotations(mn)) {
            if (AdaptModels.MIXIN_ANNS.containsKey(an.desc)) return true;
        }
        return false;
    }

    private static AnnotationNode findFirstMatchingInjector(MethodNode mn, String wantedAnnDesc) {
        for (AnnotationNode an : AdaptModels.allAnnotations(mn)) {
            if (!AdaptModels.MIXIN_ANNS.containsKey(an.desc)) continue;
            if (wantedAnnDesc != null && !annotationMatches(an.desc, wantedAnnDesc)) continue;
            return an;
        }
        return null;
    }

    private static boolean annotationMatches(String actualDesc, String wantedDesc) {
        if (actualDesc.equals(wantedDesc)) return true;
        return (AdaptModels.ME_WRAP_COND_V1_DESC.equals(actualDesc) && AdaptModels.ME_WRAP_COND_V2_DESC.equals(wantedDesc))
                || (AdaptModels.ME_WRAP_COND_V2_DESC.equals(actualDesc) && AdaptModels.ME_WRAP_COND_V1_DESC.equals(wantedDesc));
    }

    static boolean isValidInjectorAnnotationSpec(String raw) {
        String desc = resolveAnnotationDesc(raw);
        return desc != null && AdaptModels.MIXIN_ANNS.containsKey(desc);
    }

    private static String resolveAnnotationDesc(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String trimmed = raw.trim();
        if (trimmed.startsWith("L") && trimmed.endsWith(";")) return trimmed;
        return SHORT_ANN_TO_DESC.get(trimmed.toLowerCase(Locale.ROOT));
    }

    private static boolean resolveClassDefaultRemap(ClassNode cn, boolean configDefault) {
        AnnotationNode mixinAnn = AdaptModels.findAnnotation(cn.visibleAnnotations, cn.invisibleAnnotations, AdaptModels.MIXIN_DESC);
        if (mixinAnn != null) {
            Boolean r = (Boolean) AdaptModels.getAnnValue(mixinAnn, "remap");
            if (r != null) return r;
        }
        return configDefault;
    }

    private static void collectConfigSection(JsonObject obj, String key, List<String> out) {
        if (!obj.has(key) || !obj.get(key).isJsonArray()) return;
        for (JsonElement el : obj.getAsJsonArray(key)) {
            if (el.isJsonPrimitive()) {
                String s = el.getAsString().trim();
                if (!s.isEmpty()) out.add(s);
            }
        }
    }

    private MixinRefmapEntry resolveOrDiscoverRefmapEntry(String mixinInternal) {
        MixinRefmapEntry existing = refmapByMixin.get(mixinInternal);
        if (existing != null) {
            return existing;
        }
        ClassLoader cl = (byteSource != null && byteSource.backingClassLoader() != null)
                ? byteSource.backingClassLoader()
                : indexedClassLoader;
        if (cl != null) {
            try {
                java.net.URL clsUrl = cl.getResource(mixinInternal + ".class");
                Path container = resolveContainerFromResourceUrl(clsUrl, mixinInternal + ".class");
                if (container != null && scannedRefmapContainers.add(container)) {
                    indexAllMixinConfigsInContainer(container);
                }
            } catch (Throwable t) {
                LOGGER.debug("[ArtynisCompat] Lazy refmap discovery failed for {}: {}", mixinInternal, t.toString());
            }
        }
        return refmapByMixin.getOrDefault(
                mixinInternal, new MixinRefmapEntry(AdaptModels.Refmap.empty(), true)
        );
    }

    private void indexAllMixinConfigsInContainer(Path container) {
        if (Files.isRegularFile(container)) {
            try (java.util.zip.ZipFile zf = new java.util.zip.ZipFile(container.toFile())) {
                java.util.Enumeration<? extends java.util.zip.ZipEntry> en = zf.entries();
                while (en.hasMoreElements()) {
                    java.util.zip.ZipEntry ze = en.nextElement();
                    if (ze.isDirectory()) continue;
                    String name = ze.getName();
                    if (!name.endsWith(".json") || name.startsWith("assets/") || name.startsWith("data/") || name.startsWith("META-INF/")) {
                        continue;
                    }
                    if (ze.getSize() > 262_144) continue;
                    String txt;
                    try (InputStream is = zf.getInputStream(ze)) {
                        txt = new String(is.readAllBytes(), StandardCharsets.UTF_8);
                    }
                    indexSingleConfigInContainer(txt, rmNorm -> {
                        java.util.zip.ZipEntry rme = zf.getEntry(rmNorm);
                        if (rme == null || rme.isDirectory()) return null;
                        try (InputStream rmis = zf.getInputStream(rme)) {
                            return new String(rmis.readAllBytes(), StandardCharsets.UTF_8);
                        } catch (Exception e) {
                            return null;
                        }
                    });
                }
            } catch (Exception e) {
                LOGGER.debug("[ArtynisCompat] Failed scanning jar container {} for refmaps: {}", container, e.toString());
            }
        } else if (Files.isDirectory(container)) {
            try (java.util.stream.Stream<Path> walk = Files.walk(container, 3)) {
                List<Path> jsons = walk.filter(Files::isRegularFile)
                        .filter(p -> p.getFileName().toString().endsWith(".json"))
                        .toList();
                for (Path jp : jsons) {
                    String rel = container.relativize(jp).toString().replace('\\', '/');
                    if (rel.startsWith("assets/") || rel.startsWith("data/") || rel.startsWith("META-INF/")) continue;
                    String txt = Files.readString(jp, StandardCharsets.UTF_8);
                    indexSingleConfigInContainer(txt, rmNorm -> {
                        Path rmp = container.resolve(rmNorm);
                        if (!Files.isRegularFile(rmp)) return null;
                        try {
                            return Files.readString(rmp, StandardCharsets.UTF_8);
                        } catch (Exception e) {
                            return null;
                        }
                    });
                }
            } catch (Exception e) {
                LOGGER.debug("[ArtynisCompat] Failed scanning dir container {} for refmaps: {}", container, e.toString());
            }
        }
    }

    private void indexSingleConfigInContainer(String cfgText, java.util.function.Function<String, String> colocatedReader) {
        try {
            JsonElement el = JsonParser.parseString(cfgText);
            if (!el.isJsonObject()) return;
            JsonObject cfgObj = el.getAsJsonObject();
            if (!cfgObj.has("package") || !cfgObj.get("package").isJsonPrimitive()) return;
            if (!cfgObj.has("mixins") && !cfgObj.has("client") && !cfgObj.has("server")) return;
            String pkg = cfgObj.get("package").getAsString().replace('.', '/');
            boolean defaultRemap = !cfgObj.has("remap") || !cfgObj.get("remap").isJsonPrimitive()
                    || cfgObj.get("remap").getAsBoolean();
            AdaptModels.Refmap refmap = AdaptModels.Refmap.empty();
            if (cfgObj.has("refmap") && cfgObj.get("refmap").isJsonPrimitive()) {
                String rmPath = cfgObj.get("refmap").getAsString().trim();
                String normRm = rmPath.startsWith("/") ? rmPath.substring(1) : rmPath;
                if (!normRm.isEmpty()) {
                    String rmText = colocatedReader.apply(normRm);
                    if (rmText != null) {
                        refmap = AdaptModels.Refmap.parse(rmText);
                    }
                }
            }
            List<String> relMixins = new ArrayList<>();
            collectConfigSection(cfgObj, "mixins", relMixins);
            collectConfigSection(cfgObj, "client", relMixins);
            collectConfigSection(cfgObj, "server", relMixins);
            MixinRefmapEntry entry = new MixinRefmapEntry(refmap, defaultRemap);
            for (String rel : relMixins) {
                String internal = (pkg.isEmpty() ? "" : pkg + "/") + rel.replace('.', '/');
                refmapByMixin.putIfAbsent(internal, entry);
            }
        } catch (Throwable t) {
            LOGGER.debug("Non-fatal resource/cache lookup fallback: {}", t.toString());
        }
    }

    private static Path resolveContainerFromResourceUrl(java.net.URL url, String resourceEntry) {
        if (url == null) return null;
        try {
            String spec = url.toString();
            if (spec.startsWith("jar:")) {
                String inner = spec.substring(4);
                int bang = inner.indexOf("!/");
                if (bang > 0) {
                    inner = inner.substring(0, bang);
                }
                java.net.URI uri = java.net.URI.create(inner);
                if ("file".equalsIgnoreCase(uri.getScheme())) {
                    return Path.of(uri).toAbsolutePath().normalize();
                }
            } else if ("file".equalsIgnoreCase(url.getProtocol())) {
                Path full = Path.of(url.toURI()).toAbsolutePath().normalize();
                int depth = resourceEntry.split("/").length;
                Path cur = full;
                for (int i = 0; i < depth && cur != null; i++) {
                    cur = cur.getParent();
                }
                return cur;
            }
        } catch (Throwable t) {
            LOGGER.debug("Non-fatal resource/cache lookup fallback: {}", t.toString());
        }
        return null;
    }

    private static String readTextFromUrlOrClasspath(java.net.URL url, ClassLoader cl, String fallbackPath) {
        if (url != null) {
            try {
                java.net.URLConnection urlConnection = url.openConnection();
                urlConnection.setUseCaches(false);
                try (InputStream is = urlConnection.getInputStream()) {
                    return new String(is.readAllBytes(), StandardCharsets.UTF_8);
                }
            } catch (Throwable t) {
                LOGGER.debug("Colocated resource probe fallback: {}", t.toString());
            }
        }
        return readTextResource(cl, fallbackPath);
    }

    private static String readColocatedTextResource(java.net.URL anchorUrl, ClassLoader cl, String relPath) {
        String norm = relPath.startsWith("/") ? relPath.substring(1) : relPath;
        if (anchorUrl != null) {
            try {
                String spec = anchorUrl.toString();
                int bang = spec.indexOf("!/");
                if (spec.startsWith("jar:") && bang > 0) {
                    java.net.URL sib = new java.net.URL(spec.substring(0, bang + 2) + norm);
                    java.net.URLConnection sibConnection = sib.openConnection();
                    sibConnection.setUseCaches(false);
                    try (InputStream is = sibConnection.getInputStream()) {
                        return new String(is.readAllBytes(), StandardCharsets.UTF_8);
                    }
                } else if ("file".equalsIgnoreCase(anchorUrl.getProtocol())) {
                    Path anchorFile = Path.of(anchorUrl.toURI()).toAbsolutePath().normalize();
                    Path parent = anchorFile.getParent();
                    if (parent != null && Files.isRegularFile(parent.resolve(norm))) {
                        return Files.readString(parent.resolve(norm), StandardCharsets.UTF_8);
                    }
                }
            } catch (Throwable t) {
                LOGGER.debug("Colocated resource probe fallback: {}", t.toString());
            }
        }
        return readTextResource(cl, norm);
    }

    private static String readTextResource(ClassLoader cl, String path) {
        String norm = path.startsWith("/") ? path.substring(1) : path;
        try (InputStream is = cl.getResourceAsStream(norm)) {
            if (is == null) return null;
            return new String(is.readAllBytes(), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            LOGGER.debug("[ArtynisCompat] Failed reading resource {}: {}", norm, t.toString());
            return null;
        }
    }

    private static void markHandlerCompatRetargeted(MethodNode mn, String injectorAnnDesc) {
        if (mn == null || injectorAnnDesc == null) return;
        AnnotationNode existing = AdaptModels.findAnnotation(null, mn.invisibleAnnotations, COMPAT_RETARGETED_DESC);
        if (existing == null) {
            AnnotationNode marker = new AnnotationNode(Opcodes.ASM9, COMPAT_RETARGETED_DESC);
            List<String> descs = new ArrayList<>();
            descs.add(injectorAnnDesc);
            AdaptModels.setAnnValue(marker, "value", descs);
            AdaptModels.addAnnotation(mn, marker, false);
        } else {
            Object cur = AdaptModels.getAnnValue(existing, "value");
            List<String> descs = new ArrayList<>();
            if (cur instanceof List<?> list) {
                for (Object o : list) {
                    if (o instanceof String s && !descs.contains(s)) descs.add(s);
                }
            }
            if (!descs.contains(injectorAnnDesc)) {
                descs.add(injectorAnnDesc);
            }
            AdaptModels.setAnnValue(existing, "value", descs);
        }
    }

    public static boolean isCompatRetargetedInjector(MethodNode mn, String injectorAnnDesc) {
        if (mn == null || injectorAnnDesc == null || mn.invisibleAnnotations == null) return false;
        AnnotationNode existing = AdaptModels.findAnnotation(null, mn.invisibleAnnotations, COMPAT_RETARGETED_DESC);
        if (existing == null) return false;
        Object cur = AdaptModels.getAnnValue(existing, "value");
        if (cur instanceof List<?> list) {
            for (Object o : list) {
                if (injectorAnnDesc.equals(o)) return true;
            }
        }
        return false;
    }

    public static String normalizeInternal(String name) {
        String s = name.trim();
        if (s.startsWith("L") && s.endsWith(";") && s.length() > 2) {
            s = s.substring(1, s.length() - 1);
        }
        return s.replace('.', '/');
    }
}
