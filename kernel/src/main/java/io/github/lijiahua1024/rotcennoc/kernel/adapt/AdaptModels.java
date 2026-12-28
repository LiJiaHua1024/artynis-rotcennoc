package io.github.lijiahua1024.rotcennoc.kernel.adapt;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.BasicValue;
import org.objectweb.asm.tree.analysis.Frame;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * Shared data structures, annotation inspection/mutation utilities, and Mixin selector/match
 * helpers used by MixinAutoAdapter, rules R1-R6, and VanillaFallbackManager.
 */
public final class AdaptModels {
    private AdaptModels() {}

    public static final String MIXIN_DESC = "Lorg/spongepowered/asm/mixin/Mixin;";
    public static final String UNIQUE_DESC = "Lorg/spongepowered/asm/mixin/Unique;";
    public static final String SHADOW_DESC = "Lorg/spongepowered/asm/mixin/Shadow;";
    public static final String ACCESSOR_DESC = "Lorg/spongepowered/asm/mixin/gen/Accessor;";
    public static final String INVOKER_DESC = "Lorg/spongepowered/asm/mixin/gen/Invoker;";
    public static final String OVERWRITE_DESC = "Lorg/spongepowered/asm/mixin/Overwrite;";
    public static final String INJECT_DESC = "Lorg/spongepowered/asm/mixin/injection/Inject;";
    public static final String REDIRECT_DESC = "Lorg/spongepowered/asm/mixin/injection/Redirect;";
    public static final String MODIFY_ARG_DESC = "Lorg/spongepowered/asm/mixin/injection/ModifyArg;";
    public static final String MODIFY_ARGS_DESC = "Lorg/spongepowered/asm/mixin/injection/ModifyArgs;";
    public static final String MODIFY_VARIABLE_DESC = "Lorg/spongepowered/asm/mixin/injection/ModifyVariable;";
    public static final String MODIFY_CONSTANT_DESC = "Lorg/spongepowered/asm/mixin/injection/ModifyConstant;";
    public static final String AT_DESC = "Lorg/spongepowered/asm/mixin/injection/At;";
    public static final String LOCAL_CAPTURE_DESC = "Lorg/spongepowered/asm/mixin/injection/callback/LocalCapture;";

    public static final String ME_WRAP_OP_DESC = "Lcom/llamalad7/mixinextras/injector/wrapoperation/WrapOperation;";
    public static final String ME_WRAP_COND_V1_DESC = "Lcom/llamalad7/mixinextras/injector/WrapWithCondition;";
    public static final String ME_WRAP_COND_V2_DESC = "Lcom/llamalad7/mixinextras/injector/v2/WrapWithCondition;";
    public static final String ME_MODIFY_EXPR_DESC = "Lcom/llamalad7/mixinextras/injector/ModifyExpressionValue;";
    public static final String ME_MODIFY_RET_DESC = "Lcom/llamalad7/mixinextras/injector/ModifyReturnValue;";
    public static final String ME_MODIFY_RECV_DESC = "Lcom/llamalad7/mixinextras/injector/ModifyReceiver;";
    public static final String ME_WRAP_METHOD_DESC = "Lcom/llamalad7/mixinextras/injector/wrapmethod/WrapMethod;";
    public static final String ME_LOCAL_DESC = "Lcom/llamalad7/mixinextras/sugar/Local;";
    public static final String ME_OPERATION_INTERNAL = "com/llamalad7/mixinextras/injector/wrapoperation/Operation";

    public static final Map<String, String> MIXIN_ANNS = Map.ofEntries(
            Map.entry(INJECT_DESC, "@Inject"),
            Map.entry(REDIRECT_DESC, "@Redirect"),
            Map.entry(MODIFY_ARG_DESC, "@ModifyArg"),
            Map.entry(MODIFY_ARGS_DESC, "@ModifyArgs"),
            Map.entry(MODIFY_VARIABLE_DESC, "@ModifyVariable"),
            Map.entry(MODIFY_CONSTANT_DESC, "@ModifyConstant"),
            Map.entry(OVERWRITE_DESC, "@Overwrite"),
            Map.entry(ME_WRAP_OP_DESC, "@WrapOperation"),
            Map.entry(ME_WRAP_COND_V2_DESC, "@WrapWithCondition"),
            Map.entry(ME_WRAP_COND_V1_DESC, "@WrapWithCondition"),
            Map.entry(ME_MODIFY_EXPR_DESC, "@ModifyExpressionValue"),
            Map.entry(ME_MODIFY_RET_DESC, "@ModifyReturnValue"),
            Map.entry(ME_MODIFY_RECV_DESC, "@ModifyReceiver"),
            Map.entry(ME_WRAP_METHOD_DESC, "@WrapMethod")
    );

    public static final class Refmap {
        private final Map<String, Map<String, String>> mappings = new HashMap<>();

        public static Refmap empty() { return new Refmap(); }

        public static Refmap parse(String jsonText) {
            Refmap r = new Refmap();
            if (jsonText == null || jsonText.isBlank()) return r;
            JsonObject root = JsonParser.parseString(jsonText).getAsJsonObject();
            if (root.has("mappings") && root.get("mappings").isJsonObject()) {
                loadSection(r, root.getAsJsonObject("mappings"));
            }
            if (root.has("data") && root.get("data").isJsonObject()) {
                JsonObject data = root.getAsJsonObject("data");
                if (data.has("named:intermediary") && data.get("named:intermediary").isJsonObject()) {
                    loadSection(r, data.getAsJsonObject("named:intermediary"));
                }
            }
            return r;
        }

