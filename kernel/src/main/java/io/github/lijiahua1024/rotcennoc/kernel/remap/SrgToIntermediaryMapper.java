package io.github.lijiahua1024.rotcennoc.kernel.remap;

import org.objectweb.asm.*;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.MethodRemapper;
import org.objectweb.asm.commons.Remapper;
import org.objectweb.asm.tree.ClassNode;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Bidirectional Mojang/SRG -> Fabric Intermediary mapper with full class hierarchy lookup
 * and InvokeDynamic lambda SAM method-name remapping.
 */
public final class SrgToIntermediaryMapper {
    private static final String FORGE_INNER_MARKER = "$artynisForge";
    private final Map<String, String> obfToMoj = new ConcurrentHashMap<>();
    private final Map<String, String> obfToInter = new ConcurrentHashMap<>();
    private final Map<String, String> mojToInter = new ConcurrentHashMap<>();
    private final Map<String, String> interToMoj = new ConcurrentHashMap<>();
    private final Map<String, String> uniqueSrgFieldToInter = new ConcurrentHashMap<>();
    private final Map<String, String> uniqueSrgMethodToInter = new ConcurrentHashMap<>();
    private final Set<String> ambiguousSrgMethods = ConcurrentHashMap.newKeySet();
    private final Map<String, Map<String, String>> obfFieldToSrg = new ConcurrentHashMap<>();
    private final Map<String, Map<String, String>> obfFieldToInter = new ConcurrentHashMap<>();
    private final Map<String, Map<String, String>> obfMethodToSrg = new ConcurrentHashMap<>();
    private final Map<String, Map<String, String>> obfMethodToInter = new ConcurrentHashMap<>();
    private final Map<String, Map<String, String>> mojSrgFieldToInter = new ConcurrentHashMap<>();
    private final Map<String, Map<String, String>> mojSrgMethodToInter = new ConcurrentHashMap<>();
    private final Map<String, Map<String, String>> mojSrgFieldToObf = new ConcurrentHashMap<>();
    private final Map<String, Map<String, String>> mojSrgMethodToObf = new ConcurrentHashMap<>();
    private final Map<String, CopyOnWriteArrayList<String>> mojParents = new ConcurrentHashMap<>();

    public void load(Path mojangMap, Path mcpZip, Path intermediaryJar, Path... hierarchyJars) throws IOException {
        loadProguardMojang(mojangMap);
        loadTsrg(mcpZip);
        loadTinyIntermediary(intermediaryJar);
        buildBridge();
        for (Path jar : hierarchyJars) {
            if (jar != null && Files.exists(jar)) {
                loadHierarchy(jar);
            }
        }
    }

