package io.github.lijiahua1024.rotcennoc.kernel.patch;

import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.kernel.remap.SrgToIntermediaryMapper;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.Remapper;
import org.objectweb.asm.tree.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Core bytecode patch engine applying Forge 47.4.32 source patches, Access Transformers,
 * JS coremods, RuntimeEnumExtender, and ObjectHolderDefinalize onto Fabric vanilla
 * Intermediary classes strictly according to D7, D8, D16, and D17.
 */
public final class PatchEngine {
    public static final Logger LOGGER = LoggerFactory.getLogger("artynis-patch-engine");
    public static final String LAMBDA_PREFIX = "artynis$forge$";

    public record TransformResult(boolean changed, boolean needsComputeFrames) {}

    private final PatchManifest manifest;
    private final SrgToIntermediaryMapper mapper;
    private final Remapper remapper;
    private final FmlBytecodeTransforms fmlTransforms;
    private final Map<String, List<PatchManifest.AccessTransformerEntry>> extraAtsByInterClass;
    private final List<ForgeCoreModRunner.CoreModSource> extraCoreModSources;
    private final Set<String> handwrittenMixinMethodKeys;
    private final Map<String, ClassNode> remappedForgeClasses = new HashMap<>();
    private final Map<String, Map<String, MethodNode>> remappedCoreModVanillaMethods = new HashMap<>();
    private final Map<String, List<FieldNode>> remappedCoreModAddedFields = new HashMap<>();
    private final Map<String, List<String>> remappedCoreModAddedInterfaces = new HashMap<>();
    private final Map<String, Integer> remappedCoreModClassAccess = new HashMap<>();
    private final Set<String> externalCoreModTargetInterClasses = new HashSet<>();
    private final Set<String> targetInterClasses = new LinkedHashSet<>();
    private final Map<String, List<String>> addedNestMembers = new HashMap<>();

    public PatchEngine(PatchManifest manifest, SrgToIntermediaryMapper mapper, Remapper remapper) throws IOException {
        this(manifest, mapper, remapper, Collections.emptyMap(), List.of(), Collections.emptySet());
    }

    public PatchEngine(
            PatchManifest manifest,
            SrgToIntermediaryMapper mapper,
            Remapper remapper,
            Map<String, List<PatchManifest.AccessTransformerEntry>> extraAtsByInterClass,
            List<ForgeCoreModRunner.CoreModSource> extraCoreModSources
    ) throws IOException {
        this(manifest, mapper, remapper, extraAtsByInterClass, extraCoreModSources, Collections.emptySet());
    }

    public PatchEngine(
            PatchManifest manifest,
            SrgToIntermediaryMapper mapper,
            Remapper remapper,
            Map<String, List<PatchManifest.AccessTransformerEntry>> extraAtsByInterClass,
            List<ForgeCoreModRunner.CoreModSource> extraCoreModSources,
            Set<String> handwrittenMixinMethodKeys
    ) throws IOException {
        this.manifest = manifest;
        this.mapper = mapper;
        this.remapper = remapper;
        this.fmlTransforms = new FmlBytecodeTransforms();
        this.extraAtsByInterClass = extraAtsByInterClass != null ? extraAtsByInterClass : Collections.emptyMap();
        this.extraCoreModSources = extraCoreModSources != null ? extraCoreModSources : List.of();
        this.handwrittenMixinMethodKeys = handwrittenMixinMethodKeys != null
                ? Set.copyOf(handwrittenMixinMethodKeys)
                : Collections.emptySet();
        loadRemappedClassesAndCoreMods();
    }