        private static void loadSection(Refmap r, JsonObject obj) {
            for (Map.Entry<String, JsonElement> e : obj.entrySet()) {
                if (!e.getValue().isJsonObject()) continue;
                Map<String, String> m = r.mappings.computeIfAbsent(e.getKey(), k -> new HashMap<>());
                for (Map.Entry<String, JsonElement> me : e.getValue().getAsJsonObject().entrySet()) {
                    if (me.getValue().isJsonPrimitive()) {
                        m.put(me.getKey(), me.getValue().getAsString());
                    }
                }
            }
        }

        public String remap(String mixinInternal, String raw) {
            if (raw == null) return null;
            Map<String, String> m = mappings.get(mixinInternal);
            if (m != null && m.containsKey(raw)) return m.get(raw);
            m = mappings.get(mixinInternal.replace('/', '.'));
            if (m != null && m.containsKey(raw)) return m.get(raw);
            return raw;
        }

        public void putForTest(String mixinInternal, String raw, String mapped) {
            mappings.computeIfAbsent(mixinInternal, k -> new HashMap<>()).put(raw, mapped);
        }
    }

    public static final class AtSpec {
        public AnnotationNode node;
        public String value;
        public String rawTarget;
        public String target;
        public int ordinal = -1;
        public int opcode = -1;
        public String shift = "NONE";
        public final List<String> args = new ArrayList<>();
        public String sliceId = "";
        public boolean remap = true;
    }

    public static final class SliceSpec {
        public AnnotationNode node;
        public String id = "";
        public AtSpec from;
        public AtSpec to;
    }

    public static final class ConstantSpec {
        public AnnotationNode node;
        public boolean hasInt, hasFloat, hasLong, hasDouble, hasString, hasClass, hasNull;
        public int intVal;
        public float floatVal;
        public long longVal;
        public double doubleVal;
        public String stringVal;
        public String classVal;
        public int ordinal = -1;
        public final List<String> expandZeroConditions = new ArrayList<>();
        public String sliceId = "";

        public String typeDescriptor() {
            if (hasInt) return "I";
            if (hasFloat) return "F";
            if (hasLong) return "J";
            if (hasDouble) return "D";
            if (hasString) return "Ljava/lang/String;";
            if (hasClass) return "Ljava/lang/Class;";
            return null;
        }
    }

    public static final class TargetMember {
        public String owner;
        public String name;
        public String desc;
        public boolean isField;
    }

    public record RuleOutcome(
            String ruleId,
            String detail,
            String effectiveHandlerName,
            String effectiveHandlerDesc
    ) {}

    public record AdaptedRecord(
            String modId,
            String configName,
            String mixinClass,
            String handlerName,
            String handlerDesc,
            String effectiveHandlerName,
            String effectiveHandlerDesc,
            String targetClass,
            String targetMethod,
            String ruleId,
            String detail,
            String traceId
    ) {}

    public record FallbackRecord(
            String layer,
            String modId,
            String mixinClass,
            String methodKey,
            String methodMojang,
            String reason,
            List<String> revertedMethods,
            List<String> missingForgeFeatures
    ) {}

    public static final class AdaptReport {
        private final List<AdaptedRecord> adapted = Collections.synchronizedList(new ArrayList<>());
        private final List<FallbackRecord> fallbacks = Collections.synchronizedList(new ArrayList<>());
        private final Set<String> seenFallbackKeys = Collections.synchronizedSet(new HashSet<>());

        public void addAdapted(AdaptedRecord rec) { adapted.add(rec); }

        public void removeAdaptedForMixin(String mixinClassDot) {
            if (mixinClassDot == null) return;
            synchronized (adapted) {
                adapted.removeIf(a -> mixinClassDot.equals(a.mixinClass()));
            }
        }

        public void addFallback(FallbackRecord rec) {
            String k = rec.layer() + "|" + rec.modId() + "|" + rec.mixinClass() + "|" + rec.methodKey();
            if (seenFallbackKeys.add(k)) {
                fallbacks.add(rec);
            }
        }

        public List<AdaptedRecord> adapted() { return List.copyOf(adapted); }
        public List<FallbackRecord> fallbacks() { return List.copyOf(fallbacks); }

        public void writeIfConfigured() {
            String outStr = MixinAdaptationConfig.reportOutPath();
            if (outStr == null || outStr.isBlank()) return;
            try {
                writeTo(Path.of(outStr).toAbsolutePath());
            } catch (IOException e) {
                throw new RuntimeException("Failed to write Task 10 adaptation report to " + outStr, e);
            }
        }

