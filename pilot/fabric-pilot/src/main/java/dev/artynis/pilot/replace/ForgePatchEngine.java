package dev.artynis.pilot.replace;

import dev.artynis.pilot.probe.PilotModeConfig;
import org.objectweb.asm.*;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.Remapper;
import org.objectweb.asm.tree.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/**
 * Extracts Forge 47.4.32 patched methods/fields/superclass from forge-1.20.1-47.4.32-client.jar,
 * remaps SRG -> Intermediary, and applies them onto Fabric vanilla ClassNodes.
 */
public final class ForgePatchEngine {
    public static final Logger LOGGER = LoggerFactory.getLogger("pilot-replace");

    // Target Intermediary internal names
    public static final String CLS_LIVING_ENTITY = "net/minecraft/class_1309";
    public static final String CLS_SERVER_PLAYER_GAME_MODE = "net/minecraft/class_3225";
    public static final String CLS_ITEM_STACK = "net/minecraft/class_1799";
    public static final String CLS_ITEM = "net/minecraft/class_1792";
    public static final String CLS_HOLDER = "net/minecraft/class_6880";
    public static final String CLS_BLOCK_STATE = "net/minecraft/class_2680";
    public static final String CLS_EXPLOSION = "net/minecraft/class_1927";
    public static final String CLS_CHAT_SCREEN = "net/minecraft/class_408";

    private static volatile ForgePatchEngine INSTANCE;

    private final Map<String, ClassNode> remappedForgeClasses = new HashMap<>();

    public static synchronized ForgePatchEngine get() {
        if (INSTANCE == null) {
            INSTANCE = new ForgePatchEngine();
        }
        return INSTANCE;
    }

    private ForgePatchEngine() {
        try {
            long t0 = System.currentTimeMillis();
            SrgToInterMapper mapper = new SrgToInterMapper();
            mapper.load(
                    Paths.get(PilotModeConfig.mojangMappingsPath()),
                    Paths.get(PilotModeConfig.mcpConfigZipPath()),
                    Paths.get(PilotModeConfig.intermediaryJarPath()),
                    Paths.get(PilotModeConfig.vanillaSrgJarPath())
            );
            Remapper remapper = mapper.createRemapper();

            Set<String> neededMoj = Set.of(
                    "net/minecraft/world/entity/LivingEntity",
                    "net/minecraft/server/level/ServerPlayerGameMode",
                    "net/minecraft/world/item/ItemStack",
                    "net/minecraft/core/Holder",
                    "net/minecraft/world/level/Explosion",
                    "net/minecraft/client/gui/screens/ChatScreen"
            );
            try (ZipFile zf = new ZipFile(PilotModeConfig.forgeClientJarPath())) {
                for (String moj : neededMoj) {
                    ZipEntry ze = zf.getEntry(moj + ".class");
                    if (ze == null) {
                        throw new IllegalStateException("Missing class in Forge jar: " + moj);
                    }
                    try (InputStream is = zf.getInputStream(ze)) {
                        ClassNode cn = new ClassNode();
                        new ClassReader(is.readAllBytes()).accept(new ClassRemapper(cn, remapper), 0);
                        remappedForgeClasses.put(cn.name, cn);
                    }
                }
            }
            LOGGER.info("ForgePatchEngine initialized {} remapped Forge classes in {}ms",
                    remappedForgeClasses.size(), System.currentTimeMillis() - t0);
        } catch (Exception e) {
            throw new RuntimeException("Failed to initialize ForgePatchEngine", e);
        }
    }

    public Set<String> targetInternalClasses() {
        Set<String> targets = new LinkedHashSet<>();
        if (PilotModeConfig.isSampleEnabled("S1")) targets.add(CLS_LIVING_ENTITY);
        if (PilotModeConfig.isSampleEnabled("S2")) {
            targets.add(CLS_SERVER_PLAYER_GAME_MODE);
            targets.add(CLS_BLOCK_STATE);
            targets.add(CLS_ITEM_STACK);
        }
        if (PilotModeConfig.isSampleEnabled("S3")) {
            targets.add(CLS_ITEM_STACK);
            targets.add(CLS_ITEM);
            targets.add(CLS_HOLDER);
        }
        if (PilotModeConfig.isSampleEnabled("S4")) {
            targets.add(CLS_EXPLOSION);
            targets.add(CLS_BLOCK_STATE);
        }
        if (PilotModeConfig.isSampleEnabled("S5")) targets.add(CLS_CHAT_SCREEN);
        return targets;
    }

