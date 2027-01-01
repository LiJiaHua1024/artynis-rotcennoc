package io.github.lijiahua1024.rotcennoc.verifier.mutator;

import io.github.lijiahua1024.rotcennoc.verifier.setup.ForgeEnvSetup;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.InnerClassNode;
import org.objectweb.asm.tree.MethodNode;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Builds a small cached compile-classpath overlay jar containing Forge's AccessTransformer-widened
 * Minecraft classes (and enclosing {@code InnerClasses} attributes) so in-memory {@code javac}
 * matches ForgeGradle's AT-applied compile classpath (e.g., {@code ExtraCodecs$EitherCodec}).
 */
final class ForgeAtOverlay {
    private static final Object LOCK = new Object();
    private static final int VIS_MASK = Opcodes.ACC_PUBLIC | Opcodes.ACC_PROTECTED | Opcodes.ACC_PRIVATE;

    private ForgeAtOverlay() {
    }

    enum TargetKind {
        CLASS,
        ALL_FIELDS,
        ALL_METHODS,
        FIELD,
        METHOD
    }

    enum FinalOp {
        KEEP,
        REMOVE,
        ADD
    }

    record AtRule(
            int visibilityRank, // 0=private, 1=default, 2=protected, 3=public
            FinalOp finalOp,
            String ownerInternal,
            TargetKind kind,
            String memberName,
            String memberDesc
    ) {
    }

    static Path ensureOverlayJar(ForgeEnvSetup env, boolean clientSide) throws IOException {
        Path forgeJar = clientSide ? env.forgeClientJar() : env.forgeServerJar();
        Path universalJar = clientSide ? env.forgeClientUniversalJar() : env.forgeUniversalJar();
        Path vanillaJar = clientSide ? env.vanillaSrgClientJar() : env.vanillaSrgServerJar();

        Set<String> rawLines = new LinkedHashSet<>();
        collectAtLines(universalJar, "META-INF/accesstransformer.cfg", rawLines);
        collectAtLines(env.userdevJar(), "ats/accesstransformer.cfg", rawLines);
        if (rawLines.isEmpty()) {
            return null;
        }
        String canonical = String.join("\n", rawLines);
        List<AtRule> rules = parseRules(canonical);
        if (rules.isEmpty()) {
            return null;
        }

        String side = clientSide ? "client" : "server";
        long fSize = Files.exists(forgeJar) ? Files.size(forgeJar) : 0L;
        long vSize = Files.exists(vanillaJar) ? Files.size(vanillaJar) : 0L;
        String hash = sha256Hex(side + "\n" + fSize + "\n" + vSize + "\n" + canonical).substring(0, 12);
        Path overlayJar = env.cacheDir().resolve("at-overlay-" + ForgeEnvSetup.FORGE_FULL + "-" + side + "-" + hash + ".jar");

        synchronized (LOCK) {
            if (Files.exists(overlayJar) && Files.size(overlayJar) > 0) {
                return overlayJar;
            }
            Map<String, List<AtRule>> byClass = groupByAffectedClass(rules);
            Files.createDirectories(overlayJar.getParent());
            Path tmp = overlayJar.resolveSibling(overlayJar.getFileName() + ".tmp." + ProcessHandle.current().pid());
            int written = 0;
            try (ZipFile forgeZip = Files.exists(forgeJar) ? new ZipFile(forgeJar.toFile()) : null;
                 ZipFile vanillaZip = Files.exists(vanillaJar) ? new ZipFile(vanillaJar.toFile()) : null;
                 JarOutputStream jos = new JarOutputStream(Files.newOutputStream(tmp))) {
                for (Map.Entry<String, List<AtRule>> e : byClass.entrySet()) {
                    String entryName = e.getKey() + ".class";
                    byte[] orig = readEntry(forgeZip, entryName);
                    if (orig == null) {
                        orig = readEntry(vanillaZip, entryName);
                    }
                    if (orig == null) {
                        continue;
                    }
                    byte[] transformed = applyRulesToClassBytes(orig, e.getValue());
                    if (transformed != null) {
                        jos.putNextEntry(new JarEntry(entryName));
                        jos.write(transformed);
                        jos.closeEntry();
                        written++;
                    }
                }
            }
            if (written == 0) {
                Files.deleteIfExists(tmp);
                return null;
            }
            Files.move(tmp, overlayJar, StandardCopyOption.REPLACE_EXISTING);
            return overlayJar;
        }
    }