        public void writeTo(Path path) throws IOException {
            JsonObject root = new JsonObject();
            root.addProperty("adapt_enabled", MixinAdaptationConfig.isAdaptEnabled());
            root.addProperty("fallback_enabled", MixinAdaptationConfig.isFallbackEnabled());
            JsonArray aArr = new JsonArray();
            synchronized (adapted) {
                for (AdaptedRecord a : adapted) {
                    JsonObject o = new JsonObject();
                    o.addProperty("mod_id", a.modId());
                    o.addProperty("config", a.configName());
                    o.addProperty("mixin_class", a.mixinClass());
                    o.addProperty("handler_name", a.handlerName());
                    o.addProperty("handler_desc", a.handlerDesc());
                    o.addProperty("effective_handler_name", a.effectiveHandlerName());
                    o.addProperty("effective_handler_desc", a.effectiveHandlerDesc());
                    o.addProperty("target_class", a.targetClass());
                    o.addProperty("target_method", a.targetMethod());
                    o.addProperty("rule_id", a.ruleId());
                    o.addProperty("detail", a.detail());
                    o.addProperty("trace_id", a.traceId());
                    aArr.add(o);
                }
            }
            JsonArray fArr = new JsonArray();
            synchronized (fallbacks) {
                for (FallbackRecord f : fallbacks) {
                    JsonObject o = new JsonObject();
                    o.addProperty("layer", f.layer());
                    o.addProperty("mod_id", f.modId());
                    o.addProperty("mixin_class", f.mixinClass());
                    o.addProperty("method_key", f.methodKey());
                    o.addProperty("method_mojang", f.methodMojang());
                    o.addProperty("reason", f.reason());
                    JsonArray rm = new JsonArray();
                    for (String s : f.revertedMethods()) rm.add(s);
                    o.add("reverted_methods", rm);
                    JsonArray mf = new JsonArray();
                    for (String s : f.missingForgeFeatures()) mf.add(s);
                    o.add("missing_forge_features", mf);
                    fArr.add(o);
                }
            }
            root.add("adapted", aArr);
            root.add("fallbacks", fArr);
            if (path.getParent() != null) Files.createDirectories(path.getParent());
            Files.writeString(path, new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(root), StandardCharsets.UTF_8);
        }
    }

    // ---- Annotation helpers ----

    public static Object getAnnValue(AnnotationNode an, String key) {
        if (an == null || an.values == null) return null;
        for (int i = 0; i + 1 < an.values.size(); i += 2) {
            if (key.equals(an.values.get(i))) return an.values.get(i + 1);
        }
        return null;
    }

    public static void setAnnValue(AnnotationNode an, String key, Object val) {
        if (an == null) return;
        if (an.values == null) an.values = new ArrayList<>();
        for (int i = 0; i + 1 < an.values.size(); i += 2) {
            if (key.equals(an.values.get(i))) {
                an.values.set(i + 1, val);
                return;
            }
        }
        an.values.add(key);
        an.values.add(val);
    }

    public static void removeAnnValue(AnnotationNode an, String key) {
        if (an == null || an.values == null) return;
        for (int i = 0; i + 1 < an.values.size(); i += 2) {
            if (key.equals(an.values.get(i))) {
                an.values.remove(i + 1);
                an.values.remove(i);
                return;
            }
        }
    }

    public static AnnotationNode cloneAnnotation(AnnotationNode src) {
        if (src == null) return null;
        AnnotationNode copy = new AnnotationNode(Opcodes.ASM9, src.desc);
        src.accept(copy);
        return copy;
    }

    public static AnnotationNode findAnnotation(List<AnnotationNode> vis, List<AnnotationNode> invis, String desc) {
        if (vis != null) for (AnnotationNode a : vis) if (desc.equals(a.desc)) return a;
        if (invis != null) for (AnnotationNode a : invis) if (desc.equals(a.desc)) return a;
        return null;
    }

    public static List<AnnotationNode> allAnnotations(MethodNode mn) {
        List<AnnotationNode> out = new ArrayList<>();
        if (mn.visibleAnnotations != null) out.addAll(mn.visibleAnnotations);
        if (mn.invisibleAnnotations != null) out.addAll(mn.invisibleAnnotations);
        return out;
    }

    public static boolean isAnnotationVisible(MethodNode mn, AnnotationNode target) {
        return mn.visibleAnnotations != null && mn.visibleAnnotations.contains(target);
    }

    public static void removeAnnotation(MethodNode mn, AnnotationNode target) {
        if (mn.visibleAnnotations != null) mn.visibleAnnotations.remove(target);
        if (mn.invisibleAnnotations != null) mn.invisibleAnnotations.remove(target);
    }

    public static void addAnnotation(MethodNode mn, AnnotationNode ann, boolean visible) {
        if (visible) {
            if (mn.visibleAnnotations == null) mn.visibleAnnotations = new ArrayList<>();
            mn.visibleAnnotations.add(ann);
        } else {
            if (mn.invisibleAnnotations == null) mn.invisibleAnnotations = new ArrayList<>();
            mn.invisibleAnnotations.add(ann);
        }
    }

    // ---- Parsing Mixin @At, @Slice, @Constant, and target selectors ----