    /** Applies all enabled sample replacements to the given vanilla Intermediary ClassNode. */
    public boolean transformClassNode(ClassNode target) {
        boolean changed = false;
        String name = target.name;

        // S1: LivingEntity.m_6475_ -> method_6074(Lnet/minecraft/class_1282;F)V
        if (CLS_LIVING_ENTITY.equals(name) && PilotModeConfig.isSampleEnabled("S1")) {
            ClassNode forge = remappedForgeClasses.get(CLS_LIVING_ENTITY);
            replaceOrAddMethod(target, forge, "method_6074", "(Lnet/minecraft/class_1282;F)V", true);
            changed = true;
            LOGGER.info("[Replace] Applied S1 to {}", name);
        }

        // S2: ServerPlayerGameMode.m_9280_ -> method_14266(Lnet/minecraft/class_2338;)Z + removeBlock
        if (CLS_SERVER_PLAYER_GAME_MODE.equals(name) && PilotModeConfig.isSampleEnabled("S2")) {
            ClassNode forge = remappedForgeClasses.get(CLS_SERVER_PLAYER_GAME_MODE);
            replaceOrAddMethod(target, forge, "method_14266", "(Lnet/minecraft/class_2338;)Z", true);
            replaceOrAddMethod(target, forge, "removeBlock", "(Lnet/minecraft/class_2338;Z)Z", true);
            changed = true;
            LOGGER.info("[Replace] Applied S2 to {}", name);
        }

        // Supporting probe interface on BlockState (for S2 and S4 Forge calls)
        if (CLS_BLOCK_STATE.equals(name) && (PilotModeConfig.isSampleEnabled("S2") || PilotModeConfig.isSampleEnabled("S4"))) {
            addInterface(target, "net/minecraftforge/common/extensions/IForgeBlockState");
            changed = true;
        }

        // Supporting probe interface on Item (for S3 ItemStack Forge ctors calling isDamageable/initCapabilities)
        if (CLS_ITEM.equals(name) && PilotModeConfig.isSampleEnabled("S3")) {
            addInterface(target, "net/minecraftforge/common/extensions/IForgeItem");
            changed = true;
        }

        // Cross-class Forge patch dependency for S3: Holder extends Supplier<T> with default get() -> value()
        if (CLS_HOLDER.equals(name) && PilotModeConfig.isSampleEnabled("S3")) {
            ClassNode forge = remappedForgeClasses.get(CLS_HOLDER);
            addInterface(target, "java/util/function/Supplier");
            replaceOrAddMethod(target, forge, "get", "()Ljava/lang/Object;", false);
            changed = true;
            LOGGER.info("[Replace] Applied S3 cross-class dependency Holder.get() to {}", name);
        }

        // Supporting probe interface on ItemStack when S2 enabled (even if S3 disabled)
        if (CLS_ITEM_STACK.equals(name) && PilotModeConfig.isSampleEnabled("S2") && !PilotModeConfig.isSampleEnabled("S3")) {
            addInterface(target, "net/minecraftforge/common/extensions/IForgeItemStack");
            changed = true;
        }

        // S3: ItemStack extends CapabilityProvider<ItemStack> + all constructors + copy/save/equality/forgeInit
        if (CLS_ITEM_STACK.equals(name) && PilotModeConfig.isSampleEnabled("S3")) {
            ClassNode forge = remappedForgeClasses.get(CLS_ITEM_STACK);
            target.superName = forge.superName;
            target.signature = forge.signature;
            addInterface(target, "net/minecraftforge/common/extensions/IForgeItemStack");
            copyFieldIfAbsent(target, forge, "delegate");
            copyFieldIfAbsent(target, forge, "capNBT");

            // Replace/add all Forge constructors
            for (MethodNode fmn : forge.methods) {
                if ("<init>".equals(fmn.name)) {
                    replaceOrAddMethod(target, forge, fmn.name, fmn.desc, true);
                }
            }
            // Replace methods touched by CapabilityProvider & delegate lifecycle
            replaceOrAddMethod(target, forge, "method_7960", "()Z", true); // isEmpty
            replaceOrAddMethod(target, forge, "method_7909", "()Lnet/minecraft/class_1792;", true); // getItem
            replaceOrAddMethod(target, forge, "method_7953", "(Lnet/minecraft/class_2487;)Lnet/minecraft/class_2487;", true); // save
            replaceOrAddMethod(target, forge, "method_7972", "()Lnet/minecraft/class_1799;", true); // copy
            replaceOrAddMethod(target, forge, "method_31577", "(Lnet/minecraft/class_1799;Lnet/minecraft/class_1799;)Z", true); // isSameItemSameTags
            replaceOrAddMethod(target, forge, "forgeInit", "()V", true);
            replaceOrAddMethod(target, forge, "deserializeNBT", "(Lnet/minecraft/class_2487;)V", true);
            changed = true;
            LOGGER.info("[Replace] Applied S3 (superName={}, ctors + cap lifecycle) to {}", target.superName, name);
        }

        // S4: Explosion position field, main ctor, explode, finalizeExplosion, getPosition, getExploder
        if (CLS_EXPLOSION.equals(name) && PilotModeConfig.isSampleEnabled("S4")) {
            ClassNode forge = remappedForgeClasses.get(CLS_EXPLOSION);
            copyFieldIfAbsent(target, forge, "position");
            replaceOrAddMethod(target, forge, "<init>",
                    "(Lnet/minecraft/class_1937;Lnet/minecraft/class_1297;Lnet/minecraft/class_1282;Lnet/minecraft/class_5362;DDDFZLnet/minecraft/class_1927$class_4179;)V", true);
            replaceOrAddMethod(target, forge, "method_8348", "()V", true); // explode
            replaceOrAddMethod(target, forge, "method_8350", "(Z)V", true); // finalizeExplosion
            replaceOrAddMethod(target, forge, "getPosition", "()Lnet/minecraft/class_243;", true);
            replaceOrAddMethod(target, forge, "getExploder", "()Lnet/minecraft/class_1297;", true);
            changed = true;
            LOGGER.info("[Replace] Applied S4 to {}", name);
        }

        // S5: ChatScreen.m_241797_ -> method_44056(Ljava/lang/String;Z)Z
        if (CLS_CHAT_SCREEN.equals(name) && PilotModeConfig.isSampleEnabled("S5")) {
            ClassNode forge = remappedForgeClasses.get(CLS_CHAT_SCREEN);
            replaceOrAddMethod(target, forge, "method_44056", "(Ljava/lang/String;Z)Z", true);
            changed = true;
            LOGGER.info("[Replace] Applied S5 to {}", name);
        }

        return changed;
    }

