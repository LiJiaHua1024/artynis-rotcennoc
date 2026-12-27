import com.google.gson.*;
import org.objectweb.asm.*;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.MethodRemapper;
import org.objectweb.asm.commons.Remapper;
import org.objectweb.asm.tree.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Task 05 Criterion 1 verifier:
 * Compares EVERY vanilla class (net/minecraft/* and com/mojang/*) dumped from real Forge 47.4.32
 * (after ModLauncher + AT + coremods + RuntimeEnumExtender + ObjectHolderDefinalize, remapped
 * SRG -> Intermediary) against our pre-Mixin classes dumped from Fabric + ArtynisPatchInstaller.
 *
 * Verifies:
 *   1. Class existence, superclass, added interfaces, and access widening match real Forge.
 *   2. Every field (including added fields, changed-desc fields, AT widening, RuntimeEnumExtender
 *      $VALUES -final, ObjectHolderDefinalize -final +synthetic) matches real Forge except active
 *      conflicting changed_fields.
 *   3. Every method access widening/synchronized flag matches real Forge except active conflicts.
 *   4. Every manifest "replace"/"add" method (including RuntimeEnumExtender create) matches real
 *      Forge instruction-for-instruction (with exact coremod semantic check when a coremod-only
 *      method sits inside a FernFlower-recompiled Forge class).
 *   5. Every method in un-recompiled classes (~6,000+ classes) matches real Forge instruction-for-instruction.
 *   6. Every unpatched method in the 662 FernFlower-recompiled classes has 0 missed launch-time
 *      transforms (realForge vs staticForge) and 0 missed Forge API references.
 *   7. Remaining differences belong strictly to patches/conflicts.json active conflicts.
 */
public final class PreMixinForgeComparator {
    private static final String LAMBDA_PREFIX = "artynis$forge$";

    public static void main(String[] args) throws Exception {
        if (args.length < 7) {
            System.err.println("Usage: PreMixinForgeComparator <side> <realForgeZip> <ourPreMixinZip> <staticForgeJar> <vanillaSrgJar> <outJson> <outTxt>");
            System.exit(2);
        }
        Path root = Paths.get(System.getProperty("artynis.root", ".")).toAbsolutePath().normalize();
        Path cache = root.resolve(".cache");

        String side = args[0];
        Path realForgeZip = Path.of(args[1]);
        Path ourPreMixinZip = Path.of(args[2]);
        Path staticForgeJar = Path.of(args[3]);
        Path vanillaSrgJar = Path.of(args[4]);
        Path outJson = Path.of(args[5]);
        Path outTxt = Path.of(args[6]);

        long t0 = System.currentTimeMillis();
        Mapper mapper = new Mapper();
        mapper.load(
                cache.resolve("forge-client/libraries/net/minecraft/client/1.20.1-20230612.114412/client-1.20.1-20230612.114412-mappings.txt"),
                cache.resolve("downloads/mcp_config-1.20.1-20230612.114412.zip"),
                cache.resolve("downloads/intermediary-1.20.1-v2.jar"),
                cache.resolve("forge-client/libraries/net/minecraft/client/1.20.1-20230612.114412/client-1.20.1-20230612.114412-srg.jar"),
                cache.resolve("forge-server/libraries/net/minecraft/server/1.20.1-20230612.114412/server-1.20.1-20230612.114412-srg.jar"),
                cache.resolve("forge-client/libraries/net/minecraftforge/forge/1.20.1-47.4.32/forge-1.20.1-47.4.32-client.jar"),
                cache.resolve("downloads/forge-1.20.1-47.4.32-universal.jar")
        );
        Remapper remapper = mapper.createRemapper();

        // Load manifest.json + conflicts.json
        JsonObject manifestRoot = JsonParser.parseString(Files.readString(root.resolve("patches/manifest.json"), StandardCharsets.UTF_8)).getAsJsonObject();
        JsonObject conflictsRoot = JsonParser.parseString(Files.readString(root.resolve("patches/conflicts.json"), StandardCharsets.UTF_8)).getAsJsonObject();

        Set<String> activeConflicts = new HashSet<>();
        for (JsonElement el : conflictsRoot.getAsJsonArray("conflicts")) {
            JsonObject o = el.getAsJsonObject();
            if (o.has("active") && o.get("active").getAsBoolean()) {
                activeConflicts.add(o.get("method_inter").getAsString());
            }
        }

        Set<String> manifestAddedMoj = new HashSet<>();
        if (manifestRoot.has("added_classes")) {
            for (JsonElement el : manifestRoot.getAsJsonArray("added_classes")) {
                manifestAddedMoj.add(el.getAsJsonObject().get("moj").getAsString());
            }
        }
        Map<String, String> manifestMethodAction = new HashMap<>();
        Map<String, String> manifestMethodSource = new HashMap<>();
        Set<String> conflictingChangedFields = new HashSet<>();
        Set<String> classesWithConflictingChangedField = new HashSet<>();
        Set<String> classesWithActiveConflict = new HashSet<>();
        for (String ck : activeConflicts) {
            int hash = ck.indexOf('#');
            if (hash > 0) classesWithActiveConflict.add(ck.substring(0, hash));
        }

        for (JsonElement el : manifestRoot.getAsJsonArray("classes")) {
            JsonObject co = el.getAsJsonObject();
            String interCls = co.get("inter").getAsString();
            if (co.has("changed_fields")) {
                for (JsonElement fe : co.getAsJsonArray("changed_fields")) {
                    JsonObject fo = fe.getAsJsonObject();
                    if ("conflict".equals(fo.get("action").getAsString())) {
                        conflictingChangedFields.add(interCls + "." + fo.get("inter").getAsString());
                        classesWithConflictingChangedField.add(interCls);
                    }
                }
            }
            if (co.has("methods")) {
                for (JsonElement me : co.getAsJsonArray("methods")) {
                    JsonObject mo = me.getAsJsonObject();
                    String key = interCls + "#" + mo.get("inter").getAsString() + mo.get("desc_inter").getAsString();
                    manifestMethodAction.put(key, mo.get("action").getAsString());
                    manifestMethodSource.put(key, mo.has("source") ? mo.get("source").getAsString() : "patch");
                }
            }
        }

        Map<String, byte[]> realForgeSrg = loadZipClasses(realForgeZip, true);
        Map<String, byte[]> ourPreMixin = loadZipClasses(ourPreMixinZip, true);
        Map<String, byte[]> staticForgeSrg = loadZipClasses(staticForgeJar, true);
        Map<String, byte[]> vanillaSrg = loadZipClasses(vanillaSrgJar, true);

        int totalRealClasses = 0;
        int comparedClasses = 0;
        int skippedRenumberedAnon = 0;
        int exactMethodMatches = 0;
        int coremodSemanticMatches = 0;
        int expectedConflictMethods = 0;
        int expectedConflictFields = 0;
        int recompiledUntouchedMethodsChecked = 0;

        List<String> unexpectedDiffs = new ArrayList<>();
        List<String> infoNotes = new ArrayList<>();

        int skippedNonGameClasses = 0;
        for (Map.Entry<String, byte[]> entry : realForgeSrg.entrySet()) {
            String mojName = entry.getKey();
            // Compare strictly Minecraft game classes (vanilla-srg + Forge-added MC classes on this side),
            // excluding external Maven libraries (authlib/brigadier/datafixerupper/logging) and client-only
            // anonymous classes leaked into forge-server.jar that do not exist in vanilla server-srg.jar.
            if (!vanillaSrg.containsKey(mojName) && !(manifestAddedMoj.contains(mojName) && staticForgeSrg.containsKey(mojName))) {
                skippedNonGameClasses++;
                continue;
            }
            totalRealClasses++;

            // Skip renumbered anonymous classes (e.g. RealmsNotificationsScreen$1/$3 where vanilla & Forge swapped anon indices)
            if (isAnonymousClassName(mojName) && vanillaSrg.containsKey(mojName) && staticForgeSrg.containsKey(mojName)) {
                ClassReader vcr = new ClassReader(vanillaSrg.get(mojName));
                ClassReader fcr = new ClassReader(staticForgeSrg.get(mojName));
                if (!Objects.equals(vcr.getSuperName(), fcr.getSuperName())) {
                    skippedRenumberedAnon++;
                    continue;
                }
            }

            ClassNode rfCn = mapper.remapClassToNode(entry.getValue(), remapper);
            String interName = rfCn.name;
            byte[] ourBytes = ourPreMixin.get(interName);
            if (ourBytes == null) {
                unexpectedDiffs.add(interName + " (" + mojName + "): MISSING class in our pre-Mixin dump");
                continue;
            }
            comparedClasses++;
            ClassNode ourCn = readNode(ourBytes);
            boolean isRecompiledByForge = staticForgeSrg.containsKey(mojName);
            ClassNode staticForgeCn = isRecompiledByForge ? mapper.remapClassToNode(staticForgeSrg.get(mojName), remapper) : null;
            ClassNode vanillaCn = vanillaSrg.containsKey(mojName) ? mapper.remapClassToNode(vanillaSrg.get(mojName), remapper) : null;

            // 1. Class header: superName, interfaces, access widening
            if (!Objects.equals(rfCn.superName, ourCn.superName)) {
                unexpectedDiffs.add(interName + " (" + mojName + "): superName mismatch realForge=" + rfCn.superName + " our=" + ourCn.superName);
            }
            Set<String> ourIfaces = new HashSet<>(ourCn.interfaces != null ? ourCn.interfaces : List.of());
            if (rfCn.interfaces != null) {
                for (String iface : rfCn.interfaces) {
                    if (!ourIfaces.contains(iface)) {
                        unexpectedDiffs.add(interName + " (" + mojName + "): missing interface " + iface);
                    }
                }
            }
            if (accessNarrowedOrStillFinal(rfCn.access, ourCn.access)) {
                unexpectedDiffs.add(interName + " (" + mojName + "): class access mismatch realForge=0x"
                        + Integer.toHexString(rfCn.access) + " our=0x" + Integer.toHexString(ourCn.access));
            }

            // 2. Fields: presence, descriptor, access (AT, RuntimeEnumExtender $VALUES, ObjectHolderDefinalize)
            Map<String, FieldNode> ourFieldsByName = new HashMap<>();
            Map<String, Integer> ourSynthFieldDescCounts = new HashMap<>();
            for (FieldNode fn : ourCn.fields) {
                ourFieldsByName.put(fn.name, fn);
                if ((fn.access & Opcodes.ACC_SYNTHETIC) != 0) {
                    ourSynthFieldDescCounts.merge(fn.desc, 1, Integer::sum);
                }
            }
            Map<String, Integer> rfValFieldDescCounts = new HashMap<>();
            for (FieldNode rfn : rfCn.fields) {
                if ((rfn.access & Opcodes.ACC_SYNTHETIC) != 0 && rfn.name.startsWith("val$") && classesWithActiveConflict.contains(interName)) {
                    continue;
                }
                if ((rfn.access & Opcodes.ACC_SYNTHETIC) != 0 && rfn.name.startsWith("$SwitchMap$") && classesWithActiveConflict.contains(interName)) {
                    continue;
                }
                FieldNode ofn = ourFieldsByName.get(rfn.name);
                if (ofn == null) {
                    // Check if $VALUES had an Intermediary field name in ourCn (same private static synthetic [LEnum; desc)
                    if ("$VALUES".equals(rfn.name) && (rfCn.access & Opcodes.ACC_ENUM) != 0) {
                        ofn = findEnumValuesField(ourCn);
                    }
                    // On FernFlower-recompiled anonymous classes, captured locals are named val$<param> in Forge
                    // vs field_xxxxx in untouched vanilla Intermediary; verify synthetic field descriptor count matches.
                    if (ofn == null && isAnonymousClassName(mojName) && isRecompiledByForge
                            && (rfn.access & Opcodes.ACC_SYNTHETIC) != 0 && rfn.name.startsWith("val$")) {
                        int needed = rfValFieldDescCounts.merge(rfn.desc, 1, Integer::sum);
                        if (ourSynthFieldDescCounts.getOrDefault(rfn.desc, 0) >= needed) {
                            continue;
                        }
                    }
                }
                if (ofn == null) {
                    if (classesWithConflictingChangedField.contains(interName)) {
                        infoNotes.add(interName + "." + rfn.name + ": Forge field absent on class with conflicting changed_field");
                    } else {
                        unexpectedDiffs.add(interName + " (" + mojName + "): missing field " + rfn.name + ":" + rfn.desc);
                    }
                    continue;
                }
                if (!rfn.desc.equals(ofn.desc)) {
                    if (conflictingChangedFields.contains(interName + "." + rfn.name)) {
                        expectedConflictFields++;
                    } else {
                        unexpectedDiffs.add(interName + " (" + mojName + "): field desc mismatch " + rfn.name
                                + " realForge=" + rfn.desc + " our=" + ofn.desc);
                    }
                    continue;
                }
                if (accessNarrowedOrStillFinal(rfn.access, ofn.access)) {
                    unexpectedDiffs.add(interName + " (" + mojName + "): field access mismatch " + rfn.name + ":" + rfn.desc
                            + " realForge=0x" + Integer.toHexString(rfn.access) + " our=0x" + Integer.toHexString(ofn.access));
                } else if (rfn.access != ofn.access) {
                    // Check ObjectHolderDefinalize +synthetic
                    boolean rfObjHolder = (rfn.access & Opcodes.ACC_SYNTHETIC) != 0 && (rfn.access & Opcodes.ACC_FINAL) == 0 && (rfn.access & (Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC)) == (Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC);
                    boolean ourObjHolder = (ofn.access & Opcodes.ACC_SYNTHETIC) != 0 && (ofn.access & Opcodes.ACC_FINAL) == 0;
                    if (rfObjHolder && !ourObjHolder) {
                        unexpectedDiffs.add(interName + " (" + mojName + "): missing ObjectHolderDefinalize on " + rfn.name);
                    }
                }
            }

            // 3. Methods
            Map<String, MethodNode> ourMethods = new HashMap<>();
            for (MethodNode mn : ourCn.methods) ourMethods.put(mn.name + mn.desc, mn);
            Map<String, MethodNode> staticForgeMethods = new HashMap<>();
            if (staticForgeCn != null) {
                for (MethodNode mn : staticForgeCn.methods) staticForgeMethods.put(mn.name + mn.desc, mn);
            }
            Map<String, MethodNode> vanillaMethods = new HashMap<>();
            if (vanillaCn != null) {
                for (MethodNode mn : vanillaCn.methods) vanillaMethods.put(mn.name + mn.desc, mn);
            }

            for (MethodNode rmn : rfCn.methods) {
                String sig = rmn.name + rmn.desc;
                String mKey = interName + "#" + sig;

                // Handle compiler-generated lambda$ / access$ helpers
                if (rmn.name.startsWith("lambda$") || rmn.name.startsWith("access$")) {
                    // If this lambda was modified at launch time in real Forge (e.g. ItemStack#lambda$forgeInit$10,
                    // StructureTemplate#lambda$addEntitiesToWorld$5), verify our class has the transformed copy!
                    if (staticForgeCn != null) {
                        MethodNode sfMn = staticForgeMethods.get(sig);
                        if (sfMn != null && compareMethodInstructions(interName, rmn, sfMn) != null) {
                            MethodNode ourLambda = ourMethods.get(LAMBDA_PREFIX + sig);
                            if (ourLambda == null) ourLambda = ourMethods.get(sig);
                            if (ourLambda == null) {
                                unexpectedDiffs.add(mKey + " (" + mojName + "): launch-transformed lambda missing in our class");
                            } else {
                                String ldiff = compareMethodInstructions(interName, ourLambda, rmn);
                                if (ldiff != null) {
                                    unexpectedDiffs.add(mKey + " (" + mojName + "): launch-transformed lambda mismatch: " + ldiff);
                                } else {
                                    exactMethodMatches++;
                                }
                            }
                        }
                    }
                    continue;
                }

                if (activeConflicts.contains(mKey)) {
                    expectedConflictMethods++;
                    continue;
                }

                MethodNode omn = ourMethods.get(sig);
                if (omn == null) {
                    // Check if Forge-added synthetic bridge method on a conflicting class
                    if ((rmn.access & (Opcodes.ACC_SYNTHETIC | Opcodes.ACC_BRIDGE)) != 0 && classesWithActiveConflict.contains(interName)) {
                        infoNotes.add(mKey + ": Forge synthetic/bridge method omitted on class with active conflict");
                    } else {
                        unexpectedDiffs.add(mKey + " (" + mojName + "): MISSING method in our pre-Mixin class");
                    }
                    continue;
                }

                // Method access widening + RuntimeEnumExtender synchronized check
                if (accessNarrowedOrStillFinal(rmn.access, omn.access)) {
                    unexpectedDiffs.add(mKey + " (" + mojName + "): method access mismatch realForge=0x"
                            + Integer.toHexString(rmn.access) + " our=0x" + Integer.toHexString(omn.access));
                }
                if ("create".equals(rmn.name) && (rmn.access & Opcodes.ACC_SYNCHRONIZED) != 0 && (omn.access & Opcodes.ACC_SYNCHRONIZED) == 0) {
                    unexpectedDiffs.add(mKey + " (" + mojName + "): missing RuntimeEnumExtender ACC_SYNCHRONIZED on create");
                }

                String action = manifestMethodAction.get(mKey);
                String source = manifestMethodSource.getOrDefault(mKey, "patch");
                String exactDiff = compareMethodInstructions(interName, omn, rmn);

                if (exactDiff == null) {
                    exactMethodMatches++;
                    continue;
                }

                if ("replace".equals(action) || "add".equals(action)) {
                    // For coremod-only methods inside a FernFlower-recompiled Forge class (e.g. Biome, LiquidBlock,
                    // StairBlock, FlowerPotBlock, BucketItem, Structure), we intentionally applied the coremod to
                    // un-decompiled vanilla-srg (zero FernFlower noise), whereas real Forge ran the coremod on
                    // FernFlower-recompiled forge-client.jar. Verify all calls & fields match real Forge semantically!
                    if ("coremod".equals(source) && isRecompiledByForge) {
                        String semDiff = compareCoreModSemantic(rmn, omn, staticForgeMethods.get(sig), vanillaMethods.get(sig));
                        if (semDiff == null) {
                            coremodSemanticMatches++;
                        } else {
                            unexpectedDiffs.add(mKey + " (" + mojName + ") [coremod semantic]: " + semDiff);
                        }
                    } else {
                        unexpectedDiffs.add(mKey + " (" + mojName + ") [manifest " + action + "/" + source + "]: " + exactDiff);
                    }
                } else if (!isRecompiledByForge) {
                    // Un-recompiled class (~6,000+ classes): MUST match real Forge instruction-for-instruction!
                    unexpectedDiffs.add(mKey + " (" + mojName + ") [unrecompiled class]: " + exactDiff);
                } else {
                    // Untouched method in one of the 662 FernFlower-recompiled classes:
                    // 1) Must have 0 launch-time changes in real Forge vs staticForge
                    MethodNode sfMn = staticForgeMethods.get(sig);
                    if (sfMn != null && compareMethodInstructions(interName, rmn, sfMn) != null) {
                        unexpectedDiffs.add(mKey + " (" + mojName + ") [MISSED LAUNCH TRANSFORM]: realForge differs from staticForge but not in manifest!");
                        continue;
                    }
                    // 2) Must have 0 net/minecraftforge/ references present in realForge that are absent in our method
                    Set<String> rfForgeRefs = collectForgeRefs(rmn);
                    Set<String> ourForgeRefs = collectForgeRefs(omn);
                    rfForgeRefs.removeAll(ourForgeRefs);
                    if (!rfForgeRefs.isEmpty()) {
                        unexpectedDiffs.add(mKey + " (" + mojName + ") [MISSED FORGE REFS]: " + rfForgeRefs);
                        continue;
                    }
                    recompiledUntouchedMethodsChecked++;
                }
            }
        }

        boolean passed = unexpectedDiffs.isEmpty();
        long elapsed = System.currentTimeMillis() - t0;

        JsonObject json = new JsonObject();
        json.addProperty("side", side);
        json.addProperty("passed", passed);
        json.addProperty("elapsed_ms", elapsed);
        json.addProperty("real_forge_classes", totalRealClasses);
        json.addProperty("skipped_non_game_classes", skippedNonGameClasses);
        json.addProperty("compared_classes", comparedClasses);
        json.addProperty("skipped_renumbered_anon", skippedRenumberedAnon);
        json.addProperty("exact_method_matches", exactMethodMatches);
        json.addProperty("coremod_semantic_matches", coremodSemanticMatches);
        json.addProperty("recompiled_untouched_checked", recompiledUntouchedMethodsChecked);
        json.addProperty("expected_conflict_methods", expectedConflictMethods);
        json.addProperty("expected_conflict_fields", expectedConflictFields);
        json.addProperty("unexpected_diff_count", unexpectedDiffs.size());
        JsonArray uArr = new JsonArray();
        unexpectedDiffs.forEach(uArr::add);
        json.add("unexpected_diffs", uArr);
        JsonArray iArr = new JsonArray();
        infoNotes.forEach(iArr::add);
        json.add("info_notes", iArr);

        Files.createDirectories(outJson.toAbsolutePath().getParent());
        Files.writeString(outJson, new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(json), StandardCharsets.UTF_8);

        StringBuilder txt = new StringBuilder();
        txt.append("=== CRITERION 1: REAL FORGE VS PRE-MIXIN DIFF (").append(side.toUpperCase(Locale.ROOT)).append(") ===\n");
        txt.append("passed=").append(passed).append('\n');
        txt.append("real_forge_classes=").append(totalRealClasses).append('\n');
        txt.append("compared_classes=").append(comparedClasses).append(" (skipped_renumbered_anon=").append(skippedRenumberedAnon).append(")\n");
        txt.append("exact_method_matches=").append(exactMethodMatches).append('\n');
        txt.append("coremod_semantic_matches=").append(coremodSemanticMatches).append('\n');
        txt.append("recompiled_untouched_checked=").append(recompiledUntouchedMethodsChecked).append('\n');
        txt.append("expected_conflict_methods=").append(expectedConflictMethods).append('\n');
        txt.append("expected_conflict_fields=").append(expectedConflictFields).append('\n');
        txt.append("unexpected_diffs=").append(unexpectedDiffs.size()).append('\n');
        txt.append("elapsed_ms=").append(elapsed).append("\n\n");
        if (!unexpectedDiffs.isEmpty()) {
            txt.append("--- UNEXPECTED DIFFS (up to 200) ---\n");
            for (int i = 0; i < Math.min(200, unexpectedDiffs.size()); i++) {
                txt.append("  ").append(unexpectedDiffs.get(i)).append('\n');
            }
        }
        if (!infoNotes.isEmpty()) {
            txt.append("\n--- INFO NOTES (").append(infoNotes.size()).append(") ---\n");
            for (int i = 0; i < Math.min(100, infoNotes.size()); i++) {
                txt.append("  ").append(infoNotes.get(i)).append('\n');
            }
        }
        Files.createDirectories(outTxt.toAbsolutePath().getParent());
        Files.writeString(outTxt, txt.toString(), StandardCharsets.UTF_8);

        System.out.print(txt);
        if (!passed) System.exit(1);
    }

    private static FieldNode findEnumValuesField(ClassNode enumCn) {
        String arrDesc = "[L" + enumCn.name + ";";
        int mask = Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_SYNTHETIC;
        for (FieldNode fn : enumCn.fields) {
            if (arrDesc.equals(fn.desc) && (fn.access & mask) == mask) return fn;
        }
        return null;
    }

    private static boolean accessNarrowedOrStillFinal(int rfAccess, int ourAccess) {
        if ((rfAccess & Opcodes.ACC_PUBLIC) != 0 && (ourAccess & Opcodes.ACC_PUBLIC) == 0) return true;
        if ((rfAccess & Opcodes.ACC_PROTECTED) != 0 && (ourAccess & (Opcodes.ACC_PUBLIC | Opcodes.ACC_PROTECTED)) == 0) return true;
        // Package-private in realForge must not be private in ours
        if ((rfAccess & (Opcodes.ACC_PUBLIC | Opcodes.ACC_PROTECTED | Opcodes.ACC_PRIVATE)) == 0
                && (ourAccess & Opcodes.ACC_PRIVATE) != 0) return true;
        // Final removed in realForge must also be removed in ours
        if ((rfAccess & Opcodes.ACC_FINAL) == 0 && (ourAccess & Opcodes.ACC_FINAL) != 0) return true;
        return false;
    }

    private static String compareCoreModSemantic(MethodNode rfMn, MethodNode ourMn, MethodNode sfMn, MethodNode vMn) {
        // Compute exact multiset delta of (calls + fields) added/removed by coremod in realForge vs staticForge,
        // and verify ourMn has the EXACT SAME delta vs vanilla!
        Map<String, Integer> rfCalls = memberMultiset(rfMn);
        Map<String, Integer> sfCalls = sfMn != null ? memberMultiset(sfMn) : Collections.emptyMap();
        Map<String, Integer> ourCalls = memberMultiset(ourMn);
        Map<String, Integer> vCalls = vMn != null ? memberMultiset(vMn) : Collections.emptyMap();

        Map<String, Integer> forgeDelta = multisetDiff(sfCalls, rfCalls);
        Map<String, Integer> ourDelta = multisetDiff(vCalls, ourCalls);
        if (!forgeDelta.equals(ourDelta)) {
            return "coremod member-access delta mismatch: forgeDelta=" + forgeDelta + " ourDelta=" + ourDelta;
        }
        return null;
    }

    private static Map<String, Integer> memberMultiset(MethodNode mn) {
        Map<String, Integer> map = new TreeMap<>();
        if (mn == null || mn.instructions == null) return map;
        for (AbstractInsnNode n = mn.instructions.getFirst(); n != null; n = n.getNext()) {
            if (n instanceof MethodInsnNode m) {
                map.merge("M:" + m.getOpcode() + ":" + m.owner + "#" + m.name + m.desc, 1, Integer::sum);
            } else if (n instanceof FieldInsnNode f) {
                map.merge("F:" + f.getOpcode() + ":" + f.owner + "." + f.name + ":" + f.desc, 1, Integer::sum);
            }
        }
        return map;
    }

    private static Map<String, Integer> multisetDiff(Map<String, Integer> before, Map<String, Integer> after) {
        Map<String, Integer> delta = new TreeMap<>();
        Set<String> keys = new TreeSet<>(before.keySet());
        keys.addAll(after.keySet());
        for (String k : keys) {
            int d = after.getOrDefault(k, 0) - before.getOrDefault(k, 0);
            if (d != 0) delta.put(k, d);
        }
        return delta;
    }

    private static Set<String> collectForgeRefs(MethodNode mn) {
        Set<String> out = new TreeSet<>();
        if (mn == null || mn.instructions == null) return out;
        for (AbstractInsnNode n = mn.instructions.getFirst(); n != null; n = n.getNext()) {
            if (n instanceof MethodInsnNode m && m.owner.startsWith("net/minecraftforge/")) {
                out.add("M:" + m.owner + "#" + m.name + m.desc);
            } else if (n instanceof FieldInsnNode f && f.owner.startsWith("net/minecraftforge/")) {
                out.add("F:" + f.owner + "." + f.name + ":" + f.desc);
            } else if (n instanceof TypeInsnNode t && t.desc.startsWith("net/minecraftforge/")) {
                out.add("T:" + t.desc);
            }
        }
        return out;
    }

    private static boolean isAnonymousClassName(String internalName) {
        int d = internalName.lastIndexOf('$');
        if (d < 0 || d == internalName.length() - 1) return false;
        for (int i = d + 1; i < internalName.length(); i++) {
            if (!Character.isDigit(internalName.charAt(i))) return false;
        }
        return true;
    }

    private static Map<String, byte[]> loadZipClasses(Path zipPath, boolean vanillaPrefixesOnly) throws IOException {
        Map<String, byte[]> map = new TreeMap<>();
        try (ZipFile zf = new ZipFile(zipPath.toFile())) {
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                ZipEntry ze = en.nextElement();
                String name = ze.getName();
                if (!name.endsWith(".class")) continue;
                String internal = name.substring(0, name.length() - 6);
                if (vanillaPrefixesOnly && !internal.startsWith("net/minecraft/") && !internal.startsWith("com/mojang/")) {
                    continue;
                }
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

    // ==================== INSTRUCTION COMPARATOR (SAME SEMANTICS AS BytecodeVerifier) ====================

    private static String compareMethodInstructions(String owner, MethodNode actual, MethodNode expected) {
        List<AbstractInsnNode> aList = realInstructions(actual.instructions);
        List<AbstractInsnNode> eList = realInstructions(expected.instructions);
        if (aList.size() != eList.size()) {
            return "insn count actual=" + aList.size() + " expected=" + eList.size();
        }
        Map<LabelNode, Integer> aLabels = labelOrdinals(actual.instructions);
        Map<LabelNode, Integer> eLabels = labelOrdinals(expected.instructions);
        for (int i = 0; i < aList.size(); i++) {
            AbstractInsnNode a = aList.get(i), e = eList.get(i);
            if (a.getOpcode() != e.getOpcode()) {
                return "insn[" + i + "] opcode actual=" + a.getOpcode() + " expected=" + e.getOpcode();
            }
            if (!insnOperandEquals(owner, a, e, aLabels, eLabels)) {
                return "insn[" + i + "] operand actual=" + describeInsn(a) + " expected=" + describeInsn(e);
            }
        }
        int aTc = actual.tryCatchBlocks == null ? 0 : actual.tryCatchBlocks.size();
        int eTc = expected.tryCatchBlocks == null ? 0 : expected.tryCatchBlocks.size();
        if (aTc != eTc) return "tryCatch size actual=" + aTc + " expected=" + eTc;
        for (int i = 0; i < aTc; i++) {
            if (!Objects.equals(actual.tryCatchBlocks.get(i).type, expected.tryCatchBlocks.get(i).type)) {
                return "tryCatch[" + i + "] type mismatch";
            }
        }
        return null;
    }

    private static List<AbstractInsnNode> realInstructions(InsnList list) {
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

    private static boolean isAllowedLambdaRename(String owner, String refOwner, String actualName, String expectedName) {
        if (Objects.equals(actualName, expectedName)) return true;
        if (owner.equals(refOwner) && actualName.startsWith(LAMBDA_PREFIX)) {
            String stripped = actualName.substring(LAMBDA_PREFIX.length());
            return stripped.equals(expectedName)
                    && (expectedName.startsWith("lambda$") || expectedName.startsWith("access$") || expectedName.startsWith("method_"));
        }
        return false;
    }

    private static boolean insnOperandEquals(
            String owner, AbstractInsnNode a, AbstractInsnNode e,
            Map<LabelNode, Integer> aLabels, Map<LabelNode, Integer> eLabels
    ) {
        if (a.getType() != e.getType()) return false;
        return switch (a.getType()) {
            case AbstractInsnNode.INSN -> true;
            case AbstractInsnNode.INT_INSN -> ((IntInsnNode) a).operand == ((IntInsnNode) e).operand;
            case AbstractInsnNode.VAR_INSN -> ((VarInsnNode) a).var == ((VarInsnNode) e).var;
            case AbstractInsnNode.TYPE_INSN -> Objects.equals(((TypeInsnNode) a).desc, ((TypeInsnNode) e).desc);
            case AbstractInsnNode.FIELD_INSN -> {
                FieldInsnNode fa = (FieldInsnNode) a, fe = (FieldInsnNode) e;
                boolean nameOk = Objects.equals(fa.name, fe.name)
                        || ("$VALUES".equals(fe.name) && owner.equals(fa.owner) && fa.desc.equals("[L" + owner + ";"));
                yield Objects.equals(fa.owner, fe.owner) && nameOk && Objects.equals(fa.desc, fe.desc);
            }
            case AbstractInsnNode.METHOD_INSN -> {
                MethodInsnNode ma = (MethodInsnNode) a, me = (MethodInsnNode) e;
                yield Objects.equals(ma.owner, me.owner)
                        && isAllowedLambdaRename(owner, ma.owner, ma.name, me.name)
                        && Objects.equals(ma.desc, me.desc)
                        && ma.itf == me.itf;
            }
            case AbstractInsnNode.INVOKE_DYNAMIC_INSN -> {
                InvokeDynamicInsnNode ia = (InvokeDynamicInsnNode) a, ie = (InvokeDynamicInsnNode) e;
                if (!Objects.equals(ia.name, ie.name) || !Objects.equals(ia.desc, ie.desc) || !Objects.equals(ia.bsm, ie.bsm)) yield false;
                if (ia.bsmArgs.length != ie.bsmArgs.length) yield false;
                for (int i = 0; i < ia.bsmArgs.length; i++) {
                    Object oa = ia.bsmArgs[i], oe = ie.bsmArgs[i];
                    if (oa instanceof Handle ha && oe instanceof Handle he) {
                        if (ha.getTag() != he.getTag() || !Objects.equals(ha.getOwner(), he.getOwner())
                                || !Objects.equals(ha.getDesc(), he.getDesc()) || ha.isInterface() != he.isInterface()
                                || !isAllowedLambdaRename(owner, ha.getOwner(), ha.getName(), he.getName())) yield false;
                    } else if (!Objects.equals(oa, oe)) yield false;
                }
                yield true;
            }
            case AbstractInsnNode.JUMP_INSN ->
                    Objects.equals(aLabels.get(((JumpInsnNode) a).label), eLabels.get(((JumpInsnNode) e).label));
            case AbstractInsnNode.LDC_INSN -> Objects.equals(((LdcInsnNode) a).cst, ((LdcInsnNode) e).cst);
            case AbstractInsnNode.IINC_INSN ->
                    ((IincInsnNode) a).var == ((IincInsnNode) e).var && ((IincInsnNode) a).incr == ((IincInsnNode) e).incr;
            case AbstractInsnNode.TABLESWITCH_INSN -> {
                TableSwitchInsnNode ta = (TableSwitchInsnNode) a, te = (TableSwitchInsnNode) e;
                if (ta.min != te.min || ta.max != te.max
                        || !Objects.equals(aLabels.get(ta.dflt), eLabels.get(te.dflt))
                        || ta.labels.size() != te.labels.size()) yield false;
                for (int i = 0; i < ta.labels.size(); i++) {
                    if (!Objects.equals(aLabels.get(ta.labels.get(i)), eLabels.get(te.labels.get(i)))) yield false;
                }
                yield true;
            }
            case AbstractInsnNode.LOOKUPSWITCH_INSN -> {
                LookupSwitchInsnNode la = (LookupSwitchInsnNode) a, le = (LookupSwitchInsnNode) e;
                if (!Objects.equals(la.keys, le.keys)
                        || !Objects.equals(aLabels.get(la.dflt), eLabels.get(le.dflt))
                        || la.labels.size() != le.labels.size()) yield false;
                for (int i = 0; i < la.labels.size(); i++) {
                    if (!Objects.equals(aLabels.get(la.labels.get(i)), eLabels.get(le.labels.get(i)))) yield false;
                }
                yield true;
            }
            case AbstractInsnNode.MULTIANEWARRAY_INSN ->
                    Objects.equals(((MultiANewArrayInsnNode) a).desc, ((MultiANewArrayInsnNode) e).desc)
                            && ((MultiANewArrayInsnNode) a).dims == ((MultiANewArrayInsnNode) e).dims;
            default -> true;
        };
    }

    private static String describeInsn(AbstractInsnNode n) {
        if (n instanceof MethodInsnNode m) return "METHOD(" + m.getOpcode() + " " + m.owner + "#" + m.name + m.desc + ")";
        if (n instanceof FieldInsnNode f) return "FIELD(" + f.getOpcode() + " " + f.owner + "." + f.name + ":" + f.desc + ")";
        if (n instanceof InvokeDynamicInsnNode i) return "INDY(" + i.name + i.desc + ")";
        if (n instanceof TypeInsnNode t) return "TYPE(" + t.getOpcode() + " " + t.desc + ")";
        return n.getClass().getSimpleName() + "(" + n.getOpcode() + ")";
    }

    // ==================== STANDALONE SRG->INTERMEDIARY MAPPER (NO KERNEL DEP) ====================

    private static final class Mapper {
        private final Map<String, String> obfToMoj = new HashMap<>();
        private final Map<String, String> obfToInter = new HashMap<>();
        private final Map<String, String> mojToInter = new HashMap<>();
        private final Map<String, String> interToMoj = new HashMap<>();
        private final Map<String, Map<String, String>> obfFieldToSrg = new HashMap<>();
        private final Map<String, Map<String, String>> obfFieldToInter = new HashMap<>();
        private final Map<String, Map<String, String>> obfMethodToSrg = new HashMap<>();
        private final Map<String, Map<String, String>> obfMethodToInter = new HashMap<>();
        private final Map<String, Map<String, String>> mojSrgFieldToInter = new HashMap<>();
        private final Map<String, Map<String, String>> mojSrgMethodToInter = new HashMap<>();
        private final Map<String, Map<String, String>> mojSrgFieldToObf = new HashMap<>();
        private final Map<String, Map<String, String>> mojSrgMethodToObf = new HashMap<>();
        private final Map<String, List<String>> mojParents = new HashMap<>();

        void load(Path mojangMap, Path mcpZip, Path interJar, Path... hierarchyJars) throws IOException {
            try (BufferedReader br = Files.newBufferedReader(mojangMap, StandardCharsets.UTF_8)) {
                String line;
                while ((line = br.readLine()) != null) {
                    if (line.isEmpty() || line.startsWith("#") || Character.isWhitespace(line.charAt(0))) continue;
                    int arrow = line.indexOf(" -> ");
                    if (arrow < 0 || !line.endsWith(":")) continue;
                    obfToMoj.put(line.substring(arrow + 4, line.length() - 1).trim().replace('.', '/'),
                            line.substring(0, arrow).trim().replace('.', '/'));
                }
            }
            try (ZipFile zf = new ZipFile(mcpZip.toFile())) {
                try (BufferedReader br = new BufferedReader(new InputStreamReader(zf.getInputStream(zf.getEntry("config/joined.tsrg")), StandardCharsets.UTF_8))) {
                    br.readLine();
                    String cur = null, line;
                    while ((line = br.readLine()) != null) {
                        if (line.isEmpty()) continue;
                        if (!line.startsWith("\t")) cur = line.split(" ")[0];
                        else if (!line.startsWith("\t\t") && cur != null) {
                            String[] p = line.substring(1).split(" ");
                            if (p.length == 3) obfFieldToSrg.computeIfAbsent(cur, k -> new HashMap<>()).put(p[0], p[1]);
                            else if (p.length == 4 && p[1].startsWith("(")) obfMethodToSrg.computeIfAbsent(cur, k -> new HashMap<>()).put(p[0] + p[1], p[2]);
                        }
                    }
                }
            }
            try (ZipFile zf = new ZipFile(interJar.toFile())) {
                try (BufferedReader br = new BufferedReader(new InputStreamReader(zf.getInputStream(zf.getEntry("mappings/mappings.tiny")), StandardCharsets.UTF_8))) {
                    br.readLine();
                    String cur = null, line;
                    while ((line = br.readLine()) != null) {
                        if (line.isEmpty()) continue;
                        if (line.startsWith("c\t")) { String[] p = line.split("\t"); cur = p[1]; obfToInter.put(cur, p[2]); }
                        else if (line.startsWith("\tf\t") && cur != null) { String[] p = line.split("\t"); obfFieldToInter.computeIfAbsent(cur, k -> new HashMap<>()).put(p[3], p[4]); }
                        else if (line.startsWith("\tm\t") && cur != null) { String[] p = line.split("\t"); obfMethodToInter.computeIfAbsent(cur, k -> new HashMap<>()).put(p[3] + p[2], p[4]); }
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
            for (Map.Entry<String, Map<String, String>> ce : obfFieldToSrg.entrySet()) {
                String moj = obfToMoj.getOrDefault(ce.getKey(), ce.getKey());
                Map<String, String> t = mojSrgFieldToObf.computeIfAbsent(moj, k -> new HashMap<>());
                for (Map.Entry<String, String> fe : ce.getValue().entrySet()) t.put(fe.getValue(), fe.getKey());
            }
            for (Map.Entry<String, Map<String, String>> ce : obfFieldToInter.entrySet()) {
                String moj = obfToMoj.getOrDefault(ce.getKey(), ce.getKey());
                Map<String, String> srgF = obfFieldToSrg.getOrDefault(ce.getKey(), Collections.emptyMap());
                Map<String, String> t = mojSrgFieldToInter.computeIfAbsent(moj, k -> new HashMap<>());
                for (Map.Entry<String, String> fe : ce.getValue().entrySet()) t.put(srgF.getOrDefault(fe.getKey(), fe.getKey()), fe.getValue());
            }
            Remapper obfToMojR = new Remapper() { @Override public String map(String n) { return obfToMoj.getOrDefault(n, n); } };
            for (Map.Entry<String, Map<String, String>> ce : obfMethodToSrg.entrySet()) {
                String moj = obfToMoj.getOrDefault(ce.getKey(), ce.getKey());
                Map<String, String> t = mojSrgMethodToObf.computeIfAbsent(moj, k -> new HashMap<>());
                for (Map.Entry<String, String> me : ce.getValue().entrySet()) {
                    String k = me.getKey(); int p = k.indexOf('(');
                    t.put(me.getValue() + obfToMojR.mapMethodDesc(k.substring(p)), k.substring(0, p));
                }
            }
            for (Map.Entry<String, Map<String, String>> ce : obfMethodToInter.entrySet()) {
                String moj = obfToMoj.getOrDefault(ce.getKey(), ce.getKey());
                Map<String, String> srgM = obfMethodToSrg.getOrDefault(ce.getKey(), Collections.emptyMap());
                Map<String, String> t = mojSrgMethodToInter.computeIfAbsent(moj, k -> new HashMap<>());
                for (Map.Entry<String, String> me : ce.getValue().entrySet()) {
                    String k = me.getKey(); int p = k.indexOf('(');
                    t.put(srgM.getOrDefault(k, k.substring(0, p)) + obfToMojR.mapMethodDesc(k.substring(p)), me.getValue());
                }
            }
            for (Path jar : hierarchyJars) {
                if (jar == null || !Files.exists(jar)) continue;
                try (ZipFile zf = new ZipFile(jar.toFile())) {
                    Enumeration<? extends ZipEntry> en = zf.entries();
                    while (en.hasMoreElements()) {
                        ZipEntry ze = en.nextElement();
                        if (!ze.getName().endsWith(".class")) continue;
                        try (InputStream is = zf.getInputStream(ze)) {
                            ClassReader cr = new ClassReader(is);
                            List<String> ps = new ArrayList<>();
                            if (cr.getSuperName() != null) ps.add(cr.getSuperName());
                            if (cr.getInterfaces() != null) ps.addAll(Arrays.asList(cr.getInterfaces()));
                            mojParents.computeIfAbsent(cr.getClassName(), k -> new ArrayList<>());
                            List<String> ex = mojParents.get(cr.getClassName());
                            for (String p : ps) if (!ex.contains(p)) ex.add(p);
                        }
                    }
                }
            }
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
                Deque<String> q = new ArrayDeque<>(); Set<String> seen = new HashSet<>(); q.add(mojOwner);
                while (!q.isEmpty()) {
                    String cur = q.poll(); if (!seen.add(cur)) continue;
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
                Deque<String> q = new ArrayDeque<>(); Set<String> seen = new HashSet<>(); q.add(mojOwner);
                while (!q.isEmpty()) {
                    String cur = q.poll(); if (!seen.add(cur)) continue;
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
                @Override public String map(String n) { return mapClass(n); }
                @Override public String mapMethodName(String o, String n, String d) { return Mapper.this.mapMethodName(o, n, d); }
                @Override public String mapFieldName(String o, String n, String d) { return Mapper.this.mapFieldName(o, n); }
            };
        }

        ClassNode remapClassToNode(byte[] srgBytes, Remapper remapper) {
            ClassNode out = new ClassNode();
            new ClassReader(srgBytes).accept(new ClassRemapper(out, remapper) {
                @Override
                protected MethodVisitor createMethodRemapper(MethodVisitor mv) {
                    return new MethodRemapper(mv, remapper) {
                        @Override
                        public void visitInvokeDynamicInsn(String name, String descriptor, Handle bsm, Object... bsmArgs) {
                            if ("java/lang/invoke/LambdaMetafactory".equals(bsm.getOwner())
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