    public static AtSpec parseAt(AnnotationNode an, Refmap refmap, String mixinInternal, boolean defaultRemap) {
        AtSpec spec = new AtSpec();
        spec.node = an;
        spec.value = (String) getAnnValue(an, "value");
        spec.rawTarget = (String) getAnnValue(an, "target");
        Boolean atRemap = (Boolean) getAnnValue(an, "remap");
        boolean doRemap = atRemap != null ? atRemap : defaultRemap;
        spec.remap = doRemap;
        if (spec.rawTarget != null) {
            spec.target = doRemap ? refmap.remap(mixinInternal, spec.rawTarget) : spec.rawTarget;
        }
        Integer ord = (Integer) getAnnValue(an, "ordinal");
        if (ord != null) spec.ordinal = ord;
        Integer opc = (Integer) getAnnValue(an, "opcode");
        if (opc != null) spec.opcode = opc;
        String[] sh = (String[]) getAnnValue(an, "shift");
        if (sh != null && sh.length == 2) spec.shift = sh[1];
        Object argsObj = getAnnValue(an, "args");
        if (argsObj instanceof List<?> list) {
            for (Object o : list) {
                String s = String.valueOf(o);
                if (doRemap && s.startsWith("class=")) {
                    spec.args.add("class=" + refmap.remap(mixinInternal, s.substring(6)));
                } else {
                    spec.args.add(s);
                }
            }
        }
        String sid = (String) getAnnValue(an, "slice");
        if (sid != null) spec.sliceId = sid;
        return spec;
    }

    public static SliceSpec parseSlice(AnnotationNode an, Refmap refmap, String mixinInternal, boolean defaultRemap) {
        SliceSpec sp = new SliceSpec();
        sp.node = an;
        String id = (String) getAnnValue(an, "id");
        if (id != null) sp.id = id;
        AnnotationNode from = (AnnotationNode) getAnnValue(an, "from");
        if (from != null) sp.from = parseAt(from, refmap, mixinInternal, defaultRemap);
        AnnotationNode to = (AnnotationNode) getAnnValue(an, "to");
        if (to != null) sp.to = parseAt(to, refmap, mixinInternal, defaultRemap);
        return sp;
    }

    public static ConstantSpec parseConstant(AnnotationNode an) {
        ConstantSpec cs = new ConstantSpec();
        cs.node = an;
        Object iv = getAnnValue(an, "intValue");
        if (iv instanceof Integer i) { cs.hasInt = true; cs.intVal = i; }
        Object fv = getAnnValue(an, "floatValue");
        if (fv instanceof Float f) { cs.hasFloat = true; cs.floatVal = f; }
        Object lv = getAnnValue(an, "longValue");
        if (lv instanceof Long l) { cs.hasLong = true; cs.longVal = l; }
        Object dv = getAnnValue(an, "doubleValue");
        if (dv instanceof Double d) { cs.hasDouble = true; cs.doubleVal = d; }
        Object sv = getAnnValue(an, "stringValue");
        if (sv instanceof String s) { cs.hasString = true; cs.stringVal = s; }
        Object cv = getAnnValue(an, "classValue");
        if (cv instanceof Type t) { cs.hasClass = true; cs.classVal = t.getInternalName(); }
        Object nv = getAnnValue(an, "nullValue");
        if (nv instanceof Boolean b && b) { cs.hasNull = true; }
        Integer ord = (Integer) getAnnValue(an, "ordinal");
        if (ord != null) cs.ordinal = ord;
        Object ezc = getAnnValue(an, "expandZeroConditions");
        if (ezc instanceof List<?> list) {
            for (Object o : list) if (o instanceof String[] arr && arr.length == 2) cs.expandZeroConditions.add(arr[1]);
        }
        String sid = (String) getAnnValue(an, "slice");
        if (sid != null) cs.sliceId = sid;
        return cs;
    }

    public static Map<String, SliceSpec> parseSlices(AnnotationNode ann, Refmap refmap, String mixinInternal, boolean remap) {
        Map<String, SliceSpec> slices = new LinkedHashMap<>();
        Object sliceObj = getAnnValue(ann, "slice");
        if (sliceObj instanceof AnnotationNode san) {
            SliceSpec sp = parseSlice(san, refmap, mixinInternal, remap);
            slices.put(sp.id, sp);
        } else if (sliceObj instanceof List<?> list) {
            for (Object o : list) {
                if (o instanceof AnnotationNode san) {
                    SliceSpec sp = parseSlice(san, refmap, mixinInternal, remap);
                    slices.put(sp.id, sp);
                }
            }
        }
        return slices;
    }

    public static List<AtSpec> parseAts(AnnotationNode ann, Refmap refmap, String mixinInternal, boolean remap) {
        List<AtSpec> ats = new ArrayList<>();
        Object atObj = getAnnValue(ann, "at");
        if (atObj instanceof AnnotationNode aan) {
            ats.add(parseAt(aan, refmap, mixinInternal, remap));
        } else if (atObj instanceof List<?> list) {
            for (Object o : list) {
                if (o instanceof AnnotationNode aan) {
                    ats.add(parseAt(aan, refmap, mixinInternal, remap));
                }
            }
        }
        return ats;
    }

