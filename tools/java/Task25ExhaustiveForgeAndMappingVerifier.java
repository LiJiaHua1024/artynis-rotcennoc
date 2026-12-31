import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import cpw.mods.modlauncher.api.INameMappingService;
import io.github.lijiahua1024.rotcennoc.kernel.fml.ArtynisFmlBootstrap;
import io.github.lijiahua1024.rotcennoc.kernel.remap.ArtynisReflectionBridge;
import io.github.lijiahua1024.rotcennoc.kernel.remap.ForgeApiRemapper;
import io.github.lijiahua1024.rotcennoc.kernel.remap.ForgeModelFrapiSynthesizer;
import io.github.lijiahua1024.rotcennoc.kernel.remap.SrgToIntermediaryMapper;
import net.minecraftforge.fml.loading.FMLLoader;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Handle;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.MethodRemapper;
import org.objectweb.asm.commons.Remapper;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.IincInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.LookupSwitchInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.MultiANewArrayInsnNode;
import org.objectweb.asm.tree.TableSwitchInsnNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.BasicValue;
import org.objectweb.asm.tree.analysis.BasicVerifier;
import org.objectweb.asm.util.CheckClassAdapter;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.BiFunction;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Task 25 Criterion 1 independent verifier for:
 *   1. Every name conversion across official Mojang ProGuard mappings, MCP joined.tsrg, and
 *      Fabric intermediary-1.20.1-v2.jar (forward class, reverse class, owner-qualified field,
 *      ownerless SRG field, owner+descriptor method, and ownerless/reflection SRG method).
 *   2. Every remapped / transformed class in .cache/remapped/ produced by ForgeApiRemapper:
 *      - forge-1.20.1-47.4.32-universal-intermediary.jar (all 1,169 classes)
 *      - forge-1.20.1-47.4.32-added-mc-intermediary.jar (all 8 added MC classes)
 *      - forge-1.20.1-47.4.32-server-extra-mc-intermediary.jar (1 server-extra MC class)
 *      - eventbus-6.2.33-artynis.jar + 4 stripped FML runtime jars (all classes checked against
 *        source jars + REPLACED_CLASSES_BY_JAR).
 *
 * Ground-truth tables are parsed directly from the official mapping files with zero shared
 * mapping logic from kernel/.
 */
public final class Task25ExhaustiveForgeAndMappingVerifier {
    private static final String EVENT_INTERNAL = "net/minecraftforge/eventbus/api/Event";
    private static final String GENERIC_EVENT_INTERNAL = "net/minecraftforge/eventbus/api/GenericEvent";
    private static final String CAP_TOKEN_INTERNAL = "net/minecraftforge/common/capabilities/CapabilityToken";
    private static final String SUBSCRIBE_EVENT_DESC = "Lnet/minecraftforge/eventbus/api/SubscribeEvent;";
    private static final String LISTENER_LIST_DESC = "Lnet/minecraftforge/eventbus/ListenerList;";
    private static final String D32_BRIDGE_INTERNAL =
            "io/github/lijiahua1024/rotcennoc/kernel/bridge/ArtynisD32Bridge";

    public static void main(String[] args) throws Exception {
        if (args.length < 1) {
            System.err.println("Usage: Task25ExhaustiveForgeAndMappingVerifier <outJson>");
            System.exit(2);
        }
        Path outJson = Path.of(args[0]);
        Path root = Paths.get(System.getProperty("artynis.root", ".")).toAbsolutePath().normalize();
        Path cache = root.resolve(".cache");

        long t0 = System.currentTimeMillis();

        Path mojangMap = cache.resolve("forge-client/libraries/net/minecraft/client/1.20.1-20230612.114412/client-1.20.1-20230612.114412-mappings.txt");
        Path mcpZip = cache.resolve("downloads/mcp_config-1.20.1-20230612.114412.zip");
        Path interJar = cache.resolve("downloads/intermediary-1.20.1-v2.jar");
        Path vanillaClientSrg = cache.resolve("forge-client/libraries/net/minecraft/client/1.20.1-20230612.114412/client-1.20.1-20230612.114412-srg.jar");
        Path vanillaServerSrg = cache.resolve("forge-server/libraries/net/minecraft/server/1.20.1-20230612.114412/server-1.20.1-20230612.114412-srg.jar");
        Path forgeClientJar = cache.resolve("forge-client/libraries/net/minecraftforge/forge/1.20.1-47.4.32/forge-1.20.1-47.4.32-client.jar");
        Path forgeUniversalSrc = cache.resolve("downloads/forge-1.20.1-47.4.32-universal.jar");

        JsonObject manifestRoot = JsonParser.parseString(
                Files.readString(root.resolve("patches/manifest.json"), StandardCharsets.UTF_8)
        ).getAsJsonObject();

        // 1. Load independent ground-truth tables
        ReferenceMappings ref = new ReferenceMappings();
        ref.load(mojangMap, mcpZip, interJar, vanillaClientSrg, vanillaServerSrg, forgeClientJar, forgeUniversalSrc);

        // 2. Load kernel mapper + reflection bridge + FMLLoader srgNameFunction
        SrgToIntermediaryMapper kernelMapper = new SrgToIntermediaryMapper();
        kernelMapper.load(mojangMap, mcpZip, interJar, vanillaClientSrg, vanillaServerSrg, forgeClientJar, forgeUniversalSrc);
        ArtynisReflectionBridge.init(kernelMapper);
        ArtynisFmlBootstrap.activateRuntimeSrgMapping(kernelMapper);
        BiFunction<INameMappingService.Domain, String, String> fmlSrgFn =
                FMLLoader.getNameFunction("srg").orElseThrow(() -> new IllegalStateException("FMLLoader srgNameFunction missing"));

        // 3. Exhaustively check all 6 name-mapping inventories
        JsonObject mappingsReport = verifyAllNameMappings(ref, kernelMapper, fmlSrgFn, forgeClientJar, manifestRoot);

        // 4. Exhaustively check all remapped Forge & runtime jars under .cache/remapped/
        JsonObject remappedJarsReport = verifyRemappedForgeJars(cache, ref, forgeClientJar, forgeUniversalSrc, manifestRoot);

        long elapsed = System.currentTimeMillis() - t0;
        JsonObject out = new JsonObject();
        out.addProperty("elapsed_ms", elapsed);
        out.add("name_mappings", mappingsReport);
        out.add("remapped_jars", remappedJarsReport);

        int unexpectedMappingFailures = mappingsReport.get("unexpected_failed_count").getAsInt();
        int remappedJarFailures = remappedJarsReport.get("failed_count").getAsInt();
        out.addProperty("unexpected_failed_count", unexpectedMappingFailures + remappedJarFailures);
        out.addProperty("total_failed_count",
                mappingsReport.get("failed_count").getAsInt() + remappedJarFailures);

        Files.createDirectories(outJson.toAbsolutePath().getParent());
        Files.writeString(
                outJson,
                new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(out),
                StandardCharsets.UTF_8
        );
        System.out.println("[task25-exhaustive-java] Wrote " + outJson + " in " + elapsed + " ms"
                + " (mapping inventory=" + mappingsReport.get("inventory_count").getAsInt()
                + ", mapping failed=" + mappingsReport.get("failed_count").getAsInt()
                + ", unexpected=" + (unexpectedMappingFailures + remappedJarFailures)
                + ", remapped classes=" + remappedJarsReport.get("inventory_count").getAsInt()
                + ", remapped failed=" + remappedJarFailures + ")");
    }