    private static void addInterface(ClassNode target, String iface) {
        if (target.interfaces == null) target.interfaces = new ArrayList<>();
        if (!target.interfaces.contains(iface)) target.interfaces.add(iface);
    }

    private static void copyFieldIfAbsent(ClassNode target, ClassNode forge, String fieldName) {
        for (FieldNode fn : target.fields) {
            if (fn.name.equals(fieldName)) return;
        }
        for (FieldNode fn : forge.fields) {
            if (fn.name.equals(fieldName)) {
                FieldNode copy = new FieldNode(fn.access, fn.name, fn.desc, fn.signature, fn.value);
                target.fields.add(copy);
                return;
            }
        }
        throw new IllegalStateException("Field not found in Forge class " + forge.name + ": " + fieldName);
    }

    private static MethodNode findMethod(ClassNode cn, String name, String desc) {
        for (MethodNode mn : cn.methods) {
            if (mn.name.equals(name) && mn.desc.equals(desc)) return mn;
        }
        return null;
    }

    private static MethodNode cloneMethod(MethodNode src, String newName) {
        MethodNode copy = new MethodNode(src.access, newName, src.desc, src.signature,
                src.exceptions != null ? src.exceptions.toArray(new String[0]) : null);
        src.accept(copy);
        return copy;
    }

    /**
     * Replaces (or adds) a method from Forge onto target, automatically copying and renaming
     * any class-local synthetic/lambda methods referenced via InvokeDynamic to avoid numbering clashes.
     */
    private static void replaceOrAddMethod(ClassNode target, ClassNode forge, String name, String desc, boolean bringLambdas) {
        MethodNode src = findMethod(forge, name, desc);
        if (src == null) {
            throw new IllegalStateException("Method not found in Forge class " + forge.name + ": " + name + desc);
        }
        MethodNode copy = cloneMethod(src, src.name);

        if (bringLambdas) {
            for (AbstractInsnNode insn = copy.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof InvokeDynamicInsnNode indy && indy.bsmArgs != null) {
                    for (int i = 0; i < indy.bsmArgs.length; i++) {
                        if (indy.bsmArgs[i] instanceof Handle h && h.getOwner().equals(forge.name)) {
                            // Only copy if target doesn't already have an exact mapped method of that name,
                            // or if it is a Forge lambda (lambda$...)
                            boolean isLambda = h.getName().startsWith("lambda$");
                            if (isLambda || findMethod(target, h.getName(), h.getDesc()) == null) {
                                MethodNode lambdaSrc = findMethod(forge, h.getName(), h.getDesc());
                                if (lambdaSrc != null) {
                                    String safeName = isLambda ? ("pilot$forge$" + h.getName()) : h.getName();
                                    if (findMethod(target, safeName, lambdaSrc.desc) == null) {
                                        target.methods.add(cloneMethod(lambdaSrc, safeName));
                                    }
                                    indy.bsmArgs[i] = new Handle(h.getTag(), h.getOwner(), safeName, h.getDesc(), h.isInterface());
                                }
                            }
                        }
                    }
                }
            }
        }