    public static TargetMember parseTargetSelector(String s) {
        if (s == null || s.isEmpty()) return null;
        s = s.trim().replaceAll("\\s*:\\s*", ":");
        s = s.replaceAll("\\{\\d*,?\\d*\\}(?=:|\\(|$)", "");
        s = s.replaceAll("[*+](?=:|\\(|$)", "");
        TargetMember tm = new TargetMember();
        if (s.startsWith("L") && s.contains(";")) {
            int semi = s.indexOf(';');
            tm.owner = s.substring(1, semi).replace('.', '/');
            String rest = s.substring(semi + 1);
            if (rest.isEmpty()) return tm;
            int paren = rest.indexOf('(');
            int colon = rest.indexOf(':');
            if (paren >= 0 && (colon < 0 || paren < colon)) {
                tm.name = rest.substring(0, paren);
                tm.desc = rest.substring(paren);
            } else if (colon >= 0) {
                tm.name = rest.substring(0, colon);
                tm.desc = rest.substring(colon + 1);
                tm.isField = true;
            } else {
                tm.name = rest;
            }
            return tm;
        }
        int paren = s.indexOf('(');
        int colon = s.indexOf(':');
        if (paren >= 0 && (colon < 0 || paren < colon)) {
            String left = s.substring(0, paren);
            tm.desc = s.substring(paren);
            int dot = left.lastIndexOf('.');
            if (dot >= 0) { tm.owner = left.substring(0, dot).replace('.', '/'); tm.name = left.substring(dot + 1); }
            else tm.name = left;
            return tm;
        }
        if (colon >= 0) {
            String left = s.substring(0, colon);
            tm.desc = s.substring(colon + 1);
            tm.isField = true;
            int dot = left.lastIndexOf('.');
            if (dot >= 0) { tm.owner = left.substring(0, dot).replace('.', '/'); tm.name = left.substring(dot + 1); }
            else tm.name = left;
            return tm;
        }
        tm.name = s;
        return tm;
    }

    public static List<MethodNode> resolveTargetMethods(ClassNode targetCn, String selector, String fallbackDesc) {
        List<MethodNode> out = new ArrayList<>();
        if (targetCn == null || selector == null || selector.isEmpty()) return out;
        TargetMember tm = parseTargetSelector(selector);
        if (tm == null) return out;
        String name = tm.name;
        String desc = tm.desc != null ? tm.desc : fallbackDesc;
        if ("*".equals(name)) { out.addAll(targetCn.methods); return out; }
        for (MethodNode mn : targetCn.methods) {
            if (name != null && !name.equals(mn.name)) continue;
            if (desc != null && !desc.equals(mn.desc)) continue;
            out.add(mn);
        }
        if (out.isEmpty() && name != null && desc != null && fallbackDesc != null) {
            for (MethodNode mn : targetCn.methods) if (name.equals(mn.name)) out.add(mn);
        }
        return out;
    }

    public static int[] resolveSliceRange(MethodNode mn, SliceSpec slice) {
        int start = 0;
        int end = mn.instructions.size() - 1;
        if (slice == null) return new int[]{start, end};
        if (slice.from != null) {
            List<Integer> fm = findAtMatches(mn, slice.from, 0, end);
            if (fm == null) return null;
            if (fm.isEmpty()) return new int[]{-1, -1};
            int pick = slice.from.ordinal >= 0 ? slice.from.ordinal : 0;
            if (pick >= fm.size()) return new int[]{-1, -1};
            start = fm.get(pick);
        }
        if (slice.to != null) {
            List<Integer> tm = findAtMatches(mn, slice.to, start, end);
            if (tm == null) return null;
            if (tm.isEmpty()) return new int[]{-1, -1};
            int pick = slice.to.ordinal >= 0 ? slice.to.ordinal : 0;
            if (pick >= tm.size()) return new int[]{-1, -1};
            end = tm.get(pick);
        }
        return new int[]{start, end};
    }

    /**
     * Context-aware @At matching mirroring Sponge Mixin's BeforeLoadLocal / AfterStoreLocal:
     * for {@code @ModifyVariable} with {@code LOAD}/{@code STORE} and no explicit opcode, filters
     * by the target variable type's load/store opcode AND — when frames and annotation discriminator
     * are available — matches ONLY instructions referencing the discriminated local variable slot
     * ({@code vin.var == resolvedSlot}), matching Sponge Mixin's exact per-slot ordinal counting.
     */
    public static List<Integer> findAtMatches(
            MethodNode mn,
            AtSpec at,
            int startIdx,
            int endIdx,
            String annType,
            MethodNode handlerMn,
            AnnotationNode injectorAnn,
            Frame<BasicValue>[] frames
    ) {
        if (at != null && at.opcode < 0 && "@ModifyVariable".equals(annType) && handlerMn != null
                && ("LOAD".equals(at.value) || "STORE".equals(at.value))) {
            Type targetType = Type.getReturnType(handlerMn.desc);
            if (targetType != null && targetType.getSort() != Type.VOID) {
                boolean isStore = "STORE".equals(at.value);
                int typedOp = targetType.getOpcode(isStore ? Opcodes.ISTORE : Opcodes.ILOAD);
                String targetDesc = targetType.getDescriptor();
                boolean canDiscriminate = injectorAnn != null && frames != null && getAnnValue(injectorAnn, "name") == null;
                Integer discIndex = canDiscriminate ? (Integer) getAnnValue(injectorAnn, "index") : null;
                Integer discOrdinal = canDiscriminate ? (Integer) getAnnValue(injectorAnn, "ordinal") : null;
                boolean argsOnly = canDiscriminate && Boolean.TRUE.equals(getAnnValue(injectorAnn, "argsOnly"));
                int firstLocal = firstNonParamSlot(mn);

                List<Integer> out = new ArrayList<>();
                int lo = Math.max(0, startIdx);
                int hi = Math.min(mn.instructions.size() - 1, endIdx);
                for (int i = lo; i <= hi; i++) {
                    AbstractInsnNode insn = mn.instructions.get(i);
                    if (insn.getOpcode() != typedOp || !(insn instanceof VarInsnNode vin)) continue;
                    if (canDiscriminate) {
                        int fi = isStore ? BytecodeAligner.nextFrameIndex(frames, i) : i;
                        if (fi >= 0 && fi < frames.length && frames[fi] != null) {
                            int resolved = resolveModifyVarSlotAtFrame(
                                    frames[fi], targetDesc, discIndex, discOrdinal, argsOnly, firstLocal
                            );
                            if (resolved != vin.var) {
                                continue;
                            }
                        }
                    }
                    out.add(i);
                }
                return out;
            }
        }
        return findAtMatches(mn, at, startIdx, endIdx, annType, handlerMn);
    }