    private void loadRemappedClassesAndCoreMods() throws IOException {
        long t0 = System.currentTimeMillis();
        targetInterClasses.addAll(manifest.allTargetInterClasses());
        targetInterClasses.addAll(extraAtsByInterClass.keySet());

        // Forge-added nested classes share private members with their top-level host. The JVM
        // only allows that when the host lists them in NestMembers, even if nothing else changes.
        for (PatchManifest.AddedClassEntry ac : manifest.addedClasses()) {
            int dollar = ac.inter().indexOf('$');
            if (dollar < 0) continue;
            String host = ac.inter().substring(0, dollar);
            addedNestMembers.computeIfAbsent(host, k -> new ArrayList<>()).add(ac.inter());
        }
        targetInterClasses.addAll(addedNestMembers.keySet());

        // Dynamically discover all vanilla ObjectHolderDefinalize target classes via Forge's own plugin (D17)
        int dynamicObjHolders = 0;
        for (String moj : mapper.allKnownMojClasses()) {
            if (fmlTransforms.handlesObjectHolder(moj)) {
                targetInterClasses.add(mapper.mapClass(moj));
                dynamicObjHolders++;
            }
        }

        // Load and initialize Forge + external mod JS coremods directly from META-INF/coremods.json
        List<ForgeCoreModRunner.CoreModSource> allCoreModSources = new ArrayList<>();
        allCoreModSources.add(new ForgeCoreModRunner.CoreModSource("forge", KernelConfig.forgeUniversalJar()));
        allCoreModSources.addAll(extraCoreModSources);

        try (ForgeCoreModRunner coreModRunner = new ForgeCoreModRunner(allCoreModSources)) {
            Set<String> coreModMojClasses = coreModRunner.targetMojClasses();
            for (String moj : coreModMojClasses) {
                String inter = mapper.mapClass(moj);
                targetInterClasses.add(inter);
                for (ForgeCoreModRunner.LoadedTransformer lt : coreModRunner.transformersForClass(moj)) {
                    if (!lt.coreModId().startsWith("forge:")) {
                        externalCoreModTargetInterClasses.add(inter);
                    }
                }
            }

            Set<String> neededForgeMoj = new LinkedHashSet<>();
            for (PatchManifest.ClassPatch cp : manifest.classesByInter().values()) {
                neededForgeMoj.add(cp.moj());
            }
            neededForgeMoj.addAll(coreModMojClasses);

            Map<String, ClassNode> srgForgeNodes = new HashMap<>();
            try (ZipFile zf = new ZipFile(KernelConfig.forgeClientJar().toFile())) {
                for (String moj : neededForgeMoj) {
                    ZipEntry ze = zf.getEntry(moj + ".class");
                    if (ze == null) continue;
                    byte[] raw;
                    try (InputStream is = zf.getInputStream(ze)) {
                        raw = is.readAllBytes();
                    }
                    ClassNode srgCn = new ClassNode();
                    new ClassReader(raw).accept(srgCn, 0);
                    srgForgeNodes.put(moj, srgCn);
                }
            }

            // Prepare zero-decompilation-noise coremodded vanilla methods for every coremod target class
            int coreModVanillaMethodCount = 0;
            Map<String, byte[]> vanillaSrgBytes = loadSelectedSrgBytes(coreModMojClasses);
            for (String moj : coreModMojClasses) {
                byte[] vb = vanillaSrgBytes.get(moj);
                if (vb == null) continue;
                ClassNode vOrig = new ClassNode();
                new ClassReader(vb).accept(vOrig, 0);
                ClassNode vWork = new ClassNode();
                new ClassReader(vb).accept(vWork, 0);

                // Temporarily inject Forge-added getter headers and sync field access so ASMAPI.redirectFieldToMethod
                // resolves Forge getters (e.g. getFluid, getModifiedClimateSettings) cleanly on un-decompiled vanilla bytecode
                ClassNode fOrig = srgForgeNodes.get(moj);
                Set<String> addedStubSigs = new HashSet<>();
                if (fOrig != null) {
                    Map<String, FieldNode> fFields = new HashMap<>();
                    for (FieldNode fn : fOrig.fields) fFields.put(fn.name, fn);
                    for (FieldNode vfn : vWork.fields) {
                        FieldNode ffn = fFields.get(vfn.name);
                        if (ffn != null) vfn.access = ffn.access;
                    }
                    Set<String> vMethodSigs = new HashSet<>();
                    for (MethodNode mn : vWork.methods) vMethodSigs.add(mn.name + mn.desc);
                    for (MethodNode fmn : fOrig.methods) {
                        String sig = fmn.name + fmn.desc;
                        if (!vMethodSigs.contains(sig)) {
                            vWork.methods.add(cloneMethod(fmn, fmn.name));
                            addedStubSigs.add(sig);
                        }
                    }
                }

                // External mod METHOD coremods targeting methods already replaced/added by Forge in
                // manifest.json will run against the real Forge ClassNode in srgForgeNodes below;
                // skip them on unpatched vanilla bytecode so they never fail on vanilla/Forge diffs.
                Set<String> skipExtMethodSigs = Collections.emptySet();
                PatchManifest.ClassPatch manifestCp = manifest.classesByInter().get(mapper.mapClass(moj));
                if (manifestCp != null && !manifestCp.methods().isEmpty()) {
                    skipExtMethodSigs = new HashSet<>();
                    for (PatchManifest.MethodEntry me : manifestCp.methods()) {
                        if (("replace".equals(me.action()) || "add".equals(me.action()))
                                && !"coremod".equals(me.source())) {
                            skipExtMethodSigs.add(me.srg() + me.descMoj());
                        }
                    }
                }

                coreModRunner.transformSrgClass(vWork, skipExtMethodSigs);
                if (!addedStubSigs.isEmpty()) {
                    vWork.methods.removeIf(mn -> addedStubSigs.contains(mn.name + mn.desc));
                }

                Map<String, MethodNode> origBySig = new HashMap<>();
                for (MethodNode mn : vOrig.methods) origBySig.put(mn.name + mn.desc, mn);
                Set<String> origFieldKeys = new HashSet<>();
                for (FieldNode fn : vOrig.fields) origFieldKeys.add(fn.name + ":" + fn.desc);

                Set<String> changedSrgSigs = new LinkedHashSet<>();
                for (MethodNode mn : vWork.methods) {
                    String sig = mn.name + mn.desc;
                    MethodNode orig = origBySig.get(sig);
                    if (orig == null || !methodInsnsIdentical(orig, mn)) {
                        changedSrgSigs.add(sig);
                    }
                }
                List<String> addedSrgFieldKeys = new ArrayList<>();
                for (FieldNode fn : vWork.fields) {
                    String fk = fn.name + ":" + fn.desc;
                    if (!origFieldKeys.contains(fk)) {
                        addedSrgFieldKeys.add(fk);
                    }
                }
                Set<String> origIfaces = vOrig.interfaces != null ? new HashSet<>(vOrig.interfaces) : Collections.emptySet();
                List<String> addedSrgIfaces = new ArrayList<>();
                if (vWork.interfaces != null) {
                    for (String iface : vWork.interfaces) {
                        if (!origIfaces.contains(iface)) {
                            addedSrgIfaces.add(iface);
                        }
                    }
                }
                boolean classAccessChanged = vWork.access != vOrig.access;

                if (!changedSrgSigs.isEmpty() || !addedSrgFieldKeys.isEmpty() || !addedSrgIfaces.isEmpty() || classAccessChanged) {
                    ClassNode remappedVanilla = remapClassNode(vWork);
                    if (!changedSrgSigs.isEmpty()) {
                        Map<String, MethodNode> changedInter = new LinkedHashMap<>();
                        for (String sig : changedSrgSigs) {
                            int p = sig.indexOf('(');
                            String srgName = sig.substring(0, p);
                            String srgDesc = sig.substring(p);
                            String interName = remapper.mapMethodName(moj, srgName, srgDesc);
                            String interDesc = remapper.mapMethodDesc(srgDesc);
                            MethodNode rm = findMethod(remappedVanilla, interName, interDesc);
                            if (rm != null) {
                                changedInter.put(interName + interDesc, rm);
                                coreModVanillaMethodCount++;
                            }
                        }
                        if (!changedInter.isEmpty()) {
                            remappedCoreModVanillaMethods.put(remappedVanilla.name, changedInter);
                        }
                    }
                    if (!addedSrgFieldKeys.isEmpty()) {
                        List<FieldNode> addedInterFields = new ArrayList<>();
                        for (String fk : addedSrgFieldKeys) {
                            int c = fk.indexOf(':');
                            String srgFName = fk.substring(0, c);
                            String srgFDesc = fk.substring(c + 1);
                            String interFName = remapper.mapFieldName(moj, srgFName, srgFDesc);
                            String interFDesc = remapper.mapDesc(srgFDesc);
                            FieldNode rfn = findField(remappedVanilla, interFName, interFDesc);
                            if (rfn != null) {
                                addedInterFields.add(rfn);
                            }
                        }
                        if (!addedInterFields.isEmpty()) {
                            remappedCoreModAddedFields.put(remappedVanilla.name, addedInterFields);
                        }
                    }
                    if (!addedSrgIfaces.isEmpty()) {
                        List<String> addedInterIfaces = new ArrayList<>(addedSrgIfaces.size());
                        for (String srgIface : addedSrgIfaces) {
                            addedInterIfaces.add(remapper.mapType(srgIface));
                        }
                        remappedCoreModAddedInterfaces.put(remappedVanilla.name, addedInterIfaces);
                    }
                    if (classAccessChanged) {
                        remappedCoreModClassAccess.put(remappedVanilla.name, remappedVanilla.access);
                    }
                }
            }

            // Apply coremods to Forge SRG ClassNodes before remapping to Intermediary
            for (Map.Entry<String, ClassNode> e : srgForgeNodes.entrySet()) {
                ClassNode srgCn = e.getValue();
                if (coreModMojClasses.contains(e.getKey())) {
                    coreModRunner.transformSrgClass(srgCn);
                }
                ClassNode remapped = remapClassNode(srgCn);
                remappedForgeClasses.put(remapped.name, remapped);
            }

            LOGGER.info("Loaded {} remapped Forge classes, {} coremod-patched vanilla methods ({} target classes), {} dynamic ObjectHolder classes in {}ms",
                    remappedForgeClasses.size(), coreModVanillaMethodCount, coreModMojClasses.size(),
                    dynamicObjHolders, System.currentTimeMillis() - t0);
        }
    }