    static List<AtRule> parseRules(String text) {
        List<AtRule> out = new ArrayList<>();
        if (text == null || text.isBlank()) {
            return out;
        }
        for (String rawLine : text.split("\\R")) {
            int hash = rawLine.indexOf('#');
            String line = (hash >= 0 ? rawLine.substring(0, hash) : rawLine).trim();
            if (line.isEmpty()) {
                continue;
            }
            String[] parts = line.split("\\s+");
            if (parts.length < 2) {
                continue;
            }
            String mod = parts[0].toLowerCase(Locale.ROOT);
            FinalOp finalOp = FinalOp.KEEP;
            if (mod.endsWith("-f")) {
                finalOp = FinalOp.REMOVE;
                mod = mod.substring(0, mod.length() - 2);
            } else if (mod.endsWith("+f")) {
                finalOp = FinalOp.ADD;
                mod = mod.substring(0, mod.length() - 2);
            }
            int visRank = switch (mod) {
                case "private" -> 0;
                case "default" -> 1;
                case "protected" -> 2;
                case "public" -> 3;
                default -> -1;
            };
            if (visRank < 0) {
                continue;
            }
            String owner = parts[1].replace('.', '/');
            if (parts.length == 2) {
                out.add(new AtRule(visRank, finalOp, owner, TargetKind.CLASS, "", ""));
            } else {
                String member = parts[2];
                if ("*".equals(member)) {
                    out.add(new AtRule(visRank, finalOp, owner, TargetKind.ALL_FIELDS, "*", ""));
                } else if ("*()".equals(member)) {
                    out.add(new AtRule(visRank, finalOp, owner, TargetKind.ALL_METHODS, "*", "()"));
                } else {
                    int lp = member.indexOf('(');
                    if (lp > 0) {
                        out.add(new AtRule(visRank, finalOp, owner, TargetKind.METHOD,
                                member.substring(0, lp), member.substring(lp)));
                    } else {
                        out.add(new AtRule(visRank, finalOp, owner, TargetKind.FIELD, member, ""));
                    }
                }
            }
        }
        return out;
    }

    static Map<String, List<AtRule>> groupByAffectedClass(List<AtRule> rules) {
        Map<String, List<AtRule>> byClass = new LinkedHashMap<>();
        for (AtRule r : rules) {
            byClass.computeIfAbsent(r.ownerInternal(), k -> new ArrayList<>()).add(r);
            if (r.kind() == TargetKind.CLASS) {
                // Also attach to enclosing outer classes so javac sees updated InnerClasses attributes
                String cur = r.ownerInternal();
                int dollar = cur.lastIndexOf('$');
                while (dollar > 0) {
                    cur = cur.substring(0, dollar);
                    byClass.computeIfAbsent(cur, k -> new ArrayList<>()).add(r);
                    dollar = cur.lastIndexOf('$');
                }
            }
        }
        return byClass;
    }

    static byte[] applyRulesToClassBytes(byte[] classBytes, List<AtRule> rules) {
        ClassReader cr = new ClassReader(classBytes);
        ClassNode cn = new ClassNode();
        cr.accept(cn, 0);
        boolean changed = applyRules(cn, rules);
        if (!changed) {
            return null;
        }
        ClassWriter cw = new ClassWriter(0);
        cn.accept(cw);
        return cw.toByteArray();
    }