    private static int resolveModifyVarSlotAtFrame(
            Frame<BasicValue> f,
            String targetDesc,
            Integer discIndex,
            Integer discOrdinal,
            boolean argsOnly,
            int firstLocal
    ) {
        if (discIndex != null && discIndex >= 0) {
            if (argsOnly && discIndex >= firstLocal) return -1;
            return BytecodeAligner.localTypeMatches(BytecodeAligner.slotType(f, discIndex), targetDesc) ? discIndex : -1;
        }
        List<Integer> slots = BytecodeAligner.matchingSlots(f, targetDesc, 0);
        if (argsOnly) {
            slots.removeIf(s -> s >= firstLocal);
        }
        if (discOrdinal != null && discOrdinal >= 0) {
            return discOrdinal < slots.size() ? slots.get(discOrdinal) : -1;
        }
        return slots.size() == 1 ? slots.get(0) : -1;
    }

    /**
     * Context-aware @At matching: for {@code @ModifyVariable} with {@code LOAD}/{@code STORE} and no
     * explicit opcode, Sponge Mixin filters strictly by the load/store opcode matching the handler's
     * target variable type (e.g. FLOAD for float, DLOAD for double, ALOAD for reference).
     */
    public static List<Integer> findAtMatches(
            MethodNode mn,
            AtSpec at,
            int startIdx,
            int endIdx,
            String annType,
            MethodNode handlerMn
    ) {
        if (at != null && at.opcode < 0 && "@ModifyVariable".equals(annType) && handlerMn != null
                && ("LOAD".equals(at.value) || "STORE".equals(at.value))) {
            Type targetType = Type.getReturnType(handlerMn.desc);
            if (targetType != null && targetType.getSort() != Type.VOID) {
                int typedOp = targetType.getOpcode("STORE".equals(at.value) ? Opcodes.ISTORE : Opcodes.ILOAD);
                List<Integer> out = new ArrayList<>();
                int lo = Math.max(0, startIdx);
                int hi = Math.min(mn.instructions.size() - 1, endIdx);
                for (int i = lo; i <= hi; i++) {
                    if (mn.instructions.get(i).getOpcode() == typedOp) {
                        out.add(i);
                    }
                }
                return out;
            }
        }
        return findAtMatches(mn, at, startIdx, endIdx);
    }