    private Map<String, byte[]> loadSelectedSrgBytes(Set<String> mojClasses) throws IOException {
        Map<String, byte[]> out = new HashMap<>();
        Path[] jars = new Path[]{KernelConfig.vanillaSrgClientJar(), KernelConfig.vanillaSrgServerJar()};
        for (Path jar : jars) {
            if (jar == null || !Files.exists(jar)) continue;
            try (ZipFile zf = new ZipFile(jar.toFile())) {
                for (String moj : mojClasses) {
                    if (out.containsKey(moj)) continue;
                    ZipEntry ze = zf.getEntry(moj + ".class");
                    if (ze == null) continue;
                    try (InputStream is = zf.getInputStream(ze)) {
                        out.put(moj, is.readAllBytes());
                    }
                }
            }
        }
        return out;
    }

    private ClassNode remapClassNode(ClassNode srgNode) {
        ClassNode out = new ClassNode();
        srgNode.accept(new ClassRemapper(out, remapper) {
            @Override
            protected org.objectweb.asm.MethodVisitor createMethodRemapper(org.objectweb.asm.MethodVisitor mv) {
                return new org.objectweb.asm.commons.MethodRemapper(mv, remapper) {
                    @Override
                    public void visitInvokeDynamicInsn(String name, String descriptor, Handle bsm, Object... bsmArgs) {
                        if ("java/lang/invoke/LambdaMetafactory".equals(bsm.getOwner())
                                && bsmArgs != null && bsmArgs.length >= 1 && bsmArgs[0] instanceof org.objectweb.asm.Type samType) {
                            org.objectweb.asm.Type retType = org.objectweb.asm.Type.getReturnType(descriptor);
                            if (retType.getSort() == org.objectweb.asm.Type.OBJECT) {
                                String samOwner = retType.getInternalName();
                                String mappedName = remapper.mapMethodName(samOwner, name, samType.getDescriptor());
                                if (mappedName.equals(name) && bsmArgs.length >= 3 && bsmArgs[2] instanceof org.objectweb.asm.Type instType) {
                                    mappedName = remapper.mapMethodName(samOwner, name, instType.getDescriptor());
                                }
                                super.visitInvokeDynamicInsn(mappedName, descriptor, bsm, bsmArgs);
                                return;
                            }
                        }
                        super.visitInvokeDynamicInsn(name, descriptor, bsm, bsmArgs);
                    }
                };
            }
        });
        return out;
    }