    private static JsonObject verifyAllNameMappings(
            ReferenceMappings ref,
            SrgToIntermediaryMapper kernelMapper,
            BiFunction<INameMappingService.Domain, String, String> fmlSrgFn,
            Path forgeClientJar,
            JsonObject manifestRoot
    ) throws IOException {
        Map<String, String> expectedClassMap = new TreeMap<>(ref.mojToInter);
        if (manifestRoot.has("added_classes")) {
            for (JsonElement el : manifestRoot.getAsJsonArray("added_classes")) {
                JsonObject o = el.getAsJsonObject();
                expectedClassMap.put(o.get("moj").getAsString(), o.get("inter").getAsString());
            }
        }
        try (ZipFile zf = new ZipFile(forgeClientJar.toFile())) {
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                ZipEntry ze = en.nextElement();
                if (!ze.getName().endsWith(".class")) continue;
                String moj = ze.getName().substring(0, ze.getName().length() - 6);
                if (!moj.startsWith("net/minecraft/") && !moj.startsWith("com/mojang/")) continue;
                if (!expectedClassMap.containsKey(moj) && ref.isKnownMojOrInner(moj)) {
                    expectedClassMap.put(moj, ref.mapClass(moj));
                }
            }
        }

        // 2A. Forward class mappings
        int fwdInv = expectedClassMap.size();
        int fwdChecked = 0;
        List<String> fwdFailures = new ArrayList<>();
        for (Map.Entry<String, String> e : expectedClassMap.entrySet()) {
            String moj = e.getKey();
            String expInter = e.getValue();
            String gotInter = kernelMapper.mapClass(moj);
            String expDot = expInter.replace('/', '.');
            String mojDot = moj.replace('/', '.');
            String gotRefl = ArtynisReflectionBridge.remapClassName(mojDot);
            String gotFml = fmlSrgFn.apply(INameMappingService.Domain.CLASS, mojDot);
            fwdChecked++;
            if (!expInter.equals(gotInter) || !expDot.equals(gotRefl) || !expDot.equals(gotFml)) {
                fwdFailures.add(moj + " expected=" + expInter + " mapClass=" + gotInter
                        + " refl=" + gotRefl + " fml=" + gotFml);
            }
        }

        // 2B. Reverse class mappings
        int revInv = expectedClassMap.size();
        int revChecked = 0;
        List<String> revKnownBug2Failures = new ArrayList<>();
        List<String> revUnexpectedFailures = new ArrayList<>();
        for (Map.Entry<String, String> e : expectedClassMap.entrySet()) {
            String moj = e.getKey();
            String inter = e.getValue();
            String gotMoj = kernelMapper.interToMoj(inter);
            revChecked++;
            if (!moj.equals(gotMoj)) {
                String msg = inter + " -> got=" + gotMoj + " expected=" + moj;
                if (inter.contains("$artynisForge$") && gotMoj != null && gotMoj.contains("$artynisForge$")) {
                    revKnownBug2Failures.add(msg);
                } else {
                    revUnexpectedFailures.add(msg);
                }
            }
        }

        // 2C & 2D. Field mappings
        int ownFieldInv = ref.fieldRows.size();
        int ownFieldChecked = 0;
        List<String> ownFieldFailures = new ArrayList<>();

        int uniqFieldInv = 0;
        int uniqFieldChecked = 0;
        List<String> uniqFieldFailures = new ArrayList<>();

        for (FieldRow row : ref.fieldRows) {
            ownFieldChecked++;
            String gotDirect = kernelMapper.mapFieldName(row.mojOwner(), row.srgName());
            String gotFallback = kernelMapper.mapFieldNameWithFallback(row.mojOwner(), row.srgName());
            if (!row.interName().equals(gotDirect) || !row.interName().equals(gotFallback)) {
                ownFieldFailures.add(row.mojOwner() + "." + row.srgName() + " expected=" + row.interName()
                        + " direct=" + gotDirect + " fallback=" + gotFallback);
            }
            if (row.srgName().startsWith("f_")) {
                uniqFieldInv++;
                uniqFieldChecked++;
                String gotUniq = kernelMapper.remapUniqueSrgField(row.srgName());
                String gotRefl = ArtynisReflectionBridge.remapFieldNameSimple(row.srgName());
                String gotFml = fmlSrgFn.apply(INameMappingService.Domain.FIELD, row.srgName());
                if (!row.interName().equals(gotUniq) || !row.interName().equals(gotRefl) || !row.interName().equals(gotFml)) {
                    uniqFieldFailures.add(row.mojOwner() + "." + row.srgName() + " expected=" + row.interName()
                            + " uniq=" + gotUniq + " refl=" + gotRefl + " fml=" + gotFml);
                }
            }
        }

        // 2E & 2F. Method mappings
        int ownMethodInv = ref.methodRows.size();
        int ownMethodChecked = 0;
        List<String> ownMethodFailures = new ArrayList<>();

        int uniqMethodInv = 0;
        int uniqMethodChecked = 0;
        List<String> uniqMethodKnownBug1Failures = new ArrayList<>();
        List<String> uniqMethodUnexpectedFailures = new ArrayList<>();
        Set<String> collidingSrgIds = new TreeSet<>();

        Map<String, Set<String>> srgMethodTargets = new HashMap<>();
        for (MethodRow row : ref.methodRows) {
            if (row.srgName().startsWith("m_")) {
                srgMethodTargets.computeIfAbsent(row.srgName(), k -> new TreeSet<>()).add(row.interName());
            }
        }

        for (MethodRow row : ref.methodRows) {
            ownMethodChecked++;
            String gotDirect = kernelMapper.mapMethodName(row.mojOwner(), row.srgName(), row.mojDesc());
            String gotFallback = kernelMapper.mapMethodNameWithFallback(row.mojOwner(), row.srgName(), row.mojDesc());
            if (!row.interName().equals(gotDirect) || !row.interName().equals(gotFallback)) {
                ownMethodFailures.add(row.mojOwner() + "#" + row.srgName() + row.mojDesc()
                        + " expected=" + row.interName() + " direct=" + gotDirect + " fallback=" + gotFallback);
            }
            if (row.srgName().startsWith("m_")) {
                uniqMethodInv++;
                uniqMethodChecked++;
                String gotUniq = kernelMapper.remapUniqueSrgMethod(row.srgName());
                String gotRefl = ArtynisReflectionBridge.remapMethodNameSimple(row.srgName());
                String gotFml = fmlSrgFn.apply(INameMappingService.Domain.METHOD, row.srgName());
                if (!row.interName().equals(gotUniq) || !row.interName().equals(gotRefl) || !row.interName().equals(gotFml)) {
                    Set<String> targets = srgMethodTargets.getOrDefault(row.srgName(), Set.of());
                    String msg = row.mojOwner() + "#" + row.srgName() + row.mojDesc()
                            + " expected=" + row.interName() + " got=" + gotUniq
                            + " (distinct_inter_targets=" + targets.size() + ")";
                    if (targets.size() > 1 && targets.contains(gotUniq) && gotUniq.equals(gotRefl) && gotUniq.equals(gotFml)) {
                        collidingSrgIds.add(row.srgName());
                        uniqMethodKnownBug1Failures.add(msg);
                    } else {
                        uniqMethodUnexpectedFailures.add(msg);
                    }
                }
            }
        }

