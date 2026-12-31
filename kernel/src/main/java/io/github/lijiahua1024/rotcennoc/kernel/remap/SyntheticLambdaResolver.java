package io.github.lijiahua1024.rotcennoc.kernel.remap;

import io.github.lijiahua1024.rotcennoc.kernel.patch.PatchEngine;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.commons.Remapper;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Resolves Forge-compiled synthetic lambda targets (e.g. {@code MinecraftServer#lambda$reloadResources$25})
 * into the actual method name present on the post-patch Fabric Intermediary class:
 * <ol>
 *   <li>{@code artynis$forge$lambda$...} when the enclosing method was replaced/added by {@link PatchEngine}.</li>
 *   <li>Exact {@code lambda$...} when present verbatim on the target class.</li>
 *   <li>The corresponding vanilla Intermediary synthetic method (e.g. {@code method_xxxxx}) matched structurally
 *       via the enclosing method's {@code LambdaMetafactory} {@code InvokeDynamic} call sites (including
 *       recursively nested lambdas) and instruction-call overlap tie-breaking.</li>
 * </ol>
 */
public final class SyntheticLambdaResolver {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis-lambda-resolver");
    private static final String LAMBDA_METAFACTORY = "java/lang/invoke/LambdaMetafactory";

    private final SrgToIntermediaryMapper mapper;
    private final Remapper remapper;
    private final Function<String, ClassNode> forgeSrgClassLoader;
    private final Function<String, ClassNode> targetInterClassLoader;
    private final Map<String, Optional<ClassNode>> forgeCache = new ConcurrentHashMap<>();
    private final Map<String, Optional<ClassNode>> targetCache = new ConcurrentHashMap<>();

    public SyntheticLambdaResolver(
            SrgToIntermediaryMapper mapper,
            Remapper remapper,
            Function<String, ClassNode> forgeSrgClassLoader,
            Function<String, ClassNode> targetInterClassLoader
    ) {
        this.mapper = mapper;
        this.remapper = remapper;
        this.forgeSrgClassLoader = forgeSrgClassLoader;
        this.targetInterClassLoader = targetInterClassLoader;
    }

    public static SyntheticLambdaResolver forRuntime(
            SrgToIntermediaryMapper mapper,
            Remapper remapper,
            Path forgeClientJar,
            Map<String, byte[]> patchedClassesByDot,
            Function<String, byte[]> fallbackInterByteLoader
    ) {
        Function<String, ClassNode> forgeLoader = mojInternal -> {
            if (forgeClientJar == null || !Files.isRegularFile(forgeClientJar)) {
                return null;
            }
            try (ZipFile zf = new ZipFile(forgeClientJar.toFile())) {
                ZipEntry ze = zf.getEntry(mojInternal + ".class");
                if (ze == null) return null;
                try (InputStream is = zf.getInputStream(ze)) {
                    ClassNode cn = new ClassNode();
                    new ClassReader(is).accept(cn, 0);
                    return cn;
                }
            } catch (IOException e) {
                LOGGER.debug("Failed to read Forge SRG class {} for lambda resolution: {}", mojInternal, e.toString());
                return null;
            }
        };

        Function<String, ClassNode> targetLoader = interInternal -> {
            String dot = interInternal.replace('/', '.');
            byte[] raw = patchedClassesByDot != null ? patchedClassesByDot.get(dot) : null;
            if (raw == null && fallbackInterByteLoader != null) {
                raw = fallbackInterByteLoader.apply(dot);
            }
            if (raw == null) return null;
            ClassNode cn = new ClassNode();
            new ClassReader(raw).accept(cn, 0);
            return cn;
        };

        return new SyntheticLambdaResolver(mapper, remapper, forgeLoader, targetLoader);
    }

    /**
     * Resolves a Forge {@code lambda$...} method name on {@code mojOwner} (with optional Mojang/SRG
     * descriptor {@code mojDesc}) to the actual method name present on the post-patch Intermediary class.
     */
    public String resolve(String mojOwner, String lambdaName, String mojDesc) {
        if (mojOwner == null || lambdaName == null || !lambdaName.startsWith("lambda$")) {
            return lambdaName;
        }
        return resolveInternal(mojOwner, lambdaName, mojDesc, new HashSet<>());
    }

    private String resolveInternal(String mojOwner, String lambdaName, String mojDesc, Set<String> visiting) {
        String visitKey = mojOwner + "#" + lambdaName + (mojDesc != null ? mojDesc : "");
        if (!visiting.add(visitKey)) {
            return lambdaName;
        }

        String interOwner = mapper.mapClass(mojOwner);
        String interDesc = (mojDesc != null && !mojDesc.isEmpty()) ? remapper.mapMethodDesc(mojDesc) : null;
        ClassNode targetInter = loadTargetInter(interOwner);
        if (targetInter == null || targetInter.methods == null) {
            return lambdaName;
        }

        // 1. Forge-replaced enclosing method copied its lambda under PatchEngine.LAMBDA_PREFIX
        String prefixed = PatchEngine.LAMBDA_PREFIX + lambdaName;
        if (hasMethod(targetInter, prefixed, interDesc)) {
            LOGGER.debug("Resolved Forge lambda {}#{} -> {} (PatchEngine prefixed)", interOwner, lambdaName, prefixed);
            return prefixed;
        }

        // 2. Target class already contains lambdaName verbatim
        if (hasMethod(targetInter, lambdaName, interDesc)) {
            return lambdaName;
        }

        // 3. Structural InvokeDynamic match via Forge SRG enclosing method -> Intermediary enclosing method
        ClassNode forgeSrg = loadForgeSrg(mojOwner);
        if (forgeSrg == null || forgeSrg.methods == null) {
            return lambdaName;
        }

        MethodNode forgeLambda = findMethod(forgeSrg, lambdaName, mojDesc);
        if (forgeLambda == null) {
            return lambdaName;
        }
        String exactMojDesc = forgeLambda.desc;
        String exactInterDesc = remapper.mapMethodDesc(exactMojDesc);

        // Re-check prefixed/exact now that exactInterDesc is known
        if (interDesc == null) {
            if (hasMethod(targetInter, prefixed, exactInterDesc)) return prefixed;
            if (hasMethod(targetInter, lambdaName, exactInterDesc)) return lambdaName;
        }

        EnclosingLambdaSite forgeSite = findEnclosingLambdaSite(forgeSrg, mojOwner, lambdaName, exactMojDesc);
        if (forgeSite != null) {
            MethodNode interEnclosing = resolveEnclosingMethod(mojOwner, interOwner, targetInter, forgeSite.enclosing(), visiting);
            if (interEnclosing != null) {
                String matched = matchLambdaInEnclosing(
                        interOwner, targetInter, interEnclosing, forgeLambda, forgeSite, exactInterDesc
                );
                if (matched != null) {
                    LOGGER.debug("Resolved Forge lambda {}#{} -> {} via enclosing {}#{}",
                            interOwner, lambdaName, matched, interOwner, interEnclosing.name);
                    return matched;
                }
            }
        }

        // 4. Fallback: unique high-similarity synthetic method with matching Intermediary descriptor
        String byBody = matchByBodySimilarity(targetInter, forgeLambda, exactInterDesc);
        if (byBody != null) {
            LOGGER.debug("Resolved Forge lambda {}#{} -> {} via body similarity", interOwner, lambdaName, byBody);
            return byBody;
        }

        return lambdaName;
    }

    private MethodNode resolveEnclosingMethod(
            String mojOwner,
            String interOwner,
            ClassNode targetInter,
            MethodNode forgeEnclosing,
            Set<String> visiting
    ) {
        String enclosingInterDesc = remapper.mapMethodDesc(forgeEnclosing.desc);
        String enclosingInterName;
        if (forgeEnclosing.name.startsWith("lambda$")) {
            enclosingInterName = resolveInternal(mojOwner, forgeEnclosing.name, forgeEnclosing.desc, visiting);
        } else {
            enclosingInterName = mapper.mapMethodName(mojOwner, forgeEnclosing.name, forgeEnclosing.desc);
        }

        MethodNode direct = findMethod(targetInter, enclosingInterName, enclosingInterDesc);
        if (direct != null) return direct;
        return findMethod(targetInter, PatchEngine.LAMBDA_PREFIX + enclosingInterName, enclosingInterDesc);
    }

    private String matchLambdaInEnclosing(
            String interOwner,
            ClassNode targetInter,
            MethodNode interEnclosing,
            MethodNode forgeLambda,
            EnclosingLambdaSite forgeSite,
            String exactInterDesc
    ) {
        List<InterLambdaSite> exactSamCandidates = new ArrayList<>();
        List<InterLambdaSite> descOnlyCandidates = new ArrayList<>();
        if (interEnclosing.instructions != null) {
            for (AbstractInsnNode insn = interEnclosing.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (!(insn instanceof InvokeDynamicInsnNode indy)) continue;
                Handle impl = extractLambdaImplHandle(indy);
                if (impl == null || !interOwner.equals(impl.getOwner()) || !exactInterDesc.equals(impl.getDesc())) {
                    continue;
                }
                String samOwner = Type.getReturnType(indy.desc).getSort() == Type.OBJECT
                        ? Type.getReturnType(indy.desc).getInternalName() : "";
                InterLambdaSite site = new InterLambdaSite(samOwner, indy.name, impl.getTag(), impl.getName());
                descOnlyCandidates.add(site);
                if (forgeSite.samOwnerInter().equals(samOwner)) {
                    exactSamCandidates.add(site);
                }
            }
        }

        List<InterLambdaSite> pool = !exactSamCandidates.isEmpty() ? exactSamCandidates : descOnlyCandidates;
        if (pool.isEmpty()) {
            return null;
        }
        if (pool.size() == 1) {
            return pool.get(0).implName();
        }

        // Narrow by SAM method name and handle tag
        List<InterLambdaSite> strict = new ArrayList<>();
        for (InterLambdaSite s : pool) {
            if (forgeSite.samNameInter().equals(s.samName()) && forgeSite.implTag() == s.implTag()) {
                strict.add(s);
            }
        }
        if (strict.size() == 1) {
            return strict.get(0).implName();
        }
        List<InterLambdaSite> rankedPool = !strict.isEmpty() ? strict : pool;

        // Tie-break by remapped Forge lambda instruction-call overlap
        Map<String, Integer> forgeSig = collectRemappedMemberRefs(forgeLambda);
        if (!forgeSig.isEmpty()) {
            String bestName = null;
            double bestScore = -1.0;
            boolean uniqueBest = false;
            for (InterLambdaSite cand : rankedPool) {
                MethodNode candMn = findMethod(targetInter, cand.implName(), exactInterDesc);
                if (candMn == null) continue;
                double score = multisetOverlap(forgeSig, collectDirectMemberRefs(candMn));
                if (score > bestScore + 1e-6) {
                    bestScore = score;
                    bestName = cand.implName();
                    uniqueBest = true;
                } else if (Math.abs(score - bestScore) <= 1e-6) {
                    uniqueBest = false;
                }
            }
            if (uniqueBest && bestName != null && bestScore > 0.0) {
                return bestName;
            }
        }

        int idx = Math.min(forgeSite.ordinalSameKey(), rankedPool.size() - 1);
        return rankedPool.get(Math.max(0, idx)).implName();
    }

    private String matchByBodySimilarity(ClassNode targetInter, MethodNode forgeLambda, String exactInterDesc) {
        Map<String, Integer> forgeSig = collectRemappedMemberRefs(forgeLambda);
        if (forgeSig.isEmpty()) {
            return null;
        }
        String bestName = null;
        double bestScore = -1.0;
        boolean uniqueBest = false;
        for (MethodNode cand : targetInter.methods) {
            if ((cand.access & Opcodes.ACC_SYNTHETIC) == 0) continue;
            if (!exactInterDesc.equals(cand.desc)) continue;
            double score = multisetOverlap(forgeSig, collectDirectMemberRefs(cand));
            if (score > bestScore + 1e-6) {
                bestScore = score;
                bestName = cand.name;
                uniqueBest = true;
            } else if (Math.abs(score - bestScore) <= 1e-6) {
                uniqueBest = false;
            }
        }
        return (uniqueBest && bestScore >= 0.6) ? bestName : null;
    }

    private EnclosingLambdaSite findEnclosingLambdaSite(
            ClassNode forgeSrg, String mojOwner, String lambdaName, String lambdaMojDesc
    ) {
        String targetInterDesc = remapper.mapMethodDesc(lambdaMojDesc);
        for (MethodNode mn : forgeSrg.methods) {
            if (mn.instructions == null) continue;
            Map<String, Integer> ordinalByKey = new HashMap<>();
            for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (!(insn instanceof InvokeDynamicInsnNode indy)) continue;
                Handle impl = extractLambdaImplHandle(indy);
                if (impl == null || !mojOwner.equals(impl.getOwner())) continue;

                String samOwnerMoj = Type.getReturnType(indy.desc).getSort() == Type.OBJECT
                        ? Type.getReturnType(indy.desc).getInternalName() : "";
                String samOwnerInter = samOwnerMoj.isEmpty() ? "" : mapper.mapClass(samOwnerMoj);
                String implInterDesc = remapper.mapMethodDesc(impl.getDesc());
                String key = samOwnerInter + "|" + implInterDesc;
                int ord = ordinalByKey.getOrDefault(key, 0);
                ordinalByKey.put(key, ord + 1);

                if (lambdaName.equals(impl.getName()) && targetInterDesc.equals(implInterDesc)) {
                    String samNameInter = mapSamMethodName(indy, samOwnerMoj);
                    return new EnclosingLambdaSite(mn, samOwnerInter, samNameInter, impl.getTag(), ord);
                }
            }
        }
        return null;
    }

    private String mapSamMethodName(InvokeDynamicInsnNode indy, String samOwnerMoj) {
        if (samOwnerMoj.isEmpty() || indy.bsmArgs == null || indy.bsmArgs.length < 1
                || !(indy.bsmArgs[0] instanceof Type samType)) {
            return indy.name;
        }
        String mapped = mapper.mapMethodName(samOwnerMoj, indy.name, samType.getDescriptor());
        if (mapped.equals(indy.name) && indy.bsmArgs.length >= 3 && indy.bsmArgs[2] instanceof Type instType) {
            mapped = mapper.mapMethodName(samOwnerMoj, indy.name, instType.getDescriptor());
        }
        return mapped;
    }

    private Map<String, Integer> collectRemappedMemberRefs(MethodNode forgeLambda) {
        Map<String, Integer> refs = new HashMap<>();
        if (forgeLambda == null || forgeLambda.instructions == null) return refs;
        for (AbstractInsnNode insn : forgeLambda.instructions.toArray()) {
            if (insn instanceof MethodInsnNode mi) {
                String mappedOwner = remapper.mapType(mi.owner);
                String mappedName = remapper.mapMethodName(mi.owner, mi.name, mi.desc);
                String mappedDesc = remapper.mapMethodDesc(mi.desc);
                refs.merge("M:" + mappedOwner + "#" + mappedName + mappedDesc, 1, Integer::sum);
            } else if (insn instanceof FieldInsnNode fi) {
                String mappedOwner = remapper.mapType(fi.owner);
                String mappedName = remapper.mapFieldName(fi.owner, fi.name, fi.desc);
                String mappedDesc = remapper.mapDesc(fi.desc);
                refs.merge("F:" + mappedOwner + "." + mappedName + ":" + mappedDesc, 1, Integer::sum);
            }
        }
        return refs;
    }

    private static Map<String, Integer> collectDirectMemberRefs(MethodNode mn) {
        Map<String, Integer> refs = new HashMap<>();
        if (mn == null || mn.instructions == null) return refs;
        for (AbstractInsnNode insn : mn.instructions.toArray()) {
            if (insn instanceof MethodInsnNode mi) {
                refs.merge("M:" + mi.owner + "#" + mi.name + mi.desc, 1, Integer::sum);
            } else if (insn instanceof FieldInsnNode fi) {
                refs.merge("F:" + fi.owner + "." + fi.name + ":" + fi.desc, 1, Integer::sum);
            }
        }
        return refs;
    }

    private static double multisetOverlap(Map<String, Integer> a, Map<String, Integer> b) {
        if (a.isEmpty() && b.isEmpty()) return 0.0;
        int inter = 0;
        int union = 0;
        Set<String> keys = new HashSet<>(a.keySet());
        keys.addAll(b.keySet());
        for (String k : keys) {
            int ca = a.getOrDefault(k, 0);
            int cb = b.getOrDefault(k, 0);
            inter += Math.min(ca, cb);
            union += Math.max(ca, cb);
        }
        return union == 0 ? 0.0 : ((double) inter / (double) union);
    }

    private static Handle extractLambdaImplHandle(InvokeDynamicInsnNode indy) {
        if (indy.bsm == null || !LAMBDA_METAFACTORY.equals(indy.bsm.getOwner())) {
            return null;
        }
        if (indy.bsmArgs != null && indy.bsmArgs.length >= 2 && indy.bsmArgs[1] instanceof Handle h) {
            return h;
        }
        return null;
    }

    private static ClassNode prewarmClassNode(ClassNode cn) {
        if (cn != null && cn.methods != null) {
            for (MethodNode mn : cn.methods) {
                if (mn.instructions != null) {
                    mn.instructions.toArray();
                }
            }
        }
        return cn;
    }

    private ClassNode loadForgeSrg(String mojOwner) {
        return forgeCache.computeIfAbsent(
                mojOwner, k -> Optional.ofNullable(prewarmClassNode(forgeSrgClassLoader.apply(k)))
        ).orElse(null);
    }

    private ClassNode loadTargetInter(String interOwner) {
        return targetCache.computeIfAbsent(
                interOwner, k -> Optional.ofNullable(prewarmClassNode(targetInterClassLoader.apply(k)))
        ).orElse(null);
    }

    private static boolean hasMethod(ClassNode cn, String name, String descOrNull) {
        for (MethodNode mn : cn.methods) {
            if (!name.equals(mn.name)) continue;
            if (descOrNull == null || descOrNull.equals(mn.desc)) return true;
        }
        return false;
    }

    private static MethodNode findMethod(ClassNode cn, String name, String descOrNull) {
        MethodNode match = null;
        for (MethodNode mn : cn.methods) {
            if (!name.equals(mn.name)) continue;
            if (descOrNull != null) {
                if (descOrNull.equals(mn.desc)) return mn;
            } else {
                if (match != null) return null; // ambiguous without descriptor
                match = mn;
            }
        }
        return match;
    }

    private record EnclosingLambdaSite(
            MethodNode enclosing,
            String samOwnerInter,
            String samNameInter,
            int implTag,
            int ordinalSameKey
    ) {}

    private record InterLambdaSite(
            String samOwner,
            String samName,
            int implTag,
            String implName
    ) {}
}