    public PatchManifest manifest() { return manifest; }
    public SrgToIntermediaryMapper mapper() { return mapper; }
    public Remapper remapper() { return remapper; }
    public ClassNode getRemappedForgeClass(String interInternalName) { return remappedForgeClasses.get(interInternalName); }

    public MethodNode getExpectedMethodNode(String interClassName, String interMethodName, String interDesc, String source) {
        if ("coremod".equals(source)) {
            Map<String, MethodNode> cmMap = remappedCoreModVanillaMethods.get(interClassName);
            if (cmMap != null) {
                MethodNode mn = cmMap.get(interMethodName + interDesc);
                if (mn != null) return mn;
            }
        }
        ClassNode forge = remappedForgeClasses.get(interClassName);
        if (forge != null) {
            MethodNode mn = findMethod(forge, interMethodName, interDesc);
            if (mn != null) return mn;
        }
        Map<String, MethodNode> cmMap = remappedCoreModVanillaMethods.get(interClassName);
        return cmMap != null ? cmMap.get(interMethodName + interDesc) : null;
    }

    public Set<String> targetInternalClasses() {
        return Collections.unmodifiableSet(targetInterClasses);
    }

    /**
     * Transforms the given vanilla Intermediary ClassNode in-place according to manifest.json
     * plus D17 coremods, RuntimeEnumExtender, and ObjectHolderDefinalize.
     */
    public TransformResult transformClassNode(ClassNode target) {
        boolean changed = false;
        boolean needsComputeFrames = false;
        String interName = target.name;
        PatchManifest.ClassPatch cp = manifest.classesByInter().get(interName);
        Map<String, MethodNode> cmVanillaMethods = remappedCoreModVanillaMethods.get(interName);
        Set<String> handledMethodSigs = new HashSet<>();

        List<String> nestMembers = addedNestMembers.get(interName);
        if (nestMembers != null) {
            if (target.nestMembers == null) target.nestMembers = new ArrayList<>();
            for (String member : nestMembers) {
                if (!target.nestMembers.contains(member)) {
                    target.nestMembers.add(member);
                    changed = true;
                }
            }
        }

        if (cp != null) {
            ClassNode forge = remappedForgeClasses.get(interName);

            // 1. Class-level access widening (never narrow)
            if (cp.forgeAccess() != null) {
                int merged = mergeClassAccess(target.access, cp.forgeAccess());
                if (merged != target.access) {
                    target.access = merged;
                    changed = true;
                }
            }

            // 2. Superclass change (5 CapabilityProvider / PartEntity classes)
            if (cp.superChange() != null && "replace".equals(cp.superChange().action())) {
                if (forge == null) throw new IllegalStateException("Missing remapped Forge ClassNode for " + interName);
                target.superName = forge.superName;
                if (forge.signature != null) {
                    target.signature = forge.signature;
                }
                changed = true;
            } else if (cp.copySignature() && forge != null && forge.signature != null && !hasConflictingChangedField(cp)) {
                target.signature = forge.signature;
                changed = true;
            }

            // 3. Added interfaces (preserve all vanilla interfaces)
            for (PatchManifest.InterfaceEntry ie : cp.addedInterfaces()) {
                if ("add".equals(ie.action())) {
                    if (target.interfaces == null) target.interfaces = new ArrayList<>();
                    if (!target.interfaces.contains(ie.inter())) {
                        target.interfaces.add(ie.inter());
                        changed = true;
                    }
                }
            }

            // 4. Merge InnerClasses metadata from Forge so newly referenced inner classes stay valid
            if (forge != null && forge.innerClasses != null && !forge.innerClasses.isEmpty()) {
                if (target.innerClasses == null) target.innerClasses = new ArrayList<>();
                Set<String> existingInners = new HashSet<>();
                for (InnerClassNode icn : target.innerClasses) existingInners.add(icn.name);
                for (InnerClassNode ficn : forge.innerClasses) {
                    if (existingInners.add(ficn.name)) {
                        target.innerClasses.add(new InnerClassNode(ficn.name, ficn.outerName, ficn.innerName, ficn.access));
                        changed = true;
                    }
                }
            }

            // 5. Added fields
            for (PatchManifest.FieldEntry fe : cp.addedFields()) {
                if (!"add".equals(fe.action())) continue;
                if (forge == null) throw new IllegalStateException("Missing remapped Forge ClassNode for " + interName);
                FieldNode forgeField = findField(forge, fe.inter(), fe.forgeDescInter());
                if (forgeField == null) {
                    throw new IllegalStateException("Missing added field in Forge class " + interName + ": " + fe.inter() + ":" + fe.forgeDescInter());
                }
                if (findField(target, fe.inter(), fe.forgeDescInter()) == null) {
                    target.fields.add(cloneField(forgeField));
                    changed = true;
                }
            }

            // 6. Changed-descriptor fields (only when action == "replace")
            for (PatchManifest.FieldEntry fe : cp.changedFields()) {
                if (!"replace".equals(fe.action())) continue;
                if (forge == null) throw new IllegalStateException("Missing remapped Forge ClassNode for " + interName);
                FieldNode forgeField = findField(forge, fe.inter(), fe.forgeDescInter());
                if (forgeField == null) {
                    throw new IllegalStateException("Missing changed field in Forge class " + interName + ": " + fe.inter() + ":" + fe.forgeDescInter());
                }
                target.fields.removeIf(existing -> existing.name.equals(fe.inter()));
                target.fields.add(cloneField(forgeField));
                changed = true;
            }

            // 7. Remove superseded vanilla methods when no changed_field in this class is conflicting
            boolean noConflictingChangedFields = cp.changedFields().stream().noneMatch(f -> "conflict".equals(f.action()));
            if (noConflictingChangedFields && !cp.supersededVanillaMethods().isEmpty()) {
                Set<String> toRemove = new HashSet<>(cp.supersededVanillaMethods());
                if (target.methods.removeIf(mn -> toRemove.contains(mn.name + mn.desc))) {
                    changed = true;
                }
            }

            // 8. Methods: apply "replace" and "add"; keep "conflict" strictly vanilla
            for (PatchManifest.MethodEntry me : cp.methods()) {
                String sig = me.inter() + me.descInter();
                handledMethodSigs.add(sig);
                String action = me.action();
                if ("conflict".equals(action)) {
                    continue;
                }
                if ("replace".equals(action) || "add".equals(action)) {
                    if ("coremod".equals(me.source()) && "replace".equals(action)
                            && cmVanillaMethods != null && cmVanillaMethods.containsKey(sig)) {
                        replaceDirectMethod(target, cmVanillaMethods.get(sig));
                    } else {
                        if (forge == null) {
                            throw new IllegalStateException("Missing remapped Forge ClassNode for " + interName + " method " + sig);
                        }
                        replaceOrAddMethod(target, forge, me.inter(), me.descInter(), "replace".equals(action));
                    }
                    changed = true;
                } else {
                    throw new IllegalStateException("Unknown manifest action '" + action + "' on " + interName + "#" + sig);
                }
            }
            // 8-orphan. Rebind orphan Forge-added synthetic lambdas whose host method was unchanged
            // in manifest.json to their corresponding same-descriptor vanilla synthetic lambdas,
            // skipping active conflicts and Artynis's own handwritten patch Mixin targets.
            if (forge != null && rebindOrphanAddedLambdas(
                    target, forge, cp.methods(), handledMethodSigs,
                    manifest.activeConflictMethods(), handwrittenMixinMethodKeys)) {
                changed = true;
            }
            // 8a. Apply Forge patch-level method and field access widenings (never narrow)
            for (PatchManifest.WidenedMemberEntry wm : cp.widenedMethods()) {
                if (!"replace".equals(wm.action())) continue;
                MethodNode targetMn = findMethod(target, wm.inter(), wm.descInter());
                if (targetMn != null) {
                    int merged = mergeClassAccess(targetMn.access, wm.forgeAccess());
                    if (merged != targetMn.access) {
                        targetMn.access = merged;
                        changed = true;
                    }
                }
            }
            for (PatchManifest.WidenedMemberEntry wf : cp.widenedFields()) {
                if (!"replace".equals(wf.action())) continue;
                FieldNode targetFn = findField(target, wf.inter(), wf.descInter());
                if (targetFn != null) {
                    int merged = mergeClassAccess(targetFn.access, wf.forgeAccess());
                    if (merged != targetFn.access) {
                        targetFn.access = merged;
                        changed = true;
                    }
                }
            }
        }

        // 8b. Apply any remaining D17/mod coremod-modified or added vanilla methods & fields, skipping active conflicts
        boolean hasExternalCoreMod = externalCoreModTargetInterClasses.contains(interName);
        if (cmVanillaMethods != null && !cmVanillaMethods.isEmpty()) {
            for (Map.Entry<String, MethodNode> entry : cmVanillaMethods.entrySet()) {
                String sig = entry.getKey();
                if (handledMethodSigs.contains(sig)) continue;
                String interKey = interName + "#" + sig;
                if (manifest.activeConflictMethods().contains(interKey)) continue;
                if (findMethod(target, entry.getValue().name, entry.getValue().desc) != null || hasExternalCoreMod) {
                    replaceDirectMethod(target, entry.getValue());
                    changed = true;
                }
            }
        }
        List<FieldNode> cmAddedFields = remappedCoreModAddedFields.get(interName);
        if (cmAddedFields != null && !cmAddedFields.isEmpty()) {
            for (FieldNode fn : cmAddedFields) {
                if (findField(target, fn.name, fn.desc) == null) {
                    target.fields.add(cloneField(fn));
                    changed = true;
                }
            }
        }
        List<String> cmAddedIfaces = remappedCoreModAddedInterfaces.get(interName);
        if (cmAddedIfaces != null && !cmAddedIfaces.isEmpty()) {
            if (target.interfaces == null) target.interfaces = new ArrayList<>();
            for (String iface : cmAddedIfaces) {
                if (!target.interfaces.contains(iface)) {
                    target.interfaces.add(iface);
                    changed = true;
                }
            }
        }
        Integer cmClassAccess = remappedCoreModClassAccess.get(interName);
        if (cmClassAccess != null) {
            int mergedAccess = mergeClassAccess(target.access, cmClassAccess);
            if (mergedAccess != target.access) {
                target.access = mergedAccess;
                changed = true;
            }
        }
        if (hasExternalCoreMod && changed) {
            needsComputeFrames = true;
        }

        // 9. Apply Forge + external mod Access Transformer rules for this class
        List<PatchManifest.AccessTransformerEntry> ats = manifest.atsByInterClass().get(interName);
        if (ats != null && !ats.isEmpty()) {
            if (AccessTransformerApplier.apply(target, ats)) {
                changed = true;
            }
        }
        List<PatchManifest.AccessTransformerEntry> extAts = extraAtsByInterClass.get(interName);
        if (extAts != null && !extAts.isEmpty()) {
            if (AccessTransformerApplier.apply(target, extAts)) {
                changed = true;
            }
        }

        // 10. Apply Forge RuntimeEnumExtender (D17) — requires COMPUTE_FRAMES when modified
        if (fmlTransforms.applyRuntimeEnumExtender(target)) {
            changed = true;
            needsComputeFrames = true;
        }

        // 11. Apply Forge ObjectHolderDefinalize (D17)
        String mojName = mapper.interToMoj(interName);
        if (fmlTransforms.applyObjectHolderDefinalize(target, mojName)) {
            changed = true;
        }

        return new TransformResult(changed, needsComputeFrames);
    }