        // Task 32 resolves ambiguous SRG ids at runtime from the owner and parameter types, so every
        // method row is checked through that path too. Rows that differ only in return type share a key.
        Map<String, Set<String>> ownerParamTargets = new TreeMap<>();
        Map<String, MethodRow> ownerParamRows = new TreeMap<>();
        for (MethodRow row : ref.methodRows) {
            if (!row.srgName().startsWith("m_")) continue;
            String params = row.mojDesc().substring(0, row.mojDesc().indexOf(')') + 1);
            String key = row.mojOwner() + "#" + row.srgName() + params;
            ownerParamTargets.computeIfAbsent(key, k -> new TreeSet<>()).add(row.interName());
            ownerParamRows.put(key, row);
        }
        List<String> ownerParamFailures = new ArrayList<>();
        for (Map.Entry<String, MethodRow> e : ownerParamRows.entrySet()) {
            MethodRow row = e.getValue();
            String params = row.mojDesc().substring(0, row.mojDesc().indexOf(')') + 1);
            String got = kernelMapper.mapMethodNameByOwnerAndParams(row.mojOwner(), row.srgName(), params);
            if (!ownerParamTargets.get(e.getKey()).contains(got)) {
                ownerParamFailures.add(e.getKey() + " expected=" + ownerParamTargets.get(e.getKey()) + " got=" + got);
            }
        }

        JsonArray subTables = new JsonArray();
        subTables.add(buildTableJson("owner_params_srg_methods", ownerParamRows.size(), ownerParamRows.size(),
                ownerParamFailures.size(), 0, ownerParamFailures));
        subTables.add(buildTableJson("forward_classes", fwdInv, fwdChecked, fwdFailures.size(), 0, fwdFailures));
        subTables.add(buildTableJson("reverse_classes", revInv, revChecked,
                revKnownBug2Failures.size() + revUnexpectedFailures.size(),
                revKnownBug2Failures.size(),
                concatLists(revUnexpectedFailures, revKnownBug2Failures)));
        subTables.add(buildTableJson("owner_fields", ownFieldInv, ownFieldChecked, ownFieldFailures.size(), 0, ownFieldFailures));
        subTables.add(buildTableJson("ownerless_srg_fields", uniqFieldInv, uniqFieldChecked, uniqFieldFailures.size(), 0, uniqFieldFailures));
        subTables.add(buildTableJson("owner_desc_methods", ownMethodInv, ownMethodChecked, ownMethodFailures.size(), 0, ownMethodFailures));
        subTables.add(buildTableJson("ownerless_srg_methods", uniqMethodInv, uniqMethodChecked,
                uniqMethodKnownBug1Failures.size() + uniqMethodUnexpectedFailures.size(),
                uniqMethodKnownBug1Failures.size(),
                concatLists(uniqMethodUnexpectedFailures, uniqMethodKnownBug1Failures)));

        int totalInv = fwdInv + revInv + ownFieldInv + uniqFieldInv + ownMethodInv + uniqMethodInv
                + ownerParamRows.size();
        int totalChecked = fwdChecked + revChecked + ownFieldChecked + uniqFieldChecked + ownMethodChecked
                + uniqMethodChecked + ownerParamRows.size();
        int knownBugFailed = revKnownBug2Failures.size() + uniqMethodKnownBug1Failures.size();
        int unexpectedFailed = fwdFailures.size() + revUnexpectedFailures.size() + ownFieldFailures.size()
                + uniqFieldFailures.size() + ownMethodFailures.size() + uniqMethodUnexpectedFailures.size()
                + ownerParamFailures.size();