        for (int i = 0; i < target.methods.size(); i++) {
            MethodNode existing = target.methods.get(i);
            if (existing.name.equals(name) && existing.desc.equals(desc)) {
                target.methods.set(i, copy);
                return;
            }
        }
        target.methods.add(copy);
    }

    // ==================== COMPACT SRG -> INTERMEDIARY MAPPER ====================

    private static final class SrgToInterMapper {
        final Map<String, String> obfToMoj = new HashMap<>();
        final Map<String, String> obfToInter = new HashMap<>();
        final Map<String, String> mojToInter = new HashMap<>();
        final Map<String, Map<String, String>> obfFieldToSrg = new HashMap<>();
        final Map<String, Map<String, String>> obfFieldToInter = new HashMap<>();
        final Map<String, Map<String, String>> obfMethodToSrg = new HashMap<>();
        final Map<String, Map<String, String>> obfMethodToInter = new HashMap<>();
        final Map<String, Map<String, String>> mojSrgFieldToInter = new HashMap<>();
        final Map<String, Map<String, String>> mojSrgMethodToInter = new HashMap<>();
        final Map<String, List<String>> mojParents = new HashMap<>();

        void load(Path mojMap, Path mcpZip, Path interJar, Path vanillaSrgJar) throws IOException {
            try (BufferedReader br = Files.newBufferedReader(mojMap, StandardCharsets.UTF_8)) {
                String line;
                while ((line = br.readLine()) != null) {
                    if (line.isEmpty() || line.startsWith("#") || Character.isWhitespace(line.charAt(0))) continue;
                    int arrow = line.indexOf(" -> ");
                    if (arrow < 0 || !line.endsWith(":")) continue;
                    String moj = line.substring(0, arrow).trim().replace('.', '/');
                    String obf = line.substring(arrow + 4, line.length() - 1).trim().replace('.', '/');
                    obfToMoj.put(obf, moj);
                }
            }
            try (ZipFile zf = new ZipFile(mcpZip.toFile())) {
                ZipEntry e = zf.getEntry("config/joined.tsrg");
                try (BufferedReader br = new BufferedReader(new InputStreamReader(zf.getInputStream(e), StandardCharsets.UTF_8))) {
                    br.readLine();
                    String curObf = null;
                    String line;
                    while ((line = br.readLine()) != null) {
                        if (line.isEmpty()) continue;
                        if (!line.startsWith("\t")) {
                            curObf = line.split(" ")[0];
                        } else if (!line.startsWith("\t\t") && curObf != null) {
                            String[] p = line.substring(1).split(" ");
                            if (p.length == 3) obfFieldToSrg.computeIfAbsent(curObf, k -> new HashMap<>()).put(p[0], p[1]);
                            else if (p.length == 4 && p[1].startsWith("(")) obfMethodToSrg.computeIfAbsent(curObf, k -> new HashMap<>()).put(p[0] + p[1], p[2]);
                        }
                    }
                }
            }
            try (ZipFile zf = new ZipFile(interJar.toFile())) {
                ZipEntry e = zf.getEntry("mappings/mappings.tiny");
                try (BufferedReader br = new BufferedReader(new InputStreamReader(zf.getInputStream(e), StandardCharsets.UTF_8))) {
                    br.readLine();
                    String curObf = null;
                    String line;
                    while ((line = br.readLine()) != null) {
                        if (line.isEmpty()) continue;
                        if (line.startsWith("c\t")) {
                            String[] p = line.split("\t");
                            curObf = p[1];
                            obfToInter.put(curObf, p[2]);
                        } else if (line.startsWith("\tf\t") && curObf != null) {
                            String[] p = line.split("\t");
                            obfFieldToInter.computeIfAbsent(curObf, k -> new HashMap<>()).put(p[3], p[4]);
                        } else if (line.startsWith("\tm\t") && curObf != null) {
                            String[] p = line.split("\t");
                            obfMethodToInter.computeIfAbsent(curObf, k -> new HashMap<>()).put(p[3] + p[2], p[4]);
                        }
                    }
                }
            }
            for (Map.Entry<String, String> e : obfToMoj.entrySet()) {
                String inter = obfToInter.get(e.getKey());
                if (inter != null) mojToInter.put(e.getValue(), inter);
            }
            Remapper obfToMojRemapper = new Remapper() {
                @Override public String map(String internalName) { return obfToMoj.getOrDefault(internalName, internalName); }
            };
            for (Map.Entry<String, Map<String, String>> ce : obfFieldToInter.entrySet()) {
                String obf = ce.getKey();
                String moj = obfToMoj.getOrDefault(obf, obf);
                Map<String, String> srgF = obfFieldToSrg.getOrDefault(obf, Collections.emptyMap());
                Map<String, String> dst = mojSrgFieldToInter.computeIfAbsent(moj, k -> new HashMap<>());
                for (Map.Entry<String, String> fe : ce.getValue().entrySet()) {
                    dst.put(srgF.getOrDefault(fe.getKey(), fe.getKey()), fe.getValue());
                }
            }
            for (Map.Entry<String, Map<String, String>> ce : obfMethodToInter.entrySet()) {
                String obf = ce.getKey();
                String moj = obfToMoj.getOrDefault(obf, obf);
                Map<String, String> srgM = obfMethodToSrg.getOrDefault(obf, Collections.emptyMap());
                Map<String, String> dst = mojSrgMethodToInter.computeIfAbsent(moj, k -> new HashMap<>());
                for (Map.Entry<String, String> me : ce.getValue().entrySet()) {
                    String obfKey = me.getKey();
                    int paren = obfKey.indexOf('(');
                    String obfName = obfKey.substring(0, paren);
                    String obfDesc = obfKey.substring(paren);
                    String srgName = srgM.getOrDefault(obfKey, obfName);
                    String mojDesc = obfToMojRemapper.mapMethodDesc(obfDesc);
                    dst.put(srgName + mojDesc, me.getValue());
                }
            }
            try (ZipFile zf = new ZipFile(vanillaSrgJar.toFile())) {
                Enumeration<? extends ZipEntry> en = zf.entries();
                while (en.hasMoreElements()) {
                    ZipEntry ze = en.nextElement();
                    if (!ze.getName().endsWith(".class")) continue;
                    try (InputStream is = zf.getInputStream(ze)) {
                        ClassReader cr = new ClassReader(is);
                        List<String> ps = new ArrayList<>();
                        if (cr.getSuperName() != null) ps.add(cr.getSuperName());
                        if (cr.getInterfaces() != null) ps.addAll(Arrays.asList(cr.getInterfaces()));
                        mojParents.putIfAbsent(cr.getClassName(), ps);
                    }
                }
            }
        }

        Remapper createRemapper() {
            return new Remapper() {
                @Override
                public String map(String internalName) {
                    return mojToInter.getOrDefault(internalName, internalName);
                }

                @Override
                public String mapMethodName(String owner, String name, String desc) {
                    if ("<init>".equals(name) || "<clinit>".equals(name)) return name;
                    String key = name + desc;
                    Deque<String> q = new ArrayDeque<>();
                    Set<String> seen = new HashSet<>();
                    q.add(owner);
                    while (!q.isEmpty()) {
                        String cur = q.poll();
                        if (!seen.add(cur)) continue;
                        Map<String, String> m = mojSrgMethodToInter.get(cur);
                        if (m != null && m.containsKey(key)) return m.get(key);
                        List<String> ps = mojParents.get(cur);
                        if (ps != null) q.addAll(ps);
                    }
                    return name;
                }

                @Override
                public String mapFieldName(String owner, String name, String desc) {
                    Deque<String> q = new ArrayDeque<>();
                    Set<String> seen = new HashSet<>();
                    q.add(owner);
                    while (!q.isEmpty()) {
                        String cur = q.poll();
                        if (!seen.add(cur)) continue;
                        Map<String, String> m = mojSrgFieldToInter.get(cur);
                        if (m != null && m.containsKey(name)) return m.get(name);
                        List<String> ps = mojParents.get(cur);
                        if (ps != null) q.addAll(ps);
                    }
                    return name;
                }
            };
        }
    }
}