    private static boolean hasConflictingChangedField(PatchManifest.ClassPatch cp) {
        for (PatchManifest.FieldEntry fe : cp.changedFields()) {
            if ("conflict".equals(fe.action())) return true;
        }
        return false;
    }

    private static int mergeClassAccess(int vanillaAccess, int forgeAccess) {
        int out = vanillaAccess;
        if ((forgeAccess & Opcodes.ACC_PUBLIC) != 0) {
            out = (out & ~(Opcodes.ACC_PRIVATE | Opcodes.ACC_PROTECTED)) | Opcodes.ACC_PUBLIC;
        } else if ((forgeAccess & Opcodes.ACC_PROTECTED) != 0 && (out & Opcodes.ACC_PUBLIC) == 0) {
            out = (out & ~Opcodes.ACC_PRIVATE) | Opcodes.ACC_PROTECTED;
        } else if ((forgeAccess & (Opcodes.ACC_PUBLIC | Opcodes.ACC_PROTECTED | Opcodes.ACC_PRIVATE)) == 0
                && (out & Opcodes.ACC_PRIVATE) != 0) {
            out &= ~Opcodes.ACC_PRIVATE;
        }
        if ((forgeAccess & Opcodes.ACC_FINAL) == 0 && (out & Opcodes.ACC_FINAL) != 0) {
            out &= ~Opcodes.ACC_FINAL;
        }
        return out;
    }