    public static List<Integer> findAtMatches(MethodNode mn, AtSpec at, int startIdx, int endIdx) {
        List<Integer> matches = new ArrayList<>();
        if (at == null || at.value == null) return matches;
        String kind = at.value;
        int n = mn.instructions.size();
        int lo = Math.max(0, startIdx);
        int hi = Math.min(n - 1, endIdx);

        if ("HEAD".equals(kind)) {
            for (int i = lo; i <= hi; i++) if (mn.instructions.get(i).getOpcode() >= 0) { matches.add(i); break; }
            return matches;
        }
        if ("TAIL".equals(kind)) {
            for (int i = hi; i >= lo; i--) {
                int op = mn.instructions.get(i).getOpcode();
                if (op >= Opcodes.IRETURN && op <= Opcodes.RETURN) { matches.add(i); break; }
            }
            return matches;
        }
        if ("RETURN".equals(kind)) {
            for (int i = lo; i <= hi; i++) {
                int op = mn.instructions.get(i).getOpcode();
                if (op >= Opcodes.IRETURN && op <= Opcodes.RETURN) matches.add(i);
            }
            return matches;
        }
        if ("INVOKE".equals(kind) || "INVOKE_ASSIGN".equals(kind) || "INVOKE_STRING".equals(kind)) {
            TargetMember tm = parseTargetSelector(at.target);
            if (tm == null || tm.name == null) return null;
            for (int i = lo; i <= hi; i++) {
                AbstractInsnNode insn = mn.instructions.get(i);
                if (insn instanceof MethodInsnNode min) {
                    if (tm.owner != null && !tm.owner.equals(min.owner)) continue;
                    if (!tm.name.equals(min.name)) continue;
                    if (tm.desc != null && !tm.desc.equals(min.desc)) continue;
                    if (at.opcode >= 0 && min.getOpcode() != at.opcode) continue;
                    matches.add(i);
                }
            }
            return matches;
        }
        if ("FIELD".equals(kind)) {
            TargetMember tm = parseTargetSelector(at.target);
            if (tm == null || tm.name == null) return null;
            for (int i = lo; i <= hi; i++) {
                AbstractInsnNode insn = mn.instructions.get(i);
                if (insn instanceof FieldInsnNode fin) {
                    if (tm.owner != null && !tm.owner.equals(fin.owner)) continue;
                    if (!tm.name.equals(fin.name)) continue;
                    if (tm.desc != null && !tm.desc.equals(fin.desc)) continue;
                    if (at.opcode >= 0 && fin.getOpcode() != at.opcode) continue;
                    matches.add(i);
                }
            }
            return matches;
        }
        if ("NEW".equals(kind)) {
            String targetClass = null;
            String ctorDesc = null;
            if (at.target != null && !at.target.isEmpty()) {
                String t = at.target.trim();
                int paren = t.indexOf('(');
                if (paren >= 0) {
                    ctorDesc = t.substring(paren);
                    int r = ctorDesc.indexOf(')');
                    if (r >= 0 && r + 1 < ctorDesc.length() && ctorDesc.charAt(r + 1) == 'L') {
                        String ret = ctorDesc.substring(r + 2);
                        if (ret.endsWith(";")) ret = ret.substring(0, ret.length() - 1);
                        targetClass = ret.replace('.', '/');
                        ctorDesc = ctorDesc.substring(0, r + 1) + "V";
                    } else {
                        TargetMember tm = parseTargetSelector(t);
                        if (tm != null) targetClass = tm.owner != null ? tm.owner : tm.name;
                    }
                } else {
                    if (t.startsWith("L") && t.endsWith(";")) t = t.substring(1, t.length() - 1);
                    targetClass = t.replace('.', '/');
                }
            }
            for (String a : at.args) {
                if (a.startsWith("class=")) {
                    String c = a.substring(6).replace('.', '/');
                    if (c.startsWith("L") && c.endsWith(";")) c = c.substring(1, c.length() - 1);
                    targetClass = c;
                }
            }
            if (targetClass == null) return null;
            for (int i = lo; i <= hi; i++) {
                AbstractInsnNode insn = mn.instructions.get(i);
                if (insn instanceof TypeInsnNode tin && tin.getOpcode() == Opcodes.NEW && targetClass.equals(tin.desc)) {
                    if (ctorDesc != null) {
                        boolean matchedCtor = false;
                        for (int j = i + 1; j <= Math.min(hi, i + 40); j++) {
                            AbstractInsnNode next = mn.instructions.get(j);
                            if (next instanceof MethodInsnNode min && min.getOpcode() == Opcodes.INVOKESPECIAL
                                    && min.owner.equals(targetClass) && min.name.equals("<init>") && min.desc.equals(ctorDesc)) {
                                matchedCtor = true;
                                break;
                            }
                        }
                        if (!matchedCtor) continue;
                    }
                    matches.add(i);
                }
            }
            return matches;
        }
        if ("CONSTANT".equals(kind)) {
            ConstantSpec cs = new ConstantSpec();
            for (String a : at.args) {
                int eq = a.indexOf('=');
                if (eq < 0) continue;
                String k = a.substring(0, eq).trim();
                String v = a.substring(eq + 1).trim();
                try {
                    switch (k) {
                        case "intValue" -> { cs.hasInt = true; cs.intVal = Integer.parseInt(v); }
                        case "floatValue" -> { cs.hasFloat = true; cs.floatVal = Float.parseFloat(v); }
                        case "longValue" -> { cs.hasLong = true; cs.longVal = Long.parseLong(v); }
                        case "doubleValue" -> { cs.hasDouble = true; cs.doubleVal = Double.parseDouble(v); }
                        case "stringValue" -> { cs.hasString = true; cs.stringVal = v; }
                        case "nullValue" -> { cs.hasNull = Boolean.parseBoolean(v); }
                        case "classValue" -> {
                            cs.hasClass = true;
                            String c = v.replace('.', '/');
                            if (c.startsWith("L") && c.endsWith(";")) c = c.substring(1, c.length() - 1);
                            cs.classVal = c;
                        }
                        case "expandZeroConditions" -> cs.expandZeroConditions.add(v);
                    }
                } catch (NumberFormatException e) {
                    return null;
                }
            }
            return findConstantMatches(mn, cs, lo, hi);
        }
        if ("JUMP".equals(kind)) {
            for (int i = lo; i <= hi; i++) {
                AbstractInsnNode insn = mn.instructions.get(i);
                if (insn instanceof JumpInsnNode && (at.opcode < 0 || insn.getOpcode() == at.opcode)) matches.add(i);
            }
            return matches;
        }
        if ("STORE".equals(kind) || "LOAD".equals(kind)) {
            boolean isStore = "STORE".equals(kind);
            for (int i = lo; i <= hi; i++) {
                int op = mn.instructions.get(i).getOpcode();
                if (at.opcode >= 0) { if (op == at.opcode) matches.add(i); }
                else if (isStore && op >= Opcodes.ISTORE && op <= Opcodes.ASTORE) matches.add(i);
                else if (!isStore && op >= Opcodes.ILOAD && op <= Opcodes.ALOAD) matches.add(i);
            }
            return matches;
        }
        if (kind.contains("EXPRESSION") || "CUSTOM".equals(kind)) return null;
        if ("INSTANCEOF".equals(kind) || "CHECKCAST".equals(kind)) {
            int expectedOp = "INSTANCEOF".equals(kind) ? Opcodes.INSTANCEOF : Opcodes.CHECKCAST;
            String t = at.target;
            if (t != null) {
                t = t.trim().replace('.', '/');
                if (t.startsWith("L") && t.endsWith(";")) t = t.substring(1, t.length() - 1);
            }
            for (int i = lo; i <= hi; i++) {
                AbstractInsnNode insn = mn.instructions.get(i);
                if (insn instanceof TypeInsnNode tin && tin.getOpcode() == expectedOp
                        && (t == null || t.isEmpty() || t.equals(tin.desc))) matches.add(i);
            }
            return matches;
        }
        if (at.opcode >= 0) {
            for (int i = lo; i <= hi; i++) if (mn.instructions.get(i).getOpcode() == at.opcode) matches.add(i);
            return matches;
        }
        return null;
    }