    private void loadProguardMojang(Path path) throws IOException {
        try (BufferedReader br = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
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
    }

    private void loadTsrg(Path zipPath) throws IOException {
        try (ZipFile zf = new ZipFile(zipPath.toFile())) {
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
                        if (p.length == 3) {
                            obfFieldToSrg.computeIfAbsent(curObf, k -> new ConcurrentHashMap<>()).put(p[0], p[1]);
                        } else if (p.length == 4 && p[1].startsWith("(")) {
                            obfMethodToSrg.computeIfAbsent(curObf, k -> new ConcurrentHashMap<>()).put(p[0] + p[1], p[2]);
                        }
                    }
                }
            }
        }
    }

    private void loadTinyIntermediary(Path jarPath) throws IOException {
        try (ZipFile zf = new ZipFile(jarPath.toFile())) {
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
                        obfFieldToInter.computeIfAbsent(curObf, k -> new ConcurrentHashMap<>()).put(p[3], p[4]);
                    } else if (line.startsWith("\tm\t") && curObf != null) {
                        String[] p = line.split("\t");
                        obfMethodToInter.computeIfAbsent(curObf, k -> new ConcurrentHashMap<>()).put(p[3] + p[2], p[4]);
                    }
                }
            }
        }
    }

    private void buildBridge() {
        for (Map.Entry<String, String> e : obfToMoj.entrySet()) {
            String inter = obfToInter.get(e.getKey());
            if (inter != null) {
                mojToInter.put(e.getValue(), inter);
                interToMoj.put(inter, e.getValue());
            }
        }
        Remapper obfToMojRemapper = new Remapper() {
            @Override public String map(String internalName) { return obfToMoj.getOrDefault(internalName, internalName); }
        };
        for (Map.Entry<String, Map<String, String>> ce : obfFieldToSrg.entrySet()) {
            String obf = ce.getKey();
            String moj = obfToMoj.getOrDefault(obf, obf);
            Map<String, String> dst = mojSrgFieldToObf.computeIfAbsent(moj, k -> new ConcurrentHashMap<>());
            for (Map.Entry<String, String> fe : ce.getValue().entrySet()) {
                dst.put(fe.getValue(), fe.getKey());
            }
        }
        for (Map.Entry<String, Map<String, String>> ce : obfFieldToInter.entrySet()) {
            String obf = ce.getKey();
            String moj = obfToMoj.getOrDefault(obf, obf);
            Map<String, String> srgF = obfFieldToSrg.getOrDefault(obf, Collections.emptyMap());
            Map<String, String> dst = mojSrgFieldToInter.computeIfAbsent(moj, k -> new ConcurrentHashMap<>());
            for (Map.Entry<String, String> fe : ce.getValue().entrySet()) {
                String srg = srgF.getOrDefault(fe.getKey(), fe.getKey());
                dst.put(srg, fe.getValue());
                if (srg.startsWith("f_")) {
                    uniqueSrgFieldToInter.putIfAbsent(srg, fe.getValue());
                }
            }
        }
        for (Map.Entry<String, Map<String, String>> ce : obfMethodToSrg.entrySet()) {
            String obf = ce.getKey();
            String moj = obfToMoj.getOrDefault(obf, obf);
            Map<String, String> dst = mojSrgMethodToObf.computeIfAbsent(moj, k -> new ConcurrentHashMap<>());
            for (Map.Entry<String, String> me : ce.getValue().entrySet()) {
                String obfKey = me.getKey();
                int paren = obfKey.indexOf('(');
                String obfName = obfKey.substring(0, paren);
                String obfDesc = obfKey.substring(paren);
                String mojDesc = obfToMojRemapper.mapMethodDesc(obfDesc);
                dst.put(me.getValue() + mojDesc, obfName);
            }
        }
        for (Map.Entry<String, Map<String, String>> ce : obfMethodToInter.entrySet()) {
            String obf = ce.getKey();
            String moj = obfToMoj.getOrDefault(obf, obf);
            Map<String, String> srgM = obfMethodToSrg.getOrDefault(obf, Collections.emptyMap());
            Map<String, String> dst = mojSrgMethodToInter.computeIfAbsent(moj, k -> new ConcurrentHashMap<>());
            for (Map.Entry<String, String> me : ce.getValue().entrySet()) {
                String obfKey = me.getKey();
                int paren = obfKey.indexOf('(');
                String obfName = obfKey.substring(0, paren);
                String obfDesc = obfKey.substring(paren);
                String srgName = srgM.getOrDefault(obfKey, obfName);
                String mojDesc = obfToMojRemapper.mapMethodDesc(obfDesc);
                dst.put(srgName + mojDesc, me.getValue());
                if (srgName.startsWith("m_")) {
                    String prev = uniqueSrgMethodToInter.putIfAbsent(srgName, me.getValue());
                    if (prev != null && !prev.equals(me.getValue())) {
                        ambiguousSrgMethods.add(srgName);
                    }
                }
            }
        }
        populateUnobfuscatedSrgFallbacks();
    }

    private void populateUnobfuscatedSrgFallbacks() {
        for (Map<String, String> fields : obfFieldToSrg.values()) {
            for (Map.Entry<String, String> fe : fields.entrySet()) {
                String srg = fe.getValue();
                if (srg.startsWith("f_")) {
                    uniqueSrgFieldToInter.putIfAbsent(srg, fe.getKey());
                }
            }
        }
        for (Map<String, String> methods : obfMethodToSrg.values()) {
            for (Map.Entry<String, String> me : methods.entrySet()) {
                String srg = me.getValue();
                if (srg.startsWith("m_")) {
                    String obfKey = me.getKey();
                    int paren = obfKey.indexOf('(');
                    String obfName = paren >= 0 ? obfKey.substring(0, paren) : obfKey;
                    uniqueSrgMethodToInter.putIfAbsent(srg, obfName);
                }
            }
        }
    }

    public void loadHierarchy(Path jarPath) throws IOException {
        try (ZipFile zf = new ZipFile(jarPath.toFile())) {
            boolean multiRelease = ForgeModRemapper.isMultiReleaseZip(zf);
            int runtimeFeature = Runtime.version().feature();
            record RawParents(int version, String superName, String[] interfaces) {}
            Map<String, RawParents> bestByClass = new LinkedHashMap<>();
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                ZipEntry ze = en.nextElement();
                if (ze.isDirectory()) continue;
                String entryName = ze.getName();
                if (!entryName.endsWith(".class") || entryName.equals("module-info.class") || entryName.endsWith("/module-info.class")) {
                    continue;
                }
                int mrVer = ForgeModRemapper.extractMultiReleaseVersion(entryName);
                if (entryName.startsWith("META-INF/")) {
                    if (!multiRelease || mrVer < 9 || mrVer > runtimeFeature) {
                        continue;
                    }
                }
                int effVer = mrVer >= 9 ? mrVer : 8;
                try (InputStream is = zf.getInputStream(ze)) {
                    ClassReader cr = new ClassReader(is);
                    String clsName = cr.getClassName();
                    RawParents prev = bestByClass.get(clsName);
                    if (prev == null || effVer > prev.version()) {
                        bestByClass.put(clsName, new RawParents(effVer, cr.getSuperName(), cr.getInterfaces()));
                    }
                }
            }
            for (Map.Entry<String, RawParents> e : bestByClass.entrySet()) {
                CopyOnWriteArrayList<String> ps = mojParents.computeIfAbsent(e.getKey(), k -> new CopyOnWriteArrayList<>());
                RawParents rp = e.getValue();
                if (rp.superName() != null) {
                    ps.addIfAbsent(rp.superName());
                }
                if (rp.interfaces() != null) {
                    for (String itf : rp.interfaces()) {
                        if (itf != null) {
                            ps.addIfAbsent(itf);
                        }
                    }
                }
            }
        }
    }

    public String mapClass(String moj) {
        if (moj == null) return null;
        String direct = mojToInter.get(moj);
        if (direct != null) return direct;
        int dollar = moj.lastIndexOf('$');
        while (dollar > 0) {
            String outer = moj.substring(0, dollar);
            String mappedOuter = mojToInter.get(outer);
            if (mappedOuter != null) {
                String suffix = moj.substring(dollar);
                String candidate = mappedOuter + suffix;
                if (interToMoj.containsKey(candidate)) {
                    return mappedOuter + FORGE_INNER_MARKER + suffix;
                }
                return candidate;
            }
            dollar = moj.lastIndexOf('$', dollar - 1);
        }
        return moj;
    }

    public String interToMoj(String inter) {
        if (inter == null) return null;
        String direct = interToMoj.get(inter);
        if (direct != null) return direct;
        // Forge-only inner classes colliding with an existing Intermediary inner class are mapped
        // with an inserted "$artynisForge" segment by mapClass(); strip it on the reverse lookup.
        int forgeMarker = inter.indexOf(FORGE_INNER_MARKER);
        if (forgeMarker > 0) {
            String outerInter = inter.substring(0, forgeMarker);
            String mappedOuter = interToMoj(outerInter);
            String suffix = inter.substring(forgeMarker + FORGE_INNER_MARKER.length());
            return mappedOuter + suffix;
        }
        int dollar = inter.lastIndexOf('$');
        while (dollar > 0) {
            String outer = inter.substring(0, dollar);
            String mappedOuter = interToMoj.get(outer);
            if (mappedOuter != null) return mappedOuter + inter.substring(dollar);
            dollar = inter.lastIndexOf('$', dollar - 1);
        }
        return inter;
    }

    public String remapUniqueSrgField(String srgField) {
        if (srgField == null) return null;
        return uniqueSrgFieldToInter.getOrDefault(srgField, srgField);
    }

    public String remapUniqueSrgMethod(String srgMethod) {
        if (srgMethod == null) return null;
        return uniqueSrgMethodToInter.getOrDefault(srgMethod, srgMethod);
    }

    public boolean isUniqueSrgField(String name) {
        return name != null && uniqueSrgFieldToInter.containsKey(name);
    }

    public boolean isUniqueSrgMethod(String name) {
        return name != null && uniqueSrgMethodToInter.containsKey(name) && !ambiguousSrgMethods.contains(name);
    }

    public boolean isAmbiguousSrgMethod(String name) {
        return name != null && ambiguousSrgMethods.contains(name);
    }

    public boolean isKnownMojClassOrInner(String mojInternal) {
        if (mojInternal == null) return false;
        if (mojToInter.containsKey(mojInternal)) return true;
        int dollar = mojInternal.lastIndexOf('$');
        while (dollar > 0) {
            if (mojToInter.containsKey(mojInternal.substring(0, dollar))) return true;
            dollar = mojInternal.lastIndexOf('$', dollar - 1);
        }
        return false;
    }

    public String mapFieldNameWithFallback(String mojOwner, String srgName) {
        if (mojOwner != null) {
            String mapped = mapFieldName(mojOwner, srgName);
            if (!mapped.equals(srgName)) return mapped;
        }
        return remapUniqueSrgField(srgName);
    }

    public String mapMethodNameWithFallback(String mojOwner, String srgName, String mojDesc) {
        if ("<init>".equals(srgName) || "<clinit>".equals(srgName)) return srgName;
        if (mojOwner != null && mojDesc != null) {
            String mapped = mapMethodName(mojOwner, srgName, mojDesc);
            if (!mapped.equals(srgName)) return mapped;
        }
        if (mojOwner != null) {
            String mapped = mapMethodNameBySrgOnly(mojOwner, srgName);
            if (mapped != null && !mapped.equals(srgName)) return mapped;
        }
        return remapUniqueSrgMethod(srgName);
    }

    /**
     * Resolves a bare SRG method name (without descriptor) along {@code mojOwner}'s full
     * superclass and parent-interface hierarchy, checking Intermediary mappings first and
     * unobfuscated official/SRG entries second (e.g. {@code m_6299_ -> getBuffer},
     * {@code m_6411_ -> accept}).
     */
    public String mapMethodNameBySrgOnly(String mojOwner, String srgName) {
        if (mojOwner == null || srgName == null || "<init>".equals(srgName) || "<clinit>".equals(srgName)) {
            return srgName;
        }
        String prefix = srgName + "(";
        Deque<String> q = new ArrayDeque<>();
        Set<String> seen = new HashSet<>();
        q.add(mojOwner);
        while (!q.isEmpty()) {
            String cur = q.poll();
            if (!seen.add(cur)) continue;
            Map<String, String> m = mojSrgMethodToInter.get(cur);
            if (m != null) {
                for (Map.Entry<String, String> e : m.entrySet()) {
                    if (e.getKey().startsWith(prefix)) return e.getValue();
                }
            }
            List<String> ps = mojParents.get(cur);
            if (ps != null) q.addAll(ps);
        }
        q.clear();
        seen.clear();
        q.add(mojOwner);
        while (!q.isEmpty()) {
            String cur = q.poll();
            if (!seen.add(cur)) continue;
            Map<String, String> m = mojSrgMethodToObf.get(cur);
            if (m != null) {
                for (Map.Entry<String, String> e : m.entrySet()) {
                    if (e.getKey().startsWith(prefix)) return e.getValue();
                }
            }
            List<String> ps = mojParents.get(cur);
            if (ps != null) q.addAll(ps);
        }
        return srgName;
    }

    public Set<String> allKnownMojClasses() {
        return Collections.unmodifiableSet(mojToInter.keySet());
    }

    /**
     * Builds an Intermediary class -> direct parent(s) hierarchy map from all loaded hierarchy jars
     * (used by ASM ExactTypeInterpreter during Mixin auto-adaptation).
     */
    public Map<String, List<String>> buildInterHierarchy() {
        Map<String, List<String>> out = new HashMap<>(mojParents.size());
        for (Map.Entry<String, CopyOnWriteArrayList<String>> e : mojParents.entrySet()) {
            String interCls = mapClass(e.getKey());
            List<String> ps = out.computeIfAbsent(interCls, k -> new ArrayList<>());
            for (String p : e.getValue()) {
                String mp = mapClass(p);
                if (!ps.contains(mp)) ps.add(mp);
            }
        }
        return out;
    }

    /**
     * Resolves an SRG/Mojang method name using the owner class and its parameter descriptors only
     * (return type omitted). Covariant/generic subclasses can map the same SRG id to different
     * Intermediary names, so owner + parameters are required to pick the right one.
     * Returns {@code null} when no mapping exists for this owner hierarchy.
     */
    public String mapMethodNameByOwnerAndParams(String mojOwner, String srgName, String mojParamDesc) {
        if (mojOwner == null || srgName == null || mojParamDesc == null
                || "<init>".equals(srgName) || "<clinit>".equals(srgName)) {
            return null;
        }
        String prefix = srgName + mojParamDesc;
        Deque<String> q = new ArrayDeque<>();
        Set<String> seen = new HashSet<>();
        q.add(mojOwner);
        while (!q.isEmpty()) {
            String cur = q.poll();
            if (!seen.add(cur)) continue;
            Map<String, String> m = mojSrgMethodToInter.get(cur);
            if (m != null) {
                String found = null;
                for (Map.Entry<String, String> e : m.entrySet()) {
                    if (e.getKey().startsWith(prefix)) {
                        found = e.getValue();
                        break;
                    }
                }
                if (found != null) return found;
            }
            List<String> ps = mojParents.get(cur);
            if (ps != null) q.addAll(ps);
        }
        return null;
    }

    public String mapMethodName(String mojOwner, String srgName, String mojDesc) {
        if (mojOwner == null || srgName == null || mojDesc == null || "<init>".equals(srgName) || "<clinit>".equals(srgName)) return srgName;
        String key = srgName + mojDesc;
        Deque<String> q = new ArrayDeque<>();
        Set<String> seen = new HashSet<>();
        q.add(mojOwner);
        while (!q.isEmpty()) {
            String cur = q.poll();
            if (!seen.add(cur)) continue;
            Map<String, String> m = mojSrgMethodToInter.get(cur);
            if (m != null && m.containsKey(key)) return m.get(key);
            List<String> ps = mojParents.get(cur);
            if (ps != null) q.addAll(ps);
        }
        // Fallback for un-obfuscated methods omitted from mappings.tiny (e.g. create/test/accept)
        q.clear();
        seen.clear();
        q.add(mojOwner);
        while (!q.isEmpty()) {
            String cur = q.poll();
            if (!seen.add(cur)) continue;
            Map<String, String> m = mojSrgMethodToObf.get(cur);
            if (m != null && m.containsKey(key)) return m.get(key);
            List<String> ps = mojParents.get(cur);
            if (ps != null) q.addAll(ps);
        }
        return srgName;
    }

    public String mapFieldName(String mojOwner, String srgName) {
        if (mojOwner == null || srgName == null) return srgName;
        Deque<String> q = new ArrayDeque<>();
        Set<String> seen = new HashSet<>();
        q.add(mojOwner);
        while (!q.isEmpty()) {
            String cur = q.poll();
            if (!seen.add(cur)) continue;
            Map<String, String> m = mojSrgFieldToInter.get(cur);
            if (m != null && m.containsKey(srgName)) return m.get(srgName);
            List<String> ps = mojParents.get(cur);
            if (ps != null) q.addAll(ps);
        }
        q.clear();
        seen.clear();
        q.add(mojOwner);
        while (!q.isEmpty()) {
            String cur = q.poll();
            if (!seen.add(cur)) continue;
            Map<String, String> m = mojSrgFieldToObf.get(cur);
            if (m != null && m.containsKey(srgName)) return m.get(srgName);
            List<String> ps = mojParents.get(cur);
            if (ps != null) q.addAll(ps);
        }
        return srgName;
    }

    public Remapper createRemapper() {
        return new Remapper() {
            @Override
            public String map(String internalName) {
                return mapClass(internalName);
            }

            @Override
            public String mapMethodName(String owner, String name, String descriptor) {
                return SrgToIntermediaryMapper.this.mapMethodName(owner, name, descriptor);
            }

            @Override
            public String mapFieldName(String owner, String name, String descriptor) {
                return SrgToIntermediaryMapper.this.mapFieldName(owner, name);
            }

            @Override
            public String mapAnnotationAttributeName(String descriptor, String name) {
                if (descriptor != null && descriptor.length() > 2
                        && descriptor.charAt(0) == 'L' && descriptor.charAt(descriptor.length() - 1) == ';') {
                    String owner = descriptor.substring(1, descriptor.length() - 1);
                    return SrgToIntermediaryMapper.this.mapMethodNameBySrgOnly(owner, name);
                }
                return name;
            }
        };
    }

    public ClassNode remapClassToNode(byte[] srgClassBytes, Remapper remapper) {
        ClassNode cn = new ClassNode();
        new ClassReader(srgClassBytes).accept(new ForgeClassRemapper(cn, remapper), 0);
        return cn;
    }

    public byte[] remapClassToBytes(byte[] srgClassBytes, Remapper remapper) {
        ClassWriter cw = new ClassWriter(0);
        new ClassReader(srgClassBytes).accept(new ForgeClassRemapper(cw, remapper), 0);
        return cw.toByteArray();
    }

    /**
     * Extends ASM ClassRemapper to also remap InvokeDynamic SAM interface method names
     * (e.g., LambdaMetafactory calls targeting obfuscated Minecraft functional interfaces).
     */
    private final class ForgeClassRemapper extends ClassRemapper {
        ForgeClassRemapper(ClassVisitor cv, Remapper remapper) {
            super(Opcodes.ASM9, cv, remapper);
        }

        @Override
        protected MethodVisitor createMethodRemapper(MethodVisitor mv) {
            return new MethodRemapper(Opcodes.ASM9, mv, remapper) {
                @Override
                public void visitInvokeDynamicInsn(String name, String descriptor, Handle bsm, Object... bsmArgs) {
                    String mappedName = name;
                    if (bsm != null && "java/lang/invoke/LambdaMetafactory".equals(bsm.getOwner())
                            && bsmArgs != null && bsmArgs.length >= 1 && bsmArgs[0] instanceof Type samMethodType) {
                        Type retType = Type.getReturnType(descriptor);
                        if (retType.getSort() == Type.OBJECT) {
                            String samOwner = retType.getInternalName();
                            mappedName = SrgToIntermediaryMapper.this.mapMethodName(samOwner, name, samMethodType.getDescriptor());
                            if (mappedName.equals(name) && bsmArgs.length >= 3 && bsmArgs[2] instanceof Type instType) {
                                mappedName = SrgToIntermediaryMapper.this.mapMethodName(samOwner, name, instType.getDescriptor());
                            }
                        }
                    }
                    Object[] mappedArgs = new Object[bsmArgs.length];
                    for (int i = 0; i < bsmArgs.length; i++) {
                        mappedArgs[i] = remapper.mapValue(bsmArgs[i]);
                    }
                    mv.visitInvokeDynamicInsn(
                            mappedName,
                            remapper.mapMethodDesc(descriptor),
                            (Handle) remapper.mapValue(bsm),
                            mappedArgs
                    );
                }
            };
        }
    }
}