    private static FieldNode findField(ClassNode cn, String name, String desc) {
        for (FieldNode fn : cn.fields) {
            if (fn.name.equals(name) && fn.desc.equals(desc)) return fn;
        }
        return null;
    }

    private static FieldNode cloneField(FieldNode src) {
        FieldNode copy = new FieldNode(Opcodes.ASM9, src.access, src.name, src.desc, src.signature, src.value);
        if (src.visibleAnnotations != null) copy.visibleAnnotations = new ArrayList<>(src.visibleAnnotations);
        if (src.invisibleAnnotations != null) copy.invisibleAnnotations = new ArrayList<>(src.invisibleAnnotations);
        if (src.visibleTypeAnnotations != null) copy.visibleTypeAnnotations = new ArrayList<>(src.visibleTypeAnnotations);
        if (src.invisibleTypeAnnotations != null) copy.invisibleTypeAnnotations = new ArrayList<>(src.invisibleTypeAnnotations);
        if (src.attrs != null) copy.attrs = new ArrayList<>(src.attrs);
        return copy;
    }

    public static MethodNode findMethod(ClassNode cn, String name, String desc) {
        for (MethodNode mn : cn.methods) {
            if (mn.name.equals(name) && mn.desc.equals(desc)) return mn;
        }
        return null;
    }

    private static MethodNode cloneMethod(MethodNode src, String newName) {
        MethodNode copy = new MethodNode(Opcodes.ASM9, src.access, newName, src.desc, src.signature,
                src.exceptions != null ? src.exceptions.toArray(new String[0]) : null);
        src.accept(copy);
        return copy;
    }

    private static void replaceDirectMethod(ClassNode target, MethodNode src) {
        MethodNode copy = cloneMethod(src, src.name);
        for (int i = 0; i < target.methods.size(); i++) {
            MethodNode existing = target.methods.get(i);
            if (existing.name.equals(src.name) && existing.desc.equals(src.desc)) {
                if (existing.localVariables == null || existing.localVariables.isEmpty()) {
                    copy.localVariables = null;
                }
                target.methods.set(i, copy);
                return;
            }
        }
        target.methods.add(copy);
    }

    private static void replaceOrAddMethod(ClassNode target, ClassNode forge, String name, String desc, boolean mustReplaceExisting) {
        MethodNode src = findMethod(forge, name, desc);
        if (src == null) {
            throw new IllegalStateException("Method not found in Forge class " + forge.name + ": " + name + desc);
        }
        MethodNode copy = cloneMethod(src, src.name);

        Deque<MethodNode> worklist = new ArrayDeque<>();
        worklist.add(copy);
        Set<String> processedHelpers = new HashSet<>();

        while (!worklist.isEmpty()) {
            MethodNode current = worklist.poll();
            if (current.instructions == null) continue;
            for (AbstractInsnNode insn = current.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof InvokeDynamicInsnNode indy && indy.bsmArgs != null) {
                    for (int i = 0; i < indy.bsmArgs.length; i++) {
                        if (indy.bsmArgs[i] instanceof Handle h && h.getOwner().equals(forge.name)) {
                            String rewritten = ensureHelperPresent(target, forge, h.getName(), h.getDesc(), worklist, processedHelpers);
                            if (rewritten != null && !rewritten.equals(h.getName())) {
                                indy.bsmArgs[i] = new Handle(h.getTag(), h.getOwner(), rewritten, h.getDesc(), h.isInterface());
                            }
                        }
                    }
                } else if (insn instanceof MethodInsnNode min && min.owner.equals(forge.name)) {
                    String rewritten = ensureHelperPresent(target, forge, min.name, min.desc, worklist, processedHelpers);
                    if (rewritten != null && !rewritten.equals(min.name)) {
                        min.name = rewritten;
                    }
                }
            }
        }