    public static List<Integer> findConstantMatches(MethodNode mn, ConstantSpec cs, int lo, int hi) {
        List<Integer> matches = new ArrayList<>();
        if (!(cs.hasInt || cs.hasFloat || cs.hasLong || cs.hasDouble || cs.hasString || cs.hasClass || cs.hasNull)) return null;
        for (int i = lo; i <= hi; i++) {
            AbstractInsnNode insn = mn.instructions.get(i);
            int op = insn.getOpcode();
            if (cs.hasNull && op == Opcodes.ACONST_NULL) { matches.add(i); continue; }
            if (cs.hasInt) {
                Integer val = getIntConst(insn);
                if (val != null && val == cs.intVal) { matches.add(i); continue; }
                if (cs.intVal == 0 && !cs.expandZeroConditions.isEmpty() && insn instanceof JumpInsnNode
                        && op >= Opcodes.IFEQ && op <= Opcodes.IFLE) { matches.add(i); continue; }
            }
            if (cs.hasFloat) {
                Float val = getFloatConst(insn);
                if (val != null && Float.compare(val, cs.floatVal) == 0) { matches.add(i); continue; }
            }
            if (cs.hasLong) {
                Long val = getLongConst(insn);
                if (val != null && val == cs.longVal) { matches.add(i); continue; }
            }
            if (cs.hasDouble) {
                Double val = getDoubleConst(insn);
                if (val != null && Double.compare(val, cs.doubleVal) == 0) { matches.add(i); continue; }
            }
            if (cs.hasString && insn instanceof LdcInsnNode ldc && cs.stringVal.equals(ldc.cst)) { matches.add(i); continue; }
            if (cs.hasClass && insn instanceof LdcInsnNode ldc && ldc.cst instanceof Type t && cs.classVal.equals(t.getInternalName())) matches.add(i);
        }
        return matches;
    }

    public static Integer getIntConst(AbstractInsnNode insn) {
        int op = insn.getOpcode();
        if (op >= Opcodes.ICONST_M1 && op <= Opcodes.ICONST_5) return op - Opcodes.ICONST_0;
        if (insn instanceof IntInsnNode iin && (op == Opcodes.BIPUSH || op == Opcodes.SIPUSH)) return iin.operand;
        if (insn instanceof LdcInsnNode ldc && ldc.cst instanceof Integer iv) return iv;
        return null;
    }

    public static Float getFloatConst(AbstractInsnNode insn) {
        int op = insn.getOpcode();
        if (op == Opcodes.FCONST_0) return 0f;
        if (op == Opcodes.FCONST_1) return 1f;
        if (op == Opcodes.FCONST_2) return 2f;
        if (insn instanceof LdcInsnNode ldc && ldc.cst instanceof Float fv) return fv;
        return null;
    }

    public static Long getLongConst(AbstractInsnNode insn) {
        int op = insn.getOpcode();
        if (op == Opcodes.LCONST_0) return 0L;
        if (op == Opcodes.LCONST_1) return 1L;
        if (insn instanceof LdcInsnNode ldc && ldc.cst instanceof Long lv) return lv;
        return null;
    }

    public static Double getDoubleConst(AbstractInsnNode insn) {
        int op = insn.getOpcode();
        if (op == Opcodes.DCONST_0) return 0.0;
        if (op == Opcodes.DCONST_1) return 1.0;
        if (insn instanceof LdcInsnNode ldc && ldc.cst instanceof Double dv) return dv;
        return null;
    }

    public static String formatMethodTarget(MethodInsnNode min) {
        return "L" + min.owner + ";" + min.name + min.desc;
    }

    public static String formatFieldTarget(FieldInsnNode fin) {
        return "L" + fin.owner + ";" + fin.name + ":" + fin.desc;
    }

    public static MethodNode findMethod(ClassNode cn, String name, String desc) {
        if (cn == null || cn.methods == null) return null;
        for (MethodNode mn : cn.methods) {
            if (mn.name.equals(name) && mn.desc.equals(desc)) return mn;
        }
        return null;
    }

    public static FieldNode findField(ClassNode cn, String name, String desc) {
        if (cn == null || cn.fields == null) return null;
        for (FieldNode fn : cn.fields) {
            if (fn.name.equals(name) && (desc == null || fn.desc.equals(desc))) return fn;
        }
        return null;
    }

    public static int firstNonParamSlot(MethodNode mn) {
        int slot = ((mn.access & Opcodes.ACC_STATIC) != 0) ? 0 : 1;
        for (Type arg : Type.getArgumentTypes(mn.desc)) slot += arg.getSize();
        return slot;
    }

    public static boolean sameInsnList(MethodNode a, MethodNode b) {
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

    public static List<AbstractInsnNode> realInsns(InsnList list) {
        List<AbstractInsnNode> out = new ArrayList<>();
        if (list == null) return out;
        for (AbstractInsnNode n = list.getFirst(); n != null; n = n.getNext()) {
            if (n.getOpcode() >= 0) out.add(n);
        }
        return out;
    }
}
