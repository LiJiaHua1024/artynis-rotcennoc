package io.github.lijiahua1024.rotcennoc.kernel.remap;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.objectweb.asm.Type;
import org.objectweb.asm.commons.Remapper;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Remaps external Forge mod Mixin configs, refmap JSON files ("searge" -> "named:intermediary"),
 * Mixin class annotations (@Mixin, @Inject, @Redirect, @Modify*, @Accessor, @Invoker, @At, @Slice,
 * MixinExtras annotations), and un-refmapped @Shadow / @Overwrite members from SRG/Mojang to
 * Fabric Intermediary.
 */
public final class MixinRemapper {
    private static final Gson PRETTY_GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private static final String MIXIN_ANN = "Lorg/spongepowered/asm/mixin/Mixin;";
    private static final String SHADOW_ANN = "Lorg/spongepowered/asm/mixin/Shadow;";
    private static final String OVERWRITE_ANN = "Lorg/spongepowered/asm/mixin/Overwrite;";
    private static final String ACCESSOR_ANN = "Lorg/spongepowered/asm/mixin/gen/Accessor;";
    private static final String INVOKER_ANN = "Lorg/spongepowered/asm/mixin/gen/Invoker;";
    private static final String AT_ANN = "Lorg/spongepowered/asm/mixin/injection/At;";
    private static final String SLICE_ANN = "Lorg/spongepowered/asm/mixin/injection/Slice;";

    private static final Set<String> INJECTOR_ANNS = Set.of(
            "Lorg/spongepowered/asm/mixin/injection/Inject;",
            "Lorg/spongepowered/asm/mixin/injection/Redirect;",
            "Lorg/spongepowered/asm/mixin/injection/ModifyArg;",
            "Lorg/spongepowered/asm/mixin/injection/ModifyArgs;",
            "Lorg/spongepowered/asm/mixin/injection/ModifyVariable;",
            "Lorg/spongepowered/asm/mixin/injection/ModifyConstant;",
            "Lcom/llamalad7/mixinextras/injector/ModifyExpressionValue;",
            "Lcom/llamalad7/mixinextras/injector/ModifyReturnValue;",
            "Lcom/llamalad7/mixinextras/injector/ModifyReceiver;",
            "Lcom/llamalad7/mixinextras/injector/WrapWithCondition;",
            "Lcom/llamalad7/mixinextras/injector/v2/WrapWithCondition;",
            "Lcom/llamalad7/mixinextras/injector/wrapoperation/WrapOperation;",
            "Lcom/llamalad7/mixinextras/injector/wrapmethod/WrapMethod;"
    );

    private static final Pattern QUANTIFIER_SUFFIX_RE = Pattern.compile("^(.*?)(\\*|\\+|\\{\\d*,?\\d*\\})$");
    private static final Pattern SRG_FIELD_RE = Pattern.compile("^f_\\d+_$");
    private static final Pattern SRG_METHOD_RE = Pattern.compile("^m_\\d+_$");

    private final SrgToIntermediaryMapper mapper;
    private final Remapper remapper;
    private final SyntheticLambdaResolver lambdaResolver;
    private final Map<String, LambdaResolution> recordedLambdaResolutions = new java.util.TreeMap<>();

    public record LambdaResolution(
            String ownerMoj,
            String lambdaName,
            String mojDesc,
            String resolved
    ) {}

    public record RemappedRefmap(
            String jsonText,
            Map<String, Set<String>> keysByMixinInternal
    ) {}

    public MixinRemapper(SrgToIntermediaryMapper mapper, Remapper remapper) {
        this(mapper, remapper, null);
    }

    public MixinRemapper(SrgToIntermediaryMapper mapper, Remapper remapper, SyntheticLambdaResolver lambdaResolver) {
        this.mapper = mapper;
        this.remapper = remapper;
        this.lambdaResolver = lambdaResolver;
    }

    public List<LambdaResolution> recordedLambdaResolutions() {
        return List.copyOf(recordedLambdaResolutions.values());
    }