        for (int i = 0; i < target.methods.size(); i++) {
            MethodNode existing = target.methods.get(i);
            if (existing.name.equals(name) && existing.desc.equals(desc)) {
                // Never narrow extensibility: if vanilla method was non-final, do not add ACC_FINAL
                if ((existing.access & Opcodes.ACC_FINAL) == 0 && (copy.access & Opcodes.ACC_FINAL) != 0) {
                    copy.access &= ~Opcodes.ACC_FINAL;
                }
                // Match Mojang's vanilla bytecode LVT convention: strip javac -g LocalVariableTable
                // from Forge-replaced methods when the vanilla method had no LVT so Sponge Mixin's
                // Locals.getLocalVariableTable computes liveness/frame-consistent locals instead of
                // keeping dead lexical variables alive to method end.
                if (existing.localVariables == null || existing.localVariables.isEmpty()) {
                    copy.localVariables = null;
                }
                target.methods.set(i, copy);
                return;
            }
        }
        if (mustReplaceExisting) {
            LOGGER.warn("Method marked 'replace' was not present on target {}, adding instead: {}{}", target.name, name, desc);
        }
        target.methods.add(copy);
    }

    static boolean rebindOrphanAddedLambdas(
            ClassNode target,
            ClassNode forge,
            List<PatchManifest.MethodEntry> methodEntries,
            Set<String> handledMethodSigs,
            Set<String> activeConflictMethods,
            Set<String> handwrittenMixinMethodKeys
    ) {
        if (target == null || forge == null || methodEntries == null || methodEntries.isEmpty()) {
            return false;
        }
        String interName = target.name;
        boolean changed = false;
        for (PatchManifest.MethodEntry me : methodEntries) {
            if (!"add".equals(me.action()) || me.srg() == null || !me.srg().startsWith("lambda$")) {
                continue;
            }
            MethodNode forgeLambda = findMethod(forge, me.inter(), me.descInter());
            if (forgeLambda == null) {
                continue;
            }
            for (MethodNode fm : forge.methods) {
                String hostSig = fm.name + fm.desc;
                if (handledMethodSigs.contains(hostSig)) {
                    continue;
                }
                if (activeConflictMethods != null && activeConflictMethods.contains(interName + "#" + hostSig)) {
                    continue;
                }
                if (isHandwrittenMixinTarget(handwrittenMixinMethodKeys, interName, fm.name, fm.desc)) {
                    continue;
                }
                List<Handle> fHandles = collectOwnIndyHandles(fm, forge.name);
                if (fHandles.isEmpty()) {
                    continue;
                }
                boolean referencesForgeLambda = false;
                for (Handle fh : fHandles) {
                    if (fh.getName().equals(me.inter()) && fh.getDesc().equals(me.descInter())) {
                        referencesForgeLambda = true;
                        break;
                    }
                }
                if (!referencesForgeLambda) {
                    continue;
                }
                MethodNode vm = findMethod(target, fm.name, fm.desc);
                if (vm == null) {
                    continue;
                }
                List<Handle> vHandles = collectOwnIndyHandles(vm, target.name);
                if (vHandles.size() != fHandles.size()) {
                    continue;
                }
                for (int k = 0; k < fHandles.size(); k++) {
                    Handle fh = fHandles.get(k);
                    if (!fh.getName().equals(me.inter()) || !fh.getDesc().equals(me.descInter())) {
                        continue;
                    }
                    Handle vh = vHandles.get(k);
                    if (vh.getTag() != fh.getTag() || !vh.getDesc().equals(fh.getDesc())) {
                        continue;
                    }
                    MethodNode vLambda = findMethod(target, vh.getName(), vh.getDesc());
                    if (vLambda == null) {
                        continue;
                    }
                    if ((vLambda.access & Opcodes.ACC_SYNTHETIC) == 0) {
                        continue;
                    }
                    if ((vLambda.access & Opcodes.ACC_STATIC) != (forgeLambda.access & Opcodes.ACC_STATIC)) {
                        continue;
                    }
                    String vLambdaSig = vLambda.name + vLambda.desc;
                    if (handledMethodSigs.contains(vLambdaSig)) {
                        continue;
                    }
                    if (activeConflictMethods != null && activeConflictMethods.contains(interName + "#" + vLambdaSig)) {
                        continue;
                    }
                    if (isHandwrittenMixinTarget(handwrittenMixinMethodKeys, interName, vLambda.name, vLambda.desc)) {
                        continue;
                    }
                    replaceMethodBodyWithHelpers(target, forge, vLambda, forgeLambda);
                    handledMethodSigs.add(vLambdaSig);
                    changed = true;
                }
            }
        }
        return changed;
    }

    private static boolean isHandwrittenMixinTarget(
            Set<String> handwrittenMixinMethodKeys, String interName, String methodName, String methodDesc
    ) {
        if (handwrittenMixinMethodKeys == null || handwrittenMixinMethodKeys.isEmpty()) {
            return false;
        }
        return handwrittenMixinMethodKeys.contains(interName + "#" + methodName + methodDesc)
                || handwrittenMixinMethodKeys.contains(interName + "#" + methodName);
    }

    private static List<Handle> collectOwnIndyHandles(MethodNode mn, String owner) {
        List<Handle> out = new ArrayList<>();
        if (mn.instructions == null) return out;
        for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof InvokeDynamicInsnNode indy && indy.bsmArgs != null) {
                for (Object arg : indy.bsmArgs) {
                    if (arg instanceof Handle h && h.getOwner().equals(owner)) {
                        out.add(h);
                    }
                }
            }
        }
        return out;
    }

    private static void replaceMethodBodyWithHelpers(
            ClassNode target, ClassNode forge, MethodNode targetMethod, MethodNode forgeSource
    ) {
        MethodNode copy = cloneMethod(forgeSource, targetMethod.name);
        Deque<MethodNode> worklist = new ArrayDeque<>();
        worklist.add(copy);
        Set<String> processedHelpers = new HashSet<>();

        while (!worklist.isEmpty()) {
            MethodNode current = worklist.poll();
            if (current.instructions == null) continue;
            for (AbstractInsnNode insn = current.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof InvokeDynamicInsnNode indy && indy.bsmArgs != null) {
                    for (int i = 0; i < indy.bsmArgs.length; i++) {
                        if (indy.bsmArgs[i] instanceof Handle h && h.getOwner().equals(forge.name)) {
                            String rewritten = ensureHelperPresent(target, forge, h.getName(), h.getDesc(), worklist, processedHelpers);
                            if (rewritten != null && !rewritten.equals(h.getName())) {
                                indy.bsmArgs[i] = new Handle(h.getTag(), h.getOwner(), rewritten, h.getDesc(), h.isInterface());
                            }
                        }
                    }
                } else if (insn instanceof MethodInsnNode min && min.owner.equals(forge.name)) {
                    String rewritten = ensureHelperPresent(target, forge, min.name, min.desc, worklist, processedHelpers);
                    if (rewritten != null && !rewritten.equals(min.name)) {
                        min.name = rewritten;
                    }
                }
            }
        }

        if ((targetMethod.access & Opcodes.ACC_FINAL) == 0 && (copy.access & Opcodes.ACC_FINAL) != 0) {
            copy.access &= ~Opcodes.ACC_FINAL;
        }
        if (targetMethod.localVariables == null || targetMethod.localVariables.isEmpty()) {
            copy.localVariables = null;
        }
        for (int i = 0; i < target.methods.size(); i++) {
            if (target.methods.get(i) == targetMethod) {
                target.methods.set(i, copy);
                return;
            }
        }
    }

    private static String ensureHelperPresent(
            ClassNode target, ClassNode forge, String refName, String refDesc,
            Deque<MethodNode> worklist, Set<String> processedHelpers
    ) {
        if ("<init>".equals(refName) || "<clinit>".equals(refName)) return refName;
        boolean isLambda = refName.startsWith("lambda$");
        boolean isSyntheticAccess = refName.startsWith("access$");
        MethodNode targetExisting = findMethod(target, refName, refDesc);
        boolean missingInTarget = targetExisting == null;
        MethodNode helperSrc = findMethod(forge, refName, refDesc);
        boolean staticMismatchOnSynthetic = !missingInTarget && helperSrc != null
                && ((targetExisting.access & Opcodes.ACC_STATIC) != (helperSrc.access & Opcodes.ACC_STATIC))
                && ((targetExisting.access & Opcodes.ACC_SYNTHETIC) != 0 || (helperSrc.access & Opcodes.ACC_SYNTHETIC) != 0);

        if (!isLambda && !missingInTarget && !staticMismatchOnSynthetic) {
            return refName;
        }
        if (helperSrc == null) {
            return refName;
        }

        String safeName = (isLambda || staticMismatchOnSynthetic || (isSyntheticAccess && !missingInTarget))
                ? (LAMBDA_PREFIX + refName) : refName;
        String key = safeName + refDesc;
        if (processedHelpers.add(key) && findMethod(target, safeName, refDesc) == null) {
            MethodNode helperCopy = cloneMethod(helperSrc, safeName);
            target.methods.add(helperCopy);
            worklist.add(helperCopy);
        }
        return safeName;
    }

    private static boolean methodInsnsIdentical(MethodNode a, MethodNode b) {
        List<AbstractInsnNode> al = realInsns(a.instructions);
        List<AbstractInsnNode> bl = realInsns(b.instructions);
        if (al.size() != bl.size()) return false;
        for (int i = 0; i < al.size(); i++) {
            AbstractInsnNode ia = al.get(i), ib = bl.get(i);
            if (ia.getOpcode() != ib.getOpcode() || ia.getType() != ib.getType()) return false;
            if (ia instanceof MethodInsnNode ma && ib instanceof MethodInsnNode mb) {
                if (!ma.owner.equals(mb.owner) || !ma.name.equals(mb.name) || !ma.desc.equals(mb.desc) || ma.itf != mb.itf) return false;
            } else if (ia instanceof FieldInsnNode fa && ib instanceof FieldInsnNode fb) {
                if (!fa.owner.equals(fb.owner) || !fa.name.equals(fb.name) || !fa.desc.equals(fb.desc)) return false;
            } else if (ia instanceof TypeInsnNode ta && ib instanceof TypeInsnNode tb) {
                if (!ta.desc.equals(tb.desc)) return false;
            } else if (ia instanceof LdcInsnNode la && ib instanceof LdcInsnNode lb) {
                if (!Objects.equals(la.cst, lb.cst)) return false;
            }
        }
        return true;
    }

    private static List<AbstractInsnNode> realInsns(InsnList list) {
        List<AbstractInsnNode> out = new ArrayList<>();
        if (list == null) return out;
        for (AbstractInsnNode n = list.getFirst(); n != null; n = n.getNext()) {
            if (n.getOpcode() >= 0) out.add(n);
        }
        return out;
    }
}