        JsonObject res = new JsonObject();
        res.addProperty("inventory_count", totalInv);
        res.addProperty("checked_count", totalChecked);
        res.addProperty("unchecked_count", totalInv - totalChecked);
        res.addProperty("failed_count", knownBugFailed + unexpectedFailed);
        res.addProperty("known_readonly_bug_failed_count", knownBugFailed);
        res.addProperty("unexpected_failed_count", unexpectedFailed);
        res.addProperty("t25_bug1_multi_target_srg_method_ids", collidingSrgIds.size());
        res.addProperty("t25_bug1_failed_owner_method_rows", uniqMethodKnownBug1Failures.size());
        res.addProperty("t25_bug2_failed_reverse_inner_classes", revKnownBug2Failures.size());
        res.add("sub_inventories", subTables);
        return res;
    }

    private static JsonObject verifyRemappedForgeJars(
            Path cache,
            ReferenceMappings ref,
            Path forgeClientJar,
            Path forgeUniversalSrc,
            JsonObject manifestRoot
    ) throws IOException {
        Path remappedDir = cache.resolve("remapped");
        Path univOut = remappedDir.resolve("forge-1.20.1-47.4.32-universal-intermediary.jar");
        Path addedOut = remappedDir.resolve("forge-1.20.1-47.4.32-added-mc-intermediary.jar");
        Path extraOut = remappedDir.resolve("forge-1.20.1-47.4.32-server-extra-mc-intermediary.jar");

        List<String> failures = new ArrayList<>();
        Remapper refRemapper = ref.createRemapper();

        Map<String, byte[]> srcUniv = loadAllJarClasses(forgeUniversalSrc);
        Map<String, byte[]> dstUniv = loadAllJarClasses(univOut);

        Map<String, ClassNode> refNodes = new TreeMap<>();
        Map<String, String> superMap = new HashMap<>();
        superMap.put(GENERIC_EVENT_INTERNAL, EVENT_INTERNAL);
        Path rawEventBusJar = cache.resolve("forge-client/libraries/net/minecraftforge/eventbus/6.2.33/eventbus-6.2.33.jar");
        if (Files.isRegularFile(rawEventBusJar)) {
            for (Map.Entry<String, byte[]> e : loadAllJarClasses(rawEventBusJar).entrySet()) {
                ClassReader cr = new ClassReader(e.getValue());
                if (cr.getSuperName() != null) {
                    superMap.put(cr.getClassName(), cr.getSuperName());
                }
            }
        }
        for (Map.Entry<String, byte[]> e : srcUniv.entrySet()) {
            ClassNode cn = ref.remapClassToNode(e.getValue(), refRemapper);
            remapExactMojangClassLdcStrings(cn, ref);
            refNodes.put(cn.name, cn);
            if (cn.superName != null) superMap.put(cn.name, cn.superName);
        }

        int univInv = refNodes.size();
        int univChecked = 0;
        List<String> univFailures = new ArrayList<>();

        for (String extraName : dstUniv.keySet()) {
            if (!refNodes.containsKey(extraName)) {
                univFailures.add("Unexpected extra class in remapped forge-universal: " + extraName);
            }
        }

        for (Map.Entry<String, ClassNode> e : refNodes.entrySet()) {
            String clsName = e.getKey();
            ClassNode refCn = e.getValue();
            univChecked++;
            byte[] actualBytes = dstUniv.get(clsName);
            if (actualBytes == null) {
                univFailures.add("Missing class in remapped forge-universal: " + clsName);
                continue;
            }
            verifyAsmStructure(clsName, actualBytes, univFailures);
            ClassNode actCn = readNode(actualBytes);

            if (!Objects.equals(refCn.superName, actCn.superName)) {
                univFailures.add(clsName + ": superName mismatch expected=" + refCn.superName + " actual=" + actCn.superName);
            }
            if (!Objects.equals(refCn.interfaces, actCn.interfaces)) {
                univFailures.add(clsName + ": interfaces mismatch expected=" + refCn.interfaces + " actual=" + actCn.interfaces);
            }
            boolean hasSubscribeEvent = hasSubscribeEventMethod(refCn);
            if (actCn.access != refCn.access) {
                boolean widenedPublic = hasSubscribeEvent && (actCn.access & Opcodes.ACC_PUBLIC) != 0;
                if (!widenedPublic) {
                    univFailures.add(clsName + ": class access mismatch expected=0x"
                            + Integer.toHexString(refCn.access) + " actual=0x" + Integer.toHexString(actCn.access));
                }
            }

            boolean isEventSub = EVENT_INTERNAL.equals(clsName) || isEventSubclass(actCn.superName, superMap);
            boolean isCapToken = CAP_TOKEN_INTERNAL.equals(clsName) || CAP_TOKEN_INTERNAL.equals(actCn.superName);

            Map<String, FieldNode> actFields = new HashMap<>();
            for (FieldNode fn : actCn.fields) actFields.put(fn.name, fn);
            for (FieldNode rfn : refCn.fields) {
                FieldNode afn = actFields.remove(rfn.name);
                if (afn == null) {
                    univFailures.add(clsName + ": missing field " + rfn.name + ":" + rfn.desc);
                    continue;
                }
                if (!Objects.equals(rfn.desc, afn.desc)) {
                    univFailures.add(clsName + "." + rfn.name + ": field desc mismatch expected=" + rfn.desc + " actual=" + afn.desc);
                }
                if (rfn.access != afn.access) {
                    int expectedObjHolder = (rfn.access & ~Opcodes.ACC_FINAL) | Opcodes.ACC_SYNTHETIC;
                    if (afn.access != expectedObjHolder) {
                        univFailures.add(clsName + "." + rfn.name + ": field access mismatch expected=0x"
                                + Integer.toHexString(rfn.access) + " actual=0x" + Integer.toHexString(afn.access));
                    }
                }
            }
            for (FieldNode extraFn : actFields.values()) {
                if (!(isEventSub && "LISTENER_LIST".equals(extraFn.name) && LISTENER_LIST_DESC.equals(extraFn.desc))) {
                    univFailures.add(clsName + ": unexpected extra field " + extraFn.name + ":" + extraFn.desc);
                }
            }

            Map<String, MethodNode> actMethods = new HashMap<>();
            for (MethodNode mn : actCn.methods) actMethods.put(mn.name + mn.desc, mn);
            for (MethodNode rmn : refCn.methods) {
                String sig = rmn.name + rmn.desc;
                MethodNode amn = actMethods.remove(sig);
                if (amn == null) {
                    univFailures.add(clsName + ": missing method " + sig);
                    continue;
                }
                if (rmn.access != amn.access) {
                    boolean subMethod = hasAnnotation(rmn, SUBSCRIBE_EVENT_DESC) && (amn.access & Opcodes.ACC_PUBLIC) != 0;
                    boolean capTokenDefinalize = CAP_TOKEN_INTERNAL.equals(clsName)
                            && "getType()Ljava/lang/String;".equals(sig)
                            && amn.access == (rmn.access & ~Opcodes.ACC_FINAL);
                    if (!subMethod && !capTokenDefinalize) {
                        univFailures.add(clsName + "#" + sig + ": method access mismatch expected=0x"
                                + Integer.toHexString(rmn.access) + " actual=0x" + Integer.toHexString(amn.access));
                    }
                }
                if (isEventSub && ("<clinit>()V".equals(sig)
                        || ("getListenerList()" + LISTENER_LIST_DESC).equals(sig)
                        || "isCancelable()Z".equals(sig)
                        || "hasResult()Z".equals(sig))) {
                    continue;
                }
                if ("net/minecraftforge/resource/PathPackResources".equals(clsName) && "method_14408".equals(rmn.name)) {
                    if (!hasLeadingD32Guard(amn)) {
                        univFailures.add(clsName + "#" + sig + ": missing expected D32 empty-path guard");
                    }
                    continue;
                }
                String diff = compareInstructions(rmn, amn);
                if (diff != null) {
                    univFailures.add(clsName + "#" + sig + ": instruction mismatch: " + diff);
                }
            }
            for (Map.Entry<String, MethodNode> extraMe : actMethods.entrySet()) {
                String sig = extraMe.getKey();
                boolean allowedEvent = isEventSub && ("<init>()V".equals(sig)
                        || "<clinit>()V".equals(sig)
                        || ("getListenerList()" + LISTENER_LIST_DESC).equals(sig)
                        || "isCancelable()Z".equals(sig)
                        || "hasResult()Z".equals(sig));
                boolean allowedCap = CAP_TOKEN_INTERNAL.equals(actCn.superName) && "getType()Ljava/lang/String;".equals(sig) && isValidCapTokenGetType(extraMe.getValue());
                boolean allowedFrapi = ("isVanillaAdapter" + ForgeModelFrapiSynthesizer.IS_VANILLA_ADAPTER_DESC).equals(sig)
                        || ("emitBlockQuads" + ForgeModelFrapiSynthesizer.EMIT_BLOCK_QUADS_DESC).equals(sig)
                        || ("emitItemQuads" + ForgeModelFrapiSynthesizer.EMIT_ITEM_QUADS_DESC).equals(sig);
                if (!allowedEvent && !allowedCap && !allowedFrapi) {
                    univFailures.add(clsName + ": unexpected extra method " + sig);
                }
            }
        }

        Map<String, String> expectedExtraMc = new LinkedHashMap<>();
        if (manifestRoot.has("added_classes")) {
            for (JsonElement el : manifestRoot.getAsJsonArray("added_classes")) {
                JsonObject o = el.getAsJsonObject();
                expectedExtraMc.put(o.get("moj").getAsString(), o.get("inter").getAsString());
            }
        }
        String lanPingerMoj = "net/minecraft/client/server/LanServerPinger";
        String lanPingerInter = ref.mapClass(lanPingerMoj);

        Map<String, byte[]> forgeCliClasses = loadAllJarClasses(forgeClientJar);
        Map<String, byte[]> addedActual = loadAllJarClasses(addedOut);
        Map<String, byte[]> extraActual = loadAllJarClasses(extraOut);

        int addedInv = expectedExtraMc.size() + 1;
        int addedChecked = 0;
        List<String> addedFailures = new ArrayList<>();

        for (Map.Entry<String, String> e : expectedExtraMc.entrySet()) {
            addedChecked++;
            verifySingleRemappedMcClass(e.getKey(), e.getValue(), forgeCliClasses, addedActual, ref, refRemapper, addedFailures);
        }
        addedChecked++;
        verifySingleRemappedMcClass(lanPingerMoj, lanPingerInter, forgeCliClasses, extraActual, ref, refRemapper, addedFailures);

        Path libsDir = cache.resolve("forge-client/libraries");
        Map<String, Path> runtimeJarSources = new LinkedHashMap<>();
        runtimeJarSources.put("eventbus-6.2.33.jar", libsDir.resolve("net/minecraftforge/eventbus/6.2.33/eventbus-6.2.33.jar"));
        runtimeJarSources.put("fmlcore-1.20.1-47.4.32.jar", libsDir.resolve("net/minecraftforge/fmlcore/1.20.1-47.4.32/fmlcore-1.20.1-47.4.32.jar"));
        runtimeJarSources.put("fmlloader-1.20.1-47.4.32.jar", libsDir.resolve("net/minecraftforge/fmlloader/1.20.1-47.4.32/fmlloader-1.20.1-47.4.32.jar"));
        runtimeJarSources.put("javafmllanguage-1.20.1-47.4.32.jar", libsDir.resolve("net/minecraftforge/javafmllanguage/1.20.1-47.4.32/javafmllanguage-1.20.1-47.4.32.jar"));
        runtimeJarSources.put("mclanguage-1.20.1-47.4.32.jar", libsDir.resolve("net/minecraftforge/mclanguage/1.20.1-47.4.32/mclanguage-1.20.1-47.4.32.jar"));

        int rtInv = 0;
        int rtChecked = 0;
        int rtStrippedVerified = 0;
        List<String> rtFailures = new ArrayList<>();

        for (Map.Entry<String, Path> je : runtimeJarSources.entrySet()) {
            String jarName = je.getKey();
            Path srcPath = je.getValue();
            String base = jarName.substring(0, jarName.length() - 4);
            Path outPath = remappedDir.resolve(base + "-artynis.jar");
            Set<String> replaced = ForgeApiRemapper.REPLACED_CLASSES_BY_JAR.getOrDefault(jarName, Set.of());

            Map<String, byte[]> srcMap = loadAllJarClasses(srcPath);
            Map<String, byte[]> outMap = Files.isRegularFile(outPath) ? loadAllJarClasses(outPath) : Map.of();
            if (!Files.isRegularFile(outPath)) {
                rtFailures.add("Missing prepared runtime jar: " + outPath);
            }

            for (Map.Entry<String, byte[]> ce : srcMap.entrySet()) {
                String cls = ce.getKey();
                rtInv++;
                rtChecked++;
                boolean shouldStrip = isReplacedOrInner(cls, replaced);
                byte[] outBytes = outMap.get(cls);
                if (shouldStrip) {
                    if (outBytes != null) {
                        rtFailures.add(jarName + ": replaced class was NOT stripped: " + cls);
                    } else {
                        rtStrippedVerified++;
                    }
                    continue;
                }
                if (outBytes == null) {
                    rtFailures.add(jarName + ": non-replaced class missing from output jar: " + cls);
                    continue;
                }
                if ("eventbus-6.2.33.jar".equals(jarName) && cls.startsWith("net/minecraftforge/eventbus/api/")) {
                    verifyAsmStructure(cls, outBytes, rtFailures);
                } else if (!Arrays.equals(ce.getValue(), outBytes)) {
                    rtFailures.add(jarName + ": unexpected bytecode change in stripped runtime jar on " + cls);
                }
            }
        }

        failures.addAll(univFailures);
        failures.addAll(addedFailures);
        failures.addAll(rtFailures);

        JsonArray subTables = new JsonArray();
        subTables.add(buildTableJson("forge_universal_classes", univInv, univChecked, univFailures.size(), 0, univFailures));
        subTables.add(buildTableJson("forge_added_and_extra_mc_classes", addedInv, addedChecked, addedFailures.size(), 0, addedFailures));
        subTables.add(buildTableJson("forge_runtime_stripped_and_eventbus_classes", rtInv, rtChecked, rtFailures.size(), 0, rtFailures));

        JsonObject res = new JsonObject();
        res.addProperty("inventory_count", univInv + addedInv + rtInv);
        res.addProperty("checked_count", univChecked + addedChecked + rtChecked);
        res.addProperty("unchecked_count", (univInv + addedInv + rtInv) - (univChecked + addedChecked + rtChecked));
        res.addProperty("failed_count", failures.size());
        res.addProperty("stripped_replaced_class_entries_verified", rtStrippedVerified);
        res.add("sub_inventories", subTables);
        return res;
    }

    private static void verifySingleRemappedMcClass(
            String moj,
            String inter,
            Map<String, byte[]> forgeCliClasses,
            Map<String, byte[]> actualJarClasses,
            ReferenceMappings ref,
            Remapper refRemapper,
            List<String> failures
    ) {
        byte[] srcBytes = forgeCliClasses.get(moj);
        byte[] actBytes = actualJarClasses.get(inter);
        if (srcBytes == null) {
            failures.add("Source class missing in forge-client.jar: " + moj);
            return;
        }
        if (actBytes == null) {
            failures.add("Remapped class missing in output jar: " + inter + " (" + moj + ")");
            return;
        }
        verifyAsmStructure(inter, actBytes, failures);
        ClassNode refCn = ref.remapClassToNode(srcBytes, refRemapper);
        ClassNode actCn = readNode(actBytes);
        if (!Objects.equals(refCn.name, actCn.name) || !Objects.equals(refCn.superName, actCn.superName)
                || !Objects.equals(refCn.interfaces, actCn.interfaces)) {
            failures.add(inter + ": header mismatch vs reference remapped class");
            return;
        }
        Map<String, MethodNode> actMethods = new HashMap<>();
        for (MethodNode mn : actCn.methods) actMethods.put(mn.name + mn.desc, mn);
        for (MethodNode rmn : refCn.methods) {
            MethodNode amn = actMethods.remove(rmn.name + rmn.desc);
            if (amn == null) {
                failures.add(inter + ": missing method " + rmn.name + rmn.desc);
            } else {
                String diff = compareInstructions(rmn, amn);
                if (diff != null) {
                    failures.add(inter + "#" + rmn.name + rmn.desc + ": " + diff);
                }
            }
        }
        if (!actMethods.isEmpty()) {
            failures.add(inter + ": unexpected extra methods " + actMethods.keySet());
        }
    }

    private static boolean isReplacedOrInner(String cls, Set<String> replaced) {
        if (replaced.contains(cls)) return true;
        for (String r : replaced) {
            if (cls.startsWith(r + "$")) return true;
        }
        return false;
    }

    private static boolean hasLeadingD32Guard(MethodNode mn) {
        if (mn.instructions == null) return false;
        for (AbstractInsnNode n = mn.instructions.getFirst(); n != null; n = n.getNext()) {
            if (n instanceof MethodInsnNode mi
                    && D32_BRIDGE_INTERNAL.equals(mi.owner)
                    && "handleDirectEmptyPathForgePack".equals(mi.name)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isValidCapTokenGetType(MethodNode mn) {
        if (mn == null || mn.instructions == null) return false;
        boolean sawNonEmptyLdc = false;
        boolean sawAreturn = false;
        for (AbstractInsnNode n = mn.instructions.getFirst(); n != null; n = n.getNext()) {
            if (n instanceof LdcInsnNode ldc && ldc.cst instanceof String s && !s.isEmpty()) {
                sawNonEmptyLdc = true;
            } else if (n.getOpcode() == Opcodes.ARETURN) {
                sawAreturn = true;
            }
        }
        return sawNonEmptyLdc && sawAreturn;
    }

    private static boolean isEventSubclass(String superName, Map<String, String> superMap) {
        String cur = superName;
        Set<String> seen = new HashSet<>();
        while (cur != null && seen.add(cur)) {
            if (EVENT_INTERNAL.equals(cur) || GENERIC_EVENT_INTERNAL.equals(cur)) return true;
            cur = superMap.get(cur);
        }
        return false;
    }

    private static boolean hasSubscribeEventMethod(ClassNode cn) {
        if (cn.methods == null) return false;
        for (MethodNode mn : cn.methods) {
            if (hasAnnotation(mn, SUBSCRIBE_EVENT_DESC)) return true;
        }
        return false;
    }

    private static boolean hasAnnotation(MethodNode mn, String desc) {
        if (mn.visibleAnnotations != null) {
            for (AnnotationNode an : mn.visibleAnnotations) {
                if (desc.equals(an.desc)) return true;
            }
        }
        return false;
    }

    private static void remapExactMojangClassLdcStrings(ClassNode cn, ReferenceMappings ref) {
        if (cn.methods == null) return;
        for (MethodNode mn : cn.methods) {
            if (mn.instructions == null) continue;
            for (AbstractInsnNode n = mn.instructions.getFirst(); n != null; n = n.getNext()) {
                if (n instanceof LdcInsnNode ldc && ldc.cst instanceof String s) {
                    if (!s.startsWith("net.minecraft.") && !s.startsWith("com.mojang.")) continue;
                    String internal = s.replace('.', '/');
                    if (ref.mojToInter.containsKey(internal)) {
                        String mapped = ref.mapClass(internal);
                        if (!mapped.equals(internal)) {
                            ldc.cst = mapped.replace('/', '.');
                        }
                    }
                }
            }
        }
    }

    private static void verifyAsmStructure(String clsName, byte[] bytes, List<String> failures) {
        ClassNode cn = new ClassNode();
        try {
            ClassReader cr = new ClassReader(bytes);
            cr.accept(new CheckClassAdapter(new ClassWriter(0), false), 0);
            cr.accept(cn, 0);
        } catch (Throwable t) {
            failures.add(clsName + ": CheckClassAdapter threw " + t);
            return;
        }
        if (cn.methods == null) return;
        for (MethodNode mn : cn.methods) {
            if ((mn.access & (Opcodes.ACC_ABSTRACT | Opcodes.ACC_NATIVE)) != 0
                    || mn.instructions == null || mn.instructions.size() == 0) {
                continue;
            }
            try {
                Analyzer<BasicValue> analyzer = new Analyzer<>(new BasicVerifier());
                analyzer.analyze(cn.name, mn);
            } catch (Throwable t) {
                failures.add(clsName + "#" + mn.name + mn.desc + ": BasicVerifier error: " + t.getMessage());
            }
        }
    }

    private static Map<String, byte[]> loadAllJarClasses(Path jarPath) throws IOException {
        Map<String, byte[]> map = new TreeMap<>();
        try (ZipFile zf = new ZipFile(jarPath.toFile())) {
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                ZipEntry ze = en.nextElement();
                if (ze.isDirectory() || !ze.getName().endsWith(".class") || ze.getName().startsWith("META-INF/versions/")) {
                    continue;
                }
                String internal = ze.getName().substring(0, ze.getName().length() - 6);
                try (InputStream is = zf.getInputStream(ze)) {
                    map.put(internal, is.readAllBytes());
                }
            }
        }
        return map;
    }

    private static ClassNode readNode(byte[] bytes) {
        ClassNode cn = new ClassNode();
        new ClassReader(bytes).accept(cn, 0);
        return cn;
    }

    private static String compareInstructions(MethodNode expected, MethodNode actual) {
        List<AbstractInsnNode> eList = realInsns(expected.instructions);
        List<AbstractInsnNode> aList = realInsns(actual.instructions);
        if (eList.size() != aList.size()) {
            return "insn count expected=" + eList.size() + " actual=" + aList.size();
        }
        Map<LabelNode, Integer> eLabels = labelOrdinals(expected.instructions);
        Map<LabelNode, Integer> aLabels = labelOrdinals(actual.instructions);
        for (int i = 0; i < eList.size(); i++) {
            AbstractInsnNode e = eList.get(i);
            AbstractInsnNode a = aList.get(i);
            if (e.getOpcode() != a.getOpcode() || e.getType() != a.getType()) {
                return "insn[" + i + "] opcode expected=" + e.getOpcode() + " actual=" + a.getOpcode();
            }
            if (!sameOperand(e, a, eLabels, aLabels)) {
                return "insn[" + i + "] operand mismatch";
            }
        }
        return null;
    }

    private static List<AbstractInsnNode> realInsns(InsnList list) {
        List<AbstractInsnNode> out = new ArrayList<>();
        if (list == null) return out;
        for (AbstractInsnNode n = list.getFirst(); n != null; n = n.getNext()) {
            if (n.getOpcode() >= 0) out.add(n);
        }
        return out;
    }

    private static Map<LabelNode, Integer> labelOrdinals(InsnList list) {
        Map<LabelNode, Integer> map = new IdentityHashMap<>();
        int idx = 0;
        if (list == null) return map;
        for (AbstractInsnNode n = list.getFirst(); n != null; n = n.getNext()) {
            if (n instanceof LabelNode ln) map.put(ln, idx);
            else if (n.getOpcode() >= 0) idx++;
        }
        return map;
    }

    private static boolean sameOperand(
            AbstractInsnNode a,
            AbstractInsnNode b,
            Map<LabelNode, Integer> aLabels,
            Map<LabelNode, Integer> bLabels
    ) {
        return switch (a.getType()) {
            case AbstractInsnNode.INSN -> true;
            case AbstractInsnNode.INT_INSN -> ((IntInsnNode) a).operand == ((IntInsnNode) b).operand;
            case AbstractInsnNode.VAR_INSN -> ((VarInsnNode) a).var == ((VarInsnNode) b).var;
            case AbstractInsnNode.TYPE_INSN -> Objects.equals(((TypeInsnNode) a).desc, ((TypeInsnNode) b).desc);
            case AbstractInsnNode.FIELD_INSN -> {
                FieldInsnNode fa = (FieldInsnNode) a, fb = (FieldInsnNode) b;
                yield Objects.equals(fa.owner, fb.owner) && Objects.equals(fa.name, fb.name) && Objects.equals(fa.desc, fb.desc);
            }
            case AbstractInsnNode.METHOD_INSN -> {
                MethodInsnNode ma = (MethodInsnNode) a, mb = (MethodInsnNode) b;
                yield Objects.equals(ma.owner, mb.owner) && Objects.equals(ma.name, mb.name)
                        && Objects.equals(ma.desc, mb.desc) && ma.itf == mb.itf;
            }
            case AbstractInsnNode.INVOKE_DYNAMIC_INSN -> {
                InvokeDynamicInsnNode ia = (InvokeDynamicInsnNode) a, ib = (InvokeDynamicInsnNode) b;
                yield Objects.equals(ia.name, ib.name) && Objects.equals(ia.desc, ib.desc)
                        && Objects.equals(ia.bsm, ib.bsm) && Arrays.equals(ia.bsmArgs, ib.bsmArgs);
            }
            case AbstractInsnNode.JUMP_INSN ->
                    Objects.equals(aLabels.get(((JumpInsnNode) a).label), bLabels.get(((JumpInsnNode) b).label));
            case AbstractInsnNode.LDC_INSN -> Objects.equals(((LdcInsnNode) a).cst, ((LdcInsnNode) b).cst);
            case AbstractInsnNode.IINC_INSN ->
                    ((IincInsnNode) a).var == ((IincInsnNode) b).var && ((IincInsnNode) a).incr == ((IincInsnNode) b).incr;
            case AbstractInsnNode.TABLESWITCH_INSN -> {
                TableSwitchInsnNode ta = (TableSwitchInsnNode) a, tb = (TableSwitchInsnNode) b;
                if (ta.min != tb.min || ta.max != tb.max
                        || !Objects.equals(aLabels.get(ta.dflt), bLabels.get(tb.dflt))
                        || ta.labels.size() != tb.labels.size()) yield false;
                for (int i = 0; i < ta.labels.size(); i++) {
                    if (!Objects.equals(aLabels.get(ta.labels.get(i)), bLabels.get(tb.labels.get(i)))) yield false;
                }
                yield true;
            }
            case AbstractInsnNode.LOOKUPSWITCH_INSN -> {
                LookupSwitchInsnNode la = (LookupSwitchInsnNode) a, lb = (LookupSwitchInsnNode) b;
                if (!Objects.equals(la.keys, lb.keys)
                        || !Objects.equals(aLabels.get(la.dflt), bLabels.get(lb.dflt))
                        || la.labels.size() != lb.labels.size()) yield false;
                for (int i = 0; i < la.labels.size(); i++) {
                    if (!Objects.equals(aLabels.get(la.labels.get(i)), bLabels.get(lb.labels.get(i)))) yield false;
                }
                yield true;
            }
            case AbstractInsnNode.MULTIANEWARRAY_INSN ->
                    Objects.equals(((MultiANewArrayInsnNode) a).desc, ((MultiANewArrayInsnNode) b).desc)
                            && ((MultiANewArrayInsnNode) a).dims == ((MultiANewArrayInsnNode) b).dims;
            default -> true;
        };
    }

    private static List<String> concatLists(List<String> a, List<String> b) {
        List<String> out = new ArrayList<>(a.size() + b.size());
        out.addAll(a);
        out.addAll(b);
        return out;
    }

    private static JsonObject buildTableJson(
            String name,
            int inv,
            int checked,
            int failed,
            int knownReadonlyBugFailed,
            List<String> sampleFailures
    ) {
        JsonObject o = new JsonObject();
        o.addProperty("name", name);
        o.addProperty("inventory_count", inv);
        o.addProperty("checked_count", checked);
        o.addProperty("unchecked_count", inv - checked);
        o.addProperty("failed_count", failed);
        o.addProperty("known_readonly_bug_failed_count", knownReadonlyBugFailed);
        o.addProperty("unexpected_failed_count", failed - knownReadonlyBugFailed);
        JsonArray samples = new JsonArray();
        for (int i = 0; i < Math.min(25, sampleFailures.size()); i++) {
            samples.add(sampleFailures.get(i));
        }
        o.add("sample_failures", samples);
        return o;
    }

    private record FieldRow(String mojOwner, String srgName, String interName) {}

    private record MethodRow(String mojOwner, String srgName, String mojDesc, String interName) {}

    private static final class ReferenceMappings {
        final Map<String, String> obfToMoj = new HashMap<>();
        final Map<String, String> obfToInter = new HashMap<>();
        final Map<String, String> mojToInter = new TreeMap<>();
        final Map<String, String> interToMoj = new HashMap<>();
        final Map<String, Map<String, String>> obfFieldToSrg = new HashMap<>();
        final Map<String, Map<String, String>> obfFieldToInter = new HashMap<>();
        final Map<String, Map<String, String>> obfMethodToSrg = new HashMap<>();
        final Map<String, Map<String, String>> obfMethodToInter = new HashMap<>();
        final Map<String, Map<String, String>> mojSrgFieldToInter = new HashMap<>();
        final Map<String, Map<String, String>> mojSrgFieldToObf = new HashMap<>();
        final Map<String, Map<String, String>> mojSrgMethodToInter = new HashMap<>();
        final Map<String, Map<String, String>> mojSrgMethodToObf = new HashMap<>();
        final Map<String, List<String>> mojParents = new HashMap<>();
        final List<FieldRow> fieldRows = new ArrayList<>();
        final List<MethodRow> methodRows = new ArrayList<>();

        void load(Path mojangMap, Path mcpZip, Path interJar, Path... hierarchyJars) throws IOException {
            try (BufferedReader br = Files.newBufferedReader(mojangMap, StandardCharsets.UTF_8)) {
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
            try (ZipFile zf = new ZipFile(mcpZip.toFile());
                 BufferedReader br = new BufferedReader(new InputStreamReader(
                         zf.getInputStream(zf.getEntry("config/joined.tsrg")), StandardCharsets.UTF_8))) {
                br.readLine();
                String cur = null, line;
                while ((line = br.readLine()) != null) {
                    if (line.isEmpty()) continue;
                    if (!line.startsWith("\t")) {
                        cur = line.split(" ")[0];
                    } else if (!line.startsWith("\t\t") && cur != null) {
                        String[] p = line.substring(1).split(" ");
                        if (p.length == 3) {
                            obfFieldToSrg.computeIfAbsent(cur, k -> new HashMap<>()).put(p[0], p[1]);
                        } else if (p.length == 4 && p[1].startsWith("(")) {
                            obfMethodToSrg.computeIfAbsent(cur, k -> new HashMap<>()).put(p[0] + p[1], p[2]);
                        }
                    }
                }
            }
            try (ZipFile zf = new ZipFile(interJar.toFile());
                 BufferedReader br = new BufferedReader(new InputStreamReader(
                         zf.getInputStream(zf.getEntry("mappings/mappings.tiny")), StandardCharsets.UTF_8))) {
                br.readLine();
                String cur = null, line;
                while ((line = br.readLine()) != null) {
                    if (line.isEmpty()) continue;
                    if (line.startsWith("c\t")) {
                        String[] p = line.split("\t");
                        cur = p[1];
                        obfToInter.put(cur, p[2]);
                    } else if (line.startsWith("\tf\t") && cur != null) {
                        String[] p = line.split("\t");
                        obfFieldToInter.computeIfAbsent(cur, k -> new LinkedHashMap<>()).put(p[3], p[4]);
                    } else if (line.startsWith("\tm\t") && cur != null) {
                        String[] p = line.split("\t");
                        obfMethodToInter.computeIfAbsent(cur, k -> new LinkedHashMap<>()).put(p[3] + p[2], p[4]);
                    }
                }
            }
            for (Map.Entry<String, String> e : obfToMoj.entrySet()) {
                String inter = obfToInter.get(e.getKey());
                if (inter != null) {
                    mojToInter.put(e.getValue(), inter);
                    interToMoj.put(inter, e.getValue());
                }
            }
            Remapper obfToMojR = new Remapper() {
                @Override
                public String map(String internalName) {
                    return obfToMoj.getOrDefault(internalName, internalName);
                }
            };
            for (Map.Entry<String, Map<String, String>> ce : obfFieldToSrg.entrySet()) {
                String moj = obfToMoj.getOrDefault(ce.getKey(), ce.getKey());
                Map<String, String> dst = mojSrgFieldToObf.computeIfAbsent(moj, k -> new HashMap<>());
                for (Map.Entry<String, String> fe : ce.getValue().entrySet()) {
                    dst.put(fe.getValue(), fe.getKey());
                }
            }
            for (Map.Entry<String, Map<String, String>> ce : obfFieldToInter.entrySet()) {
                String obf = ce.getKey();
                String moj = obfToMoj.getOrDefault(obf, obf);
                Map<String, String> srgF = obfFieldToSrg.getOrDefault(obf, Collections.emptyMap());
                Map<String, String> dst = mojSrgFieldToInter.computeIfAbsent(moj, k -> new HashMap<>());
                for (Map.Entry<String, String> fe : ce.getValue().entrySet()) {
                    String srg = srgF.getOrDefault(fe.getKey(), fe.getKey());
                    dst.put(srg, fe.getValue());
                    fieldRows.add(new FieldRow(moj, srg, fe.getValue()));
                }
            }
            for (Map.Entry<String, Map<String, String>> ce : obfMethodToSrg.entrySet()) {
                String moj = obfToMoj.getOrDefault(ce.getKey(), ce.getKey());
                Map<String, String> dst = mojSrgMethodToObf.computeIfAbsent(moj, k -> new HashMap<>());
                for (Map.Entry<String, String> me : ce.getValue().entrySet()) {
                    String k = me.getKey();
                    int p = k.indexOf('(');
                    dst.put(me.getValue() + obfToMojR.mapMethodDesc(k.substring(p)), k.substring(0, p));
                }
            }
            for (Map.Entry<String, Map<String, String>> ce : obfMethodToInter.entrySet()) {
                String obf = ce.getKey();
                String moj = obfToMoj.getOrDefault(obf, obf);
                Map<String, String> srgM = obfMethodToSrg.getOrDefault(obf, Collections.emptyMap());
                Map<String, String> dst = mojSrgMethodToInter.computeIfAbsent(moj, k -> new HashMap<>());
                for (Map.Entry<String, String> me : ce.getValue().entrySet()) {
                    String k = me.getKey();
                    int p = k.indexOf('(');
                    String srgName = srgM.getOrDefault(k, k.substring(0, p));
                    String mojDesc = obfToMojR.mapMethodDesc(k.substring(p));
                    dst.put(srgName + mojDesc, me.getValue());
                    methodRows.add(new MethodRow(moj, srgName, mojDesc, me.getValue()));
                }
            }
            for (Path jar : hierarchyJars) {
                if (jar == null || !Files.exists(jar)) continue;
                try (ZipFile zf = new ZipFile(jar.toFile())) {
                    Enumeration<? extends ZipEntry> en = zf.entries();
                    while (en.hasMoreElements()) {
                        ZipEntry ze = en.nextElement();
                        if (!ze.getName().endsWith(".class") || ze.getName().startsWith("META-INF/versions/")) continue;
                        try (InputStream is = zf.getInputStream(ze)) {
                            ClassReader cr = new ClassReader(is);
                            List<String> ps = mojParents.computeIfAbsent(cr.getClassName(), k -> new ArrayList<>());
                            if (cr.getSuperName() != null && !ps.contains(cr.getSuperName())) ps.add(cr.getSuperName());
                            if (cr.getInterfaces() != null) {
                                for (String itf : cr.getInterfaces()) {
                                    if (!ps.contains(itf)) ps.add(itf);
                                }
                            }
                        }
                    }
                }
            }
        }

        boolean isKnownMojOrInner(String moj) {
            if (mojToInter.containsKey(moj)) return true;
            int idx = moj.lastIndexOf('$');
            while (idx > 0) {
                if (mojToInter.containsKey(moj.substring(0, idx))) return true;
                idx = moj.lastIndexOf('$', idx - 1);
            }
            return false;
        }

        String mapClass(String moj) {
            if (moj == null) return null;
            String d = mojToInter.get(moj);
            if (d != null) return d;
            int idx = moj.lastIndexOf('$');
            while (idx > 0) {
                String m = mojToInter.get(moj.substring(0, idx));
                if (m != null) {
                    String suffix = moj.substring(idx);
                    String cand = m + suffix;
                    if (interToMoj.containsKey(cand)) return m + "$artynisForge" + suffix;
                    return cand;
                }
                idx = moj.lastIndexOf('$', idx - 1);
            }
            return moj;
        }

        String mapMethodName(String mojOwner, String srgName, String mojDesc) {
            if ("<init>".equals(srgName) || "<clinit>".equals(srgName)) return srgName;
            String key = srgName + mojDesc;
            for (Map<String, Map<String, String>> table : List.of(mojSrgMethodToInter, mojSrgMethodToObf)) {
                Deque<String> q = new ArrayDeque<>();
                Set<String> seen = new HashSet<>();
                q.add(mojOwner);
                while (!q.isEmpty()) {
                    String cur = q.poll();
                    if (!seen.add(cur)) continue;
                    Map<String, String> m = table.get(cur);
                    if (m != null && m.containsKey(key)) return m.get(key);
                    List<String> ps = mojParents.get(cur);
                    if (ps != null) q.addAll(ps);
                }
            }
            return srgName;
        }

        String mapFieldName(String mojOwner, String srgName) {
            for (Map<String, Map<String, String>> table : List.of(mojSrgFieldToInter, mojSrgFieldToObf)) {
                Deque<String> q = new ArrayDeque<>();
                Set<String> seen = new HashSet<>();
                q.add(mojOwner);
                while (!q.isEmpty()) {
                    String cur = q.poll();
                    if (!seen.add(cur)) continue;
                    Map<String, String> m = table.get(cur);
                    if (m != null && m.containsKey(srgName)) return m.get(srgName);
                    List<String> ps = mojParents.get(cur);
                    if (ps != null) q.addAll(ps);
                }
            }
            return srgName;
        }

        Remapper createRemapper() {
            return new Remapper() {
                @Override
                public String map(String n) {
                    return mapClass(n);
                }

                @Override
                public String mapMethodName(String o, String n, String d) {
                    return ReferenceMappings.this.mapMethodName(o, n, d);
                }

                @Override
                public String mapFieldName(String o, String n, String d) {
                    return ReferenceMappings.this.mapFieldName(o, n);
                }
            };
        }

        ClassNode remapClassToNode(byte[] srgBytes, Remapper remapper) {
            ClassNode out = new ClassNode();
            new ClassReader(srgBytes).accept(new ClassRemapper(Opcodes.ASM9, out, remapper) {
                @Override
                protected MethodVisitor createMethodRemapper(MethodVisitor mv) {
                    return new MethodRemapper(Opcodes.ASM9, mv, remapper) {
                        @Override
                        public void visitInvokeDynamicInsn(String name, String descriptor, Handle bsm, Object... bsmArgs) {
                            if (bsm != null && "java/lang/invoke/LambdaMetafactory".equals(bsm.getOwner())
                                    && bsmArgs != null && bsmArgs.length >= 1 && bsmArgs[0] instanceof Type samType) {
                                Type retType = Type.getReturnType(descriptor);
                                if (retType.getSort() == Type.OBJECT) {
                                    String samOwner = retType.getInternalName();
                                    String mapped = remapper.mapMethodName(samOwner, name, samType.getDescriptor());
                                    if (mapped.equals(name) && bsmArgs.length >= 3 && bsmArgs[2] instanceof Type instType) {
                                        mapped = remapper.mapMethodName(samOwner, name, instType.getDescriptor());
                                    }
                                    super.visitInvokeDynamicInsn(mapped, descriptor, bsm, bsmArgs);
                                    return;
                                }
                            }
                            super.visitInvokeDynamicInsn(name, descriptor, bsm, bsmArgs);
                        }
                    };
                }
            }, 0);
            return out;
        }
    }
}