    static boolean applyRules(ClassNode cn, List<AtRule> rules) {
        boolean changed = false;
        for (AtRule r : rules) {
            switch (r.kind()) {
                case CLASS -> {
                    if (cn.name.equals(r.ownerInternal())) {
                        int next = transformAccess(cn.access, r.visibilityRank(), r.finalOp());
                        if (next != cn.access) {
                            cn.access = next;
                            changed = true;
                        }
                    }
                    if (cn.innerClasses != null) {
                        for (InnerClassNode icn : cn.innerClasses) {
                            if (r.ownerInternal().equals(icn.name)) {
                                int next = transformAccess(icn.access, r.visibilityRank(), r.finalOp());
                                if (next != icn.access) {
                                    icn.access = next;
                                    changed = true;
                                }
                            }
                        }
                    }
                }
                case ALL_FIELDS -> {
                    if (cn.name.equals(r.ownerInternal()) && cn.fields != null) {
                        for (FieldNode fn : cn.fields) {
                            int next = transformAccess(fn.access, r.visibilityRank(), r.finalOp());
                            if (next != fn.access) {
                                fn.access = next;
                                changed = true;
                            }
                        }
                    }
                }
                case FIELD -> {
                    if (cn.name.equals(r.ownerInternal()) && cn.fields != null) {
                        for (FieldNode fn : cn.fields) {
                            if (r.memberName().equals(fn.name)) {
                                int next = transformAccess(fn.access, r.visibilityRank(), r.finalOp());
                                if (next != fn.access) {
                                    fn.access = next;
                                    changed = true;
                                }
                            }
                        }
                    }
                }
                case ALL_METHODS -> {
                    if (cn.name.equals(r.ownerInternal()) && cn.methods != null) {
                        for (MethodNode mn : cn.methods) {
                            int next = transformAccess(mn.access, r.visibilityRank(), r.finalOp());
                            if (next != mn.access) {
                                mn.access = next;
                                changed = true;
                            }
                        }
                    }
                }
                case METHOD -> {
                    if (cn.name.equals(r.ownerInternal()) && cn.methods != null) {
                        for (MethodNode mn : cn.methods) {
                            if (r.memberName().equals(mn.name) && r.memberDesc().equals(mn.desc)) {
                                int next = transformAccess(mn.access, r.visibilityRank(), r.finalOp());
                                if (next != mn.access) {
                                    mn.access = next;
                                    changed = true;
                                }
                            }
                        }
                    }
                }
            }
        }
        return changed;
    }

    static int transformAccess(int currentAccess, int targetVisRank, FinalOp finalOp) {
        int curVisRank;
        if ((currentAccess & Opcodes.ACC_PUBLIC) != 0) {
            curVisRank = 3;
        } else if ((currentAccess & Opcodes.ACC_PROTECTED) != 0) {
            curVisRank = 2;
        } else if ((currentAccess & Opcodes.ACC_PRIVATE) != 0) {
            curVisRank = 0;
        } else {
            curVisRank = 1;
        }
        int effectiveRank = Math.max(curVisRank, targetVisRank);
        int visBits = switch (effectiveRank) {
            case 3 -> Opcodes.ACC_PUBLIC;
            case 2 -> Opcodes.ACC_PROTECTED;
            case 0 -> Opcodes.ACC_PRIVATE;
            default -> 0;
        };
        int out = (currentAccess & ~VIS_MASK) | visBits;
        if (finalOp == FinalOp.REMOVE) {
            out &= ~Opcodes.ACC_FINAL;
        } else if (finalOp == FinalOp.ADD) {
            out |= Opcodes.ACC_FINAL;
        }
        return out;
    }

    private static void collectAtLines(Path zipPath, String entryName, Set<String> out) throws IOException {
        if (zipPath == null || !Files.exists(zipPath)) {
            return;
        }
        try (ZipFile zf = new ZipFile(zipPath.toFile())) {
            ZipEntry ze = zf.getEntry(entryName);
            if (ze == null) {
                return;
            }
            try (InputStream is = zf.getInputStream(ze)) {
                String text = new String(is.readAllBytes(), StandardCharsets.UTF_8);
                for (String raw : text.split("\\R")) {
                    int hash = raw.indexOf('#');
                    String line = (hash >= 0 ? raw.substring(0, hash) : raw).trim();
                    if (!line.isEmpty()) {
                        out.add(line);
                    }
                }
            }
        }
    }

    private static byte[] readEntry(ZipFile zf, String entryName) throws IOException {
        if (zf == null) {
            return null;
        }
        ZipEntry ze = zf.getEntry(entryName);
        if (ze == null) {
            return null;
        }
        try (InputStream is = zf.getInputStream(ze)) {
            return is.readAllBytes();
        }
    }

    private static String sha256Hex(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