    private String queryAndRecordLambda(String ownerMoj, String lambdaName, String mojDesc) {
        String resolved = lambdaResolver.resolve(ownerMoj, lambdaName, mojDesc);
        String normDesc = mojDesc != null ? mojDesc : "";
        String normResolved = resolved != null ? resolved : "";
        String key = ownerMoj + "\u0000" + lambdaName + "\u0000" + normDesc;
        recordedLambdaResolutions.put(key, new LambdaResolution(ownerMoj, lambdaName, normDesc, normResolved));
        return resolved;
    }

    /**
     * Extracts the original Mojang internal names of all @Mixin targets BEFORE ASM ClassRemapper runs.
     */
    public static List<String> extractOriginalMixinTargets(ClassNode rawSrgNode) {
        List<String> targets = new ArrayList<>();
        AnnotationNode mixinAnn = findAnnotation(rawSrgNode.visibleAnnotations, MIXIN_ANN);
        if (mixinAnn == null) {
            mixinAnn = findAnnotation(rawSrgNode.invisibleAnnotations, MIXIN_ANN);
        }
        if (mixinAnn == null || mixinAnn.values == null) {
            return targets;
        }
        for (int i = 0; i + 1 < mixinAnn.values.size(); i += 2) {
            String key = String.valueOf(mixinAnn.values.get(i));
            Object val = mixinAnn.values.get(i + 1);
            if ("value".equals(key) && val instanceof List<?> list) {
                for (Object item : list) {
                    if (item instanceof Type t) {
                        targets.add(t.getInternalName());
                    }
                }
            } else if ("targets".equals(key) && val instanceof List<?> list) {
                for (Object item : list) {
                    if (item instanceof String s) {
                        String norm = stripDescriptorWrapper(s.trim()).replace('.', '/');
                        if (!norm.isEmpty()) targets.add(norm);
                    }
                }
            }
        }
        return targets;
    }

    public static boolean isMixinClass(ClassNode node) {
        return findAnnotation(node.visibleAnnotations, MIXIN_ANN) != null
                || findAnnotation(node.invisibleAnnotations, MIXIN_ANN) != null;
    }

    /**
     * Remaps a Forge Mixin refmap JSON from searge/SRG to Fabric's named:intermediary format.
     */
    public RemappedRefmap remapRefmapJson(
            String rawRefmapJson,
            Map<String, List<String>> originalTargetsByMixin
    ) {
        JsonObject root = JsonParser.parseString(rawRefmapJson).getAsJsonObject();

        // Merge "mappings" and "data.searge" (preferring "data.searge" when present)
        Map<String, Map<String, String>> mergedByMixin = new LinkedHashMap<>();
        if (root.has("mappings") && root.get("mappings").isJsonObject()) {
            collectRefmapSection(root.getAsJsonObject("mappings"), mergedByMixin);
        }
        if (root.has("data") && root.get("data").isJsonObject()) {
            JsonObject dataObj = root.getAsJsonObject("data");
            if (dataObj.has("searge") && dataObj.get("searge").isJsonObject()) {
                collectRefmapSection(dataObj.getAsJsonObject("searge"), mergedByMixin);
            } else {
                // Fallback: pick any existing environment section if "searge" is absent
                for (Map.Entry<String, JsonElement> envEntry : dataObj.entrySet()) {
                    if (envEntry.getValue().isJsonObject()) {
                        collectRefmapSection(envEntry.getValue().getAsJsonObject(), mergedByMixin);
                    }
                }
            }
        }

        JsonObject outMappings = new JsonObject();
        Map<String, Set<String>> keysByMixin = new HashMap<>();
        for (Map.Entry<String, Map<String, String>> me : mergedByMixin.entrySet()) {
            String mixinInternal = me.getKey().replace('.', '/');
            List<String> owners = originalTargetsByMixin.getOrDefault(mixinInternal, List.of());
            JsonObject mixinMapObj = new JsonObject();
            Set<String> keys = new HashSet<>();
            for (Map.Entry<String, String> kv : me.getValue().entrySet()) {
                String k = kv.getKey();
                String v = kv.getValue();
                String remappedVal = remapTargetString(v, owners);
                mixinMapObj.addProperty(k, remappedVal);
                keys.add(k);
                String normKey = normalizeTargetWhitespace(k);
                if (normKey != null && !normKey.equals(k)) {
                    if (!mixinMapObj.has(normKey)) {
                        mixinMapObj.addProperty(normKey, remappedVal);
                    }
                    keys.add(normKey);
                }
            }
            outMappings.add(mixinInternal, mixinMapObj);
            keysByMixin.put(mixinInternal, keys);
        }

        JsonObject outRoot = new JsonObject();
        outRoot.add("mappings", outMappings);
        JsonObject outData = new JsonObject();
        outData.add("named:intermediary", outMappings.deepCopy());
        outRoot.add("data", outData);

        return new RemappedRefmap(PRETTY_GSON.toJson(outRoot), keysByMixin);
    }

    /**
     * Remaps annotations (@Mixin targets, @Inject, @Redirect, @ModifyArg/Variable/Constant,
     * @Accessor, @Invoker, @At, @Slice) and un-refmapped @Shadow/@Overwrite members inside
     * an already ASM-remapped Mixin ClassNode.
     */
    public boolean remapMixinClass(
            ClassNode remappedNode,
            List<String> contextMojOwners,
            Map<String, String> originalMethodMojDescs,
            Set<String> refmapKeys,
            boolean hasRefmap
    ) {
        AnnotationNode mixinAnn = findAnnotation(remappedNode.visibleAnnotations, MIXIN_ANN);
        if (mixinAnn == null) {
            mixinAnn = findAnnotation(remappedNode.invisibleAnnotations, MIXIN_ANN);
        }
        if (mixinAnn == null) {
            return false;
        }
        Set<String> keys = refmapKeys != null ? refmapKeys : Collections.emptySet();
        boolean classRemap = getBooleanAttr(mixinAnn, "remap", true);
        boolean changed = false;

        // 1. @Mixin(targets = {...})
        if (mixinAnn.values != null) {
            for (int i = 0; i + 1 < mixinAnn.values.size(); i += 2) {
                if ("targets".equals(mixinAnn.values.get(i)) && mixinAnn.values.get(i + 1) instanceof List<?> rawList) {
                    @SuppressWarnings("unchecked")
                    List<Object> list = (List<Object>) rawList;
                    for (int j = 0; j < list.size(); j++) {
                        if (list.get(j) instanceof String s) {
                            String refKey = (hasRefmap && classRemap) ? resolveRefmapKey(keys, s) : null;
                            if (refKey != null) {
                                if (!refKey.equals(s)) {
                                    list.set(j, refKey);
                                    changed = true;
                                }
                            } else {
                                String mapped = remapClassReferenceString(s);
                                if (!mapped.equals(s)) {
                                    list.set(j, mapped);
                                    changed = true;
                                }
                            }
                        }
                    }
                }
            }
        }

        // 2. Field annotations (@Shadow)
        Map<String, String> renamedFields = new HashMap<>();
        if (remappedNode.fields != null) {
            for (FieldNode fn : remappedNode.fields) {
                AnnotationNode shadowAnn = findAnnotation(fn.visibleAnnotations, SHADOW_ANN);
                if (shadowAnn == null) shadowAnn = findAnnotation(fn.invisibleAnnotations, SHADOW_ANN);
                if (shadowAnn == null) continue;
                boolean annRemap = getBooleanAttr(shadowAnn, "remap", classRemap);
                String prefix = getStringAttr(shadowAnn, "prefix", "shadow$");
                String lookupName = stripPrefix(fn.name, prefix);
                boolean inRefmap = hasRefmap && annRemap && (keys.contains(fn.name) || keys.contains(lookupName));
                if (!inRefmap) {
                    String mapped = mapFieldWithContext(contextMojOwners, lookupName);
                    if (!mapped.equals(lookupName)) {
                        String newFieldName = fn.name.startsWith(prefix) ? (prefix + mapped) : mapped;
                        renamedFields.put(fn.name, newFieldName);
                        fn.name = newFieldName;
                        changed = true;
                    }
                }
            }
        }

        // 3. Method annotations (@Inject, @Redirect, @Modify*, @Accessor, @Invoker, @Shadow, @Overwrite)
        Map<String, String> renamedMethods = new HashMap<>();
        if (remappedNode.methods != null) {
            for (MethodNode mn : remappedNode.methods) {
                List<AnnotationNode> allAnns = concatAnnotations(mn.visibleAnnotations, mn.invisibleAnnotations);
                for (AnnotationNode an : allAnns) {
                    if (INJECTOR_ANNS.contains(an.desc)) {
                        boolean annRemap = getBooleanAttr(an, "remap", classRemap);
                        boolean useRefmap = hasRefmap && annRemap;
                        if (remapInjectorAnnotation(an, contextMojOwners, keys, useRefmap)) {
                            changed = true;
                        }
                    } else if (ACCESSOR_ANN.equals(an.desc)) {
                        boolean annRemap = getBooleanAttr(an, "remap", classRemap);
                        boolean useRefmap = hasRefmap && annRemap;
                        if (remapAccessorOrInvoker(an, true, contextMojOwners, keys, useRefmap)) {
                            changed = true;
                        }
                    } else if (INVOKER_ANN.equals(an.desc)) {
                        boolean annRemap = getBooleanAttr(an, "remap", classRemap);
                        boolean useRefmap = hasRefmap && annRemap;
                        if (remapAccessorOrInvoker(an, false, contextMojOwners, keys, useRefmap)) {
                            changed = true;
                        }
                    } else if (SHADOW_ANN.equals(an.desc) || OVERWRITE_ANN.equals(an.desc)) {
                        boolean annRemap = getBooleanAttr(an, "remap", classRemap);
                        String prefix = SHADOW_ANN.equals(an.desc) ? getStringAttr(an, "prefix", "shadow$") : "";
                        String lookupName = prefix.isEmpty() ? mn.name : stripPrefix(mn.name, prefix);
                        String origMojDesc = originalMethodMojDescs != null
                                ? originalMethodMojDescs.get(mn.name + mn.desc) : null;
                        boolean inRefmap = hasRefmap && annRemap && (
                                keys.contains(mn.name)
                                || keys.contains(lookupName)
                                || (origMojDesc != null && keys.contains(lookupName + origMojDesc))
                        );
                        if (!inRefmap) {
                            String mapped = mapMethodWithContext(contextMojOwners, lookupName, origMojDesc);
                            if (!mapped.equals(lookupName)) {
                                String newName = (!prefix.isEmpty() && mn.name.startsWith(prefix))
                                        ? (prefix + mapped) : mapped;
                                renamedMethods.put(mn.name + mn.desc, newName);
                                mn.name = newName;
                                changed = true;
                            }
                        }
                    }
                }
            }
        }

        // 4. Update self-references inside the Mixin class for any directly renamed @Shadow/@Overwrite members
        if ((!renamedFields.isEmpty() || !renamedMethods.isEmpty()) && remappedNode.methods != null) {
            for (MethodNode mn : remappedNode.methods) {
                if (mn.instructions == null) continue;
                for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                    if (insn instanceof FieldInsnNode fin && remappedNode.name.equals(fin.owner)) {
                        String newName = renamedFields.get(fin.name);
                        if (newName != null) {
                            fin.name = newName;
                        }
                    } else if (insn instanceof MethodInsnNode min && remappedNode.name.equals(min.owner)) {
                        String newName = renamedMethods.get(min.name + min.desc);
                        if (newName != null) {
                            min.name = newName;
                        }
                    }
                }
            }
        }
        return changed;
    }

    /**
     * Remaps any Sponge Mixin target string (method, field, owner+member, NEW ctor, class name,
     * or bare SRG identifier) from SRG/Mojang to Fabric Intermediary.
     */
    public String remapTargetString(String raw, List<String> contextMojOwners) {
        if (raw == null || raw.isBlank()) {
            return raw;
        }
        String normalized = normalizeTargetWhitespace(raw);
        String trimmed = normalized != null ? normalized : raw.trim();
        String quantifier = "";
        Matcher qm = QUANTIFIER_SUFFIX_RE.matcher(trimmed);
        if (qm.matches() && !qm.group(1).isEmpty()) {
            trimmed = qm.group(1);
            quantifier = qm.group(2);
        }

        String remapped = remapCoreTarget(trimmed, contextMojOwners);
        return quantifier.isEmpty() ? remapped : (remapped + quantifier);
    }

    static String normalizeTargetWhitespace(String raw) {
        String trimmed = raw.trim();
        boolean hasWs = false;
        for (int i = 0; i < trimmed.length(); i++) {
            if (Character.isWhitespace(trimmed.charAt(i))) {
                hasWs = true;
                break;
            }
        }
        if (!hasWs) {
            return trimmed;
        }
        StringBuilder sb = new StringBuilder(trimmed.length());
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (!Character.isWhitespace(c)) {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private String remapCoreTarget(String s, List<String> contextMojOwners) {
        // 1. Explicit owner descriptor: Lowner/Cls;member
        if (s.startsWith("L")) {
            int semi = s.indexOf(';');
            if (semi > 1) {
                if (semi == s.length() - 1) {
                    // Single class descriptor: Lowner/Cls;
                    String owner = s.substring(1, semi);
                    return "L" + mapper.mapClass(owner) + ";";
                }
                String owner = s.substring(1, semi);
                String rest = s.substring(semi + 1);
                String mappedOwner = mapper.mapClass(owner);
                return "L" + mappedOwner + ";" + remapMemberPart(owner, rest);
            }
        }

        // 2. Constructor NEW descriptor: (args)Lowner/Cls;
        if (s.startsWith("(") && s.contains(")")) {
            return remapper.mapMethodDesc(s);
        }

        // 3. Method with descriptor: [owner.]name(args)ret
        int paren = s.indexOf('(');
        if (paren > 0 && s.indexOf(')', paren) > paren) {
            String prefix = s.substring(0, paren);
            String desc = s.substring(paren);
            String mappedDesc = remapper.mapMethodDesc(desc);
            int split = lastOwnerSeparator(prefix);
            if (split > 0) {
                String ownerRaw = prefix.substring(0, split);
                char sep = prefix.charAt(split);
                String mName = prefix.substring(split + 1);
                String ownerMoj = ownerRaw.replace('.', '/');
                String mappedOwner = mapper.mapClass(ownerMoj);
                String mappedName = mapMethodForOwner(ownerMoj, mName, desc);
                String formattedOwner = ownerRaw.contains("/") ? mappedOwner : mappedOwner.replace('/', '.');
                return formattedOwner + sep + mappedName + mappedDesc;
            }
            String mappedName = mapMethodWithContext(contextMojOwners, prefix, desc);
            return mappedName + mappedDesc;
        }

        // 4. Field with descriptor: [owner.]name:desc
        int colon = s.indexOf(':');
        if (colon > 0 && colon < s.length() - 1) {
            String left = s.substring(0, colon);
            String desc = s.substring(colon + 1);
            String mappedDesc = remapper.mapDesc(desc);
            int split = lastOwnerSeparator(left);
            if (split > 0) {
                String ownerRaw = left.substring(0, split);
                char sep = left.charAt(split);
                String fName = left.substring(split + 1);
                String ownerMoj = ownerRaw.replace('.', '/');
                String mappedOwner = mapper.mapClass(ownerMoj);
                String mappedName = mapper.mapFieldNameWithFallback(ownerMoj, fName);
                String formattedOwner = ownerRaw.contains("/") ? mappedOwner : mappedOwner.replace('/', '.');
                return formattedOwner + sep + mappedName + ":" + mappedDesc;
            }
            String mappedName = mapFieldWithContext(contextMojOwners, left);
            return mappedName + ":" + mappedDesc;
        }

        // 5. Known Minecraft class name (slash or dot form)
        String asClass = remapClassReferenceString(s);
        if (!asClass.equals(s)) {
            return asClass;
        }

        // 6. Bare SRG field/method name or Forge synthetic lambda name
        if (SRG_FIELD_RE.matcher(s).matches()) {
            return mapFieldWithContext(contextMojOwners, s);
        }
        if (SRG_METHOD_RE.matcher(s).matches() || s.startsWith("lambda$")) {
            return mapMethodWithContext(contextMojOwners, s, null);
        }

        // 7. Owner + bare SRG member (e.g. net/minecraft/world/entity/LivingEntity.f_20916_)
        int split = lastOwnerSeparator(s);
        if (split > 0) {
            String ownerRaw = s.substring(0, split);
            char sep = s.charAt(split);
            String member = s.substring(split + 1);
            String ownerMoj = ownerRaw.replace('.', '/');
            if (mapper.isKnownMojClassOrInner(ownerMoj)) {
                String mappedOwner = mapper.mapClass(ownerMoj);
                String formattedOwner = ownerRaw.contains("/") ? mappedOwner : mappedOwner.replace('/', '.');
                String mappedMember = remapMemberPart(ownerMoj, member);
                return formattedOwner + sep + mappedMember;
            }
        }

        return s;
    }

    private String remapMemberPart(String ownerMoj, String rest) {
        int paren = rest.indexOf('(');
        if (paren >= 0) {
            String mName = rest.substring(0, paren);
            String mDesc = rest.substring(paren);
            String mappedName = mapMethodForOwner(ownerMoj, mName, mDesc);
            return mappedName + remapper.mapMethodDesc(mDesc);
        }
        int colon = rest.indexOf(':');
        if (colon >= 0) {
            String fName = rest.substring(0, colon);
            String fDesc = rest.substring(colon + 1);
            String mappedName = mapper.mapFieldNameWithFallback(ownerMoj, fName);
            return mappedName + ":" + remapper.mapDesc(fDesc);
        }
        if (SRG_FIELD_RE.matcher(rest).matches()) {
            return mapper.mapFieldNameWithFallback(ownerMoj, rest);
        }
        if (SRG_METHOD_RE.matcher(rest).matches() || rest.startsWith("lambda$")) {
            return mapMethodForOwner(ownerMoj, rest, null);
        }
        String f = mapper.mapFieldName(ownerMoj, rest);
        if (!f.equals(rest)) return f;
        return rest;
    }

    private String mapMethodForOwner(String ownerMoj, String mName, String mojDesc) {
        if (mName.startsWith("lambda$") && lambdaResolver != null) {
            String resolved = queryAndRecordLambda(ownerMoj, mName, mojDesc);
            if (resolved != null && !resolved.equals(mName)) {
                return resolved;
            }
        }
        return mapper.mapMethodNameWithFallback(ownerMoj, mName, mojDesc);
    }

    private String remapClassReferenceString(String raw) {
        String s = raw.trim();
        boolean wrapped = s.startsWith("L") && s.endsWith(";") && s.length() > 2;
        String body = wrapped ? s.substring(1, s.length() - 1) : s;
        String internal = body.replace('.', '/');
        if (!mapper.isKnownMojClassOrInner(internal)) {
            return raw;
        }
        String mapped = mapper.mapClass(internal);
        if (mapped.equals(internal)) {
            return raw;
        }
        String formatted = (wrapped || body.contains("/")) ? mapped : mapped.replace('/', '.');
        return wrapped ? ("L" + formatted + ";") : formatted;
    }

    private String mapFieldWithContext(List<String> contextMojOwners, String srgName) {
        if (contextMojOwners != null) {
            for (String owner : contextMojOwners) {
                String mapped = mapper.mapFieldName(owner, srgName);
                if (!mapped.equals(srgName)) {
                    return mapped;
                }
            }
        }
        return mapper.remapUniqueSrgField(srgName);
    }

    private String mapMethodWithContext(List<String> contextMojOwners, String srgName, String mojDesc) {
        if ("<init>".equals(srgName) || "<clinit>".equals(srgName)) {
            return srgName;
        }
        if (srgName.startsWith("lambda$") && lambdaResolver != null && contextMojOwners != null) {
            for (String owner : contextMojOwners) {
                String resolved = queryAndRecordLambda(owner, srgName, mojDesc);
                if (resolved != null && !resolved.equals(srgName)) {
                    return resolved;
                }
            }
        }
        if (contextMojOwners != null && mojDesc != null) {
            for (String owner : contextMojOwners) {
                String mapped = mapper.mapMethodName(owner, srgName, mojDesc);
                if (!mapped.equals(srgName)) {
                    return mapped;
                }
            }
        }
        if (contextMojOwners != null) {
            for (String owner : contextMojOwners) {
                String mapped = mapper.mapMethodNameBySrgOnly(owner, srgName);
                if (mapped != null && !mapped.equals(srgName)) {
                    return mapped;
                }
            }
        }
        return mapper.remapUniqueSrgMethod(srgName);
    }

    private boolean remapInjectorAnnotation(
            AnnotationNode an,
            List<String> contextMojOwners,
            Set<String> refmapKeys,
            boolean useRefmap
    ) {
        if (an.values == null) return false;
        boolean changed = false;
        for (int i = 0; i + 1 < an.values.size(); i += 2) {
            String key = String.valueOf(an.values.get(i));
            Object val = an.values.get(i + 1);
            if ("method".equals(key)) {
                if (val instanceof String s) {
                    String refKey = useRefmap ? resolveRefmapKey(refmapKeys, s) : null;
                    if (refKey != null) {
                        if (!refKey.equals(s)) {
                            an.values.set(i + 1, refKey);
                            changed = true;
                        }
                    } else {
                        String mapped = remapTargetString(s, contextMojOwners);
                        if (!mapped.equals(s)) {
                            an.values.set(i + 1, mapped);
                            changed = true;
                        }
                    }
                } else if (val instanceof List<?> rawList) {
                    @SuppressWarnings("unchecked")
                    List<Object> list = (List<Object>) rawList;
                    for (int j = 0; j < list.size(); j++) {
                        if (list.get(j) instanceof String s) {
                            String refKey = useRefmap ? resolveRefmapKey(refmapKeys, s) : null;
                            if (refKey != null) {
                                if (!refKey.equals(s)) {
                                    list.set(j, refKey);
                                    changed = true;
                                }
                            } else {
                                String mapped = remapTargetString(s, contextMojOwners);
                                if (!mapped.equals(s)) {
                                    list.set(j, mapped);
                                    changed = true;
                                }
                            }
                        }
                    }
                }
            } else if ("at".equals(key)) {
                if (val instanceof AnnotationNode atAnn) {
                    if (remapAtAnnotation(atAnn, contextMojOwners, refmapKeys, useRefmap)) changed = true;
                } else if (val instanceof List<?> list) {
                    for (Object item : list) {
                        if (item instanceof AnnotationNode atAnn) {
                            if (remapAtAnnotation(atAnn, contextMojOwners, refmapKeys, useRefmap)) changed = true;
                        }
                    }
                }
            } else if ("slice".equals(key)) {
                if (val instanceof AnnotationNode sliceAnn) {
                    if (remapSliceAnnotation(sliceAnn, contextMojOwners, refmapKeys, useRefmap)) changed = true;
                } else if (val instanceof List<?> list) {
                    for (Object item : list) {
                        if (item instanceof AnnotationNode sliceAnn) {
                            if (remapSliceAnnotation(sliceAnn, contextMojOwners, refmapKeys, useRefmap)) changed = true;
                        }
                    }
                }
            }
        }
        return changed;
    }

    private boolean remapSliceAnnotation(
            AnnotationNode sliceAnn,
            List<String> contextMojOwners,
            Set<String> refmapKeys,
            boolean useRefmap
    ) {
        if (sliceAnn.values == null) return false;
        boolean changed = false;
        for (int i = 0; i + 1 < sliceAnn.values.size(); i += 2) {
            String key = String.valueOf(sliceAnn.values.get(i));
            Object val = sliceAnn.values.get(i + 1);
            if (("from".equals(key) || "to".equals(key)) && val instanceof AnnotationNode atAnn) {
                if (remapAtAnnotation(atAnn, contextMojOwners, refmapKeys, useRefmap)) {
                    changed = true;
                }
            }
        }
        return changed;
    }

    private boolean remapAtAnnotation(
            AnnotationNode atAnn,
            List<String> contextMojOwners,
            Set<String> refmapKeys,
            boolean useRefmap
    ) {
        if (atAnn.values == null) return false;
        boolean atRemap = getBooleanAttr(atAnn, "remap", useRefmap);
        boolean changed = false;
        for (int i = 0; i + 1 < atAnn.values.size(); i += 2) {
            if ("target".equals(atAnn.values.get(i)) && atAnn.values.get(i + 1) instanceof String s) {
                String refKey = atRemap ? resolveRefmapKey(refmapKeys, s) : null;
                if (refKey != null) {
                    if (!refKey.equals(s)) {
                        atAnn.values.set(i + 1, refKey);
                        changed = true;
                    }
                } else {
                    String mapped = remapTargetString(s, contextMojOwners);
                    if (!mapped.equals(s)) {
                        atAnn.values.set(i + 1, mapped);
                        changed = true;
                    }
                }
            }
        }
        return changed;
    }

    private boolean remapAccessorOrInvoker(
            AnnotationNode an,
            boolean isAccessor,
            List<String> contextMojOwners,
            Set<String> refmapKeys,
            boolean useRefmap
    ) {
        if (an.values == null) return false;
        boolean changed = false;
        for (int i = 0; i + 1 < an.values.size(); i += 2) {
            if ("value".equals(an.values.get(i)) && an.values.get(i + 1) instanceof String s && !s.isEmpty()) {
                String refKey = useRefmap ? resolveRefmapKey(refmapKeys, s) : null;
                if (refKey != null) {
                    if (!refKey.equals(s)) {
                        an.values.set(i + 1, refKey);
                        changed = true;
                    }
                } else {
                    String mapped = isAccessor
                            ? mapFieldWithContext(contextMojOwners, s)
                            : remapTargetString(s, contextMojOwners);
                    if (!mapped.equals(s)) {
                        an.values.set(i + 1, mapped);
                        changed = true;
                    }
                }
            }
        }
        return changed;
    }

    private static String resolveRefmapKey(Set<String> keys, String raw) {
        if (raw == null || keys == null || keys.isEmpty()) {
            return null;
        }
        if (keys.contains(raw)) {
            return raw;
        }
        String normalized = normalizeTargetWhitespace(raw);
        if (normalized != null && keys.contains(normalized)) {
            return normalized;
        }
        return null;
    }

    private static void collectRefmapSection(JsonObject section, Map<String, Map<String, String>> out) {
        for (Map.Entry<String, JsonElement> e : section.entrySet()) {
            if (!e.getValue().isJsonObject()) continue;
            String mixinCls = e.getKey().replace('.', '/');
            Map<String, String> targetMap = out.computeIfAbsent(mixinCls, k -> new LinkedHashMap<>());
            for (Map.Entry<String, JsonElement> kv : e.getValue().getAsJsonObject().entrySet()) {
                if (kv.getValue().isJsonPrimitive()) {
                    targetMap.put(kv.getKey(), kv.getValue().getAsString());
                }
            }
        }
    }

    private static int lastOwnerSeparator(String token) {
        int semi = token.lastIndexOf(';');
        if (semi > 0) return semi;
        int dot = token.lastIndexOf('.');
        if (dot > 0) return dot;
        return -1;
    }

    private static String stripDescriptorWrapper(String s) {
        if (s.startsWith("L") && s.endsWith(";") && s.length() > 2) {
            return s.substring(1, s.length() - 1);
        }
        return s;
    }

    private static String stripPrefix(String name, String prefix) {
        if (prefix != null && !prefix.isEmpty() && name.startsWith(prefix)) {
            return name.substring(prefix.length());
        }
        return name;
    }

    private static AnnotationNode findAnnotation(List<AnnotationNode> anns, String desc) {
        if (anns == null) return null;
        for (AnnotationNode an : anns) {
            if (desc.equals(an.desc)) return an;
        }
        return null;
    }

    private static List<AnnotationNode> concatAnnotations(List<AnnotationNode> a, List<AnnotationNode> b) {
        if (a == null && b == null) return List.of();
        if (a == null) return b;
        if (b == null) return a;
        List<AnnotationNode> out = new ArrayList<>(a.size() + b.size());
        out.addAll(a);
        out.addAll(b);
        return out;
    }

    private static boolean getBooleanAttr(AnnotationNode an, String name, boolean defaultVal) {
        if (an.values == null) return defaultVal;
        for (int i = 0; i + 1 < an.values.size(); i += 2) {
            if (name.equals(an.values.get(i)) && an.values.get(i + 1) instanceof Boolean b) {
                return b;
            }
        }
        return defaultVal;
    }

    private static String getStringAttr(AnnotationNode an, String name, String defaultVal) {
        if (an.values == null) return defaultVal;
        for (int i = 0; i + 1 < an.values.size(); i += 2) {
            if (name.equals(an.values.get(i)) && an.values.get(i + 1) instanceof String s) {
                return s;
            }
        }
        return defaultVal;
    }
}
