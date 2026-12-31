package io.github.lijiahua1024.rotcennoc.kernel.patch;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraftforge.coremod.CoreMod;
import net.minecraftforge.coremod.CoreModTracker;
import net.minecraftforge.coremod.api.ASMAPI;
import net.minecraftforge.forgespi.coremod.ICoreModFile;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.MethodNode;
import org.openjdk.nashorn.api.scripting.JSObject;
import org.openjdk.nashorn.api.scripting.NashornScriptEngineFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.script.Bindings;
import javax.script.ScriptEngine;
import java.io.*;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Dynamically loads and executes Forge's JS coremods directly from forge-universal.jar::META-INF/coremods.json
 * using Nashorn and Forge's own CoreMod + ASMAPI classes (without instantiating ModLauncher or CoreModEngine),
 * ensuring zero hardcoded coremod targets or transformation rules (D17).
 */
public final class ForgeCoreModRunner implements Closeable {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis-coremods");

    public record LoadedTransformer(
            String coreModId,
            String scriptPath,
            String transformerName,
            String targetType,
            Set<String> targetMojClasses,
            String targetMethodName,
            String targetMethodDesc,
            String targetFieldName,
            CoreMod ownerCoreMod,
            JSObject transformerFn
    ) {}

    public record LoadedCoreModFile(String id, String scriptPath, List<LoadedTransformer> transformers) {}

    public record CoreModSource(String modId, Path jarPath) {}

    private final List<ZipFile> openZips = new ArrayList<>();
    private final List<LoadedCoreModFile> coreModFiles = new ArrayList<>();
    private final Map<String, List<LoadedTransformer>> transformersByMojClass = new LinkedHashMap<>();

    public ForgeCoreModRunner(Path forgeUniversalJar) throws IOException {
        this(List.of(new CoreModSource("forge", forgeUniversalJar)));
    }

    @SuppressWarnings("unchecked")
    public ForgeCoreModRunner(List<CoreModSource> sources) throws IOException {
        try {
            Constructor<CoreMod> ctor = CoreMod.class.getDeclaredConstructor(ICoreModFile.class, ScriptEngine.class);
            ctor.setAccessible(true);
            Method initMethod = CoreMod.class.getDeclaredMethod("initialize");
            initMethod.setAccessible(true);
            Field jsField = CoreMod.class.getDeclaredField("javaScript");
            jsField.setAccessible(true);

            NashornScriptEngineFactory factory = new NashornScriptEngineFactory();
            ClassLoader appLoader = ForgeCoreModRunner.class.getClassLoader();

            for (CoreModSource src : sources) {
                ZipFile zf = new ZipFile(src.jarPath().toFile());
                openZips.add(zf);
                ZipEntry indexEntry = zf.getEntry("META-INF/coremods.json");
                if (indexEntry == null) {
                    if ("forge".equals(src.modId())) {
                        throw new IOException("Missing META-INF/coremods.json in " + src.jarPath());
                    }
                    continue;
                }
                String indexText;
                try (InputStream is = zf.getInputStream(indexEntry)) {
                    indexText = new String(is.readAllBytes(), StandardCharsets.UTF_8);
                }
                JsonObject indexObj = JsonParser.parseString(indexText).getAsJsonObject();

                for (Map.Entry<String, JsonElement> entry : indexObj.entrySet()) {
                    String cmId = src.modId() + ":" + entry.getKey();
                    String scriptPath = entry.getValue().getAsString();
                    ScriptEngine engine = factory.getScriptEngine(new String[]{"--language=es6"}, appLoader);
                    ICoreModFile cmFile = new ZipCoreModFile(zf, scriptPath, src.modId());

                    CoreMod coreMod = ctor.newInstance(cmFile, engine);
                    initMethod.invoke(coreMod);
                    if (coreMod.hasError()) {
                        throw new IllegalStateException("Failed to initialize coremod " + cmId + " (" + scriptPath + ")", coreMod.getError());
                    }

                    Map<String, ? extends Bindings> jsMap = (Map<String, ? extends Bindings>) jsField.get(coreMod);
                    List<LoadedTransformer> loadedForFile = new ArrayList<>();
                    if (jsMap != null) {
                        for (Map.Entry<String, ? extends Bindings> te : jsMap.entrySet()) {
                            String tName = te.getKey();
                            Bindings tBindings = te.getValue();
                            Map<?, ?> targetMap = (Map<?, ?>) tBindings.get("target");
                            Object fnObj = tBindings.get("transformer");
                            if (!(fnObj instanceof JSObject fn)) {
                                throw new IllegalStateException("Coremod " + cmId + ":" + tName + " transformer is not a JSObject");
                            }
                            String targetType = String.valueOf(targetMap.get("type"));
                            Set<String> mojClasses = new LinkedHashSet<>();
                            String mName = null;
                            String mDesc = null;
                            String fName = null;

                            if ("CLASS".equals(targetType)) {
                                if (targetMap.containsKey("names")) {
                                    JSObject namesFn = (JSObject) targetMap.get("names");
                                    Object res = namesFn.call(null, targetMap);
                                    if (res instanceof Map<?, ?> resMap) {
                                        for (Object v : resMap.values()) {
                                            mojClasses.add(String.valueOf(v).replace('.', '/'));
                                        }
                                    } else if (res instanceof Collection<?> col) {
                                        for (Object v : col) {
                                            mojClasses.add(String.valueOf(v).replace('.', '/'));
                                        }
                                    }
                                } else if (targetMap.containsKey("name")) {
                                    mojClasses.add(String.valueOf(targetMap.get("name")).replace('.', '/'));
                                }
                            } else if ("METHOD".equals(targetType)) {
                                mojClasses.add(String.valueOf(targetMap.get("class")).replace('.', '/'));
                                mName = ASMAPI.mapMethod(String.valueOf(targetMap.get("methodName")));
                                mDesc = String.valueOf(targetMap.get("methodDesc"));
                            } else if ("FIELD".equals(targetType)) {
                                mojClasses.add(String.valueOf(targetMap.get("class")).replace('.', '/'));
                                fName = ASMAPI.mapField(String.valueOf(targetMap.get("fieldName")));
                            } else {
                                throw new IllegalStateException("Unsupported coremod target type: " + targetType);
                            }

                            LoadedTransformer lt = new LoadedTransformer(
                                    cmId, scriptPath, tName, targetType,
                                    Collections.unmodifiableSet(mojClasses),
                                    mName, mDesc, fName, coreMod, fn
                            );
                            loadedForFile.add(lt);
                            for (String cls : mojClasses) {
                                transformersByMojClass.computeIfAbsent(cls, k -> new ArrayList<>()).add(lt);
                            }
                        }
                    }
                    coreModFiles.add(new LoadedCoreModFile(cmId, scriptPath, Collections.unmodifiableList(loadedForFile)));
                }
            }
            LOGGER.info("Loaded {} coremod script(s) from {} source(s) targeting {} unique SRG classes",
                    coreModFiles.size(), sources.size(), transformersByMojClass.size());
        } catch (ReflectiveOperationException e) {
            close();
            throw new IllegalStateException("Failed to initialize ForgeCoreModRunner via Forge CoreMod API", e);
        } catch (IOException | RuntimeException e) {
            close();
            throw e;
        }
    }

    public List<LoadedCoreModFile> coreModFiles() {
        return Collections.unmodifiableList(coreModFiles);
    }

    public Set<String> targetMojClasses() {
        return Collections.unmodifiableSet(transformersByMojClass.keySet());
    }

    public List<LoadedTransformer> transformersForClass(String mojInternalName) {
        return transformersByMojClass.getOrDefault(mojInternalName, List.of());
    }

    /**
     * Runs all matching Forge JS coremods against the given SRG ClassNode in-place.
     * Returns the list of transformers that ran on this class.
     */
    public List<LoadedTransformer> transformSrgClass(ClassNode srgClassNode) {
        return transformSrgClass(srgClassNode, Collections.emptySet());
    }

    /**
     * Runs matching Forge JS coremods against the given SRG ClassNode in-place, optionally skipping
     * external (non-Forge) METHOD transformers whose target SRG method signature is in
     * {@code skipExternalMethodSigs} (used on unpatched vanilla bytecode when Forge's manifest
     * already supplies that method from the real Forge ClassNode).
     */
    public List<LoadedTransformer> transformSrgClass(ClassNode srgClassNode, Set<String> skipExternalMethodSigs) {
        List<LoadedTransformer> list = transformersByMojClass.get(srgClassNode.name);
        if (list == null || list.isEmpty()) return List.of();
        List<LoadedTransformer> ran = new ArrayList<>();
        for (LoadedTransformer lt : list) {
            boolean isExternal = !lt.coreModId().startsWith("forge:");
            if (isExternal && "METHOD".equals(lt.targetType())
                    && skipExternalMethodSigs != null
                    && skipExternalMethodSigs.contains(lt.targetMethodName() + lt.targetMethodDesc())) {
                continue;
            }
            CoreModTracker.setCoreMod(lt.ownerCoreMod());
            try {
                if ("CLASS".equals(lt.targetType())) {
                    Object res = lt.transformerFn().call(null, srgClassNode);
                    ClassNode updated = Objects.requireNonNull((ClassNode) res,
                            () -> "Coremod " + lt.coreModId() + ":" + lt.transformerName() + " returned null ClassNode");
                    if (updated != srgClassNode) {
                        copyClassNodeState(updated, srgClassNode);
                    }
                    ran.add(lt);
                } else if ("METHOD".equals(lt.targetType())) {
                    for (int i = 0; i < srgClassNode.methods.size(); i++) {
                        MethodNode mn = srgClassNode.methods.get(i);
                        if (mn.name.equals(lt.targetMethodName()) && mn.desc.equals(lt.targetMethodDesc())) {
                            Object res = lt.transformerFn().call(null, mn);
                            MethodNode updated = Objects.requireNonNull((MethodNode) res,
                                    () -> "Coremod " + lt.coreModId() + ":" + lt.transformerName() + " returned null MethodNode");
                            if (updated != mn) {
                                srgClassNode.methods.set(i, updated);
                            }
                            ran.add(lt);
                        }
                    }
                } else if ("FIELD".equals(lt.targetType())) {
                    for (int i = 0; i < srgClassNode.fields.size(); i++) {
                        FieldNode fn = srgClassNode.fields.get(i);
                        if (fn.name.equals(lt.targetFieldName())) {
                            Object res = lt.transformerFn().call(null, fn);
                            FieldNode updated = Objects.requireNonNull((FieldNode) res,
                                    () -> "Coremod " + lt.coreModId() + ":" + lt.transformerName() + " returned null FieldNode");
                            if (updated != fn) {
                                srgClassNode.fields.set(i, updated);
                            }
                            ran.add(lt);
                        }
                    }
                }
            } catch (Exception e) {
                LOGGER.error("Error occurred applying transform of coremod {} ({}) function {}",
                        lt.coreModId(), lt.scriptPath(), lt.transformerName(), e);
            } finally {
                CoreModTracker.clearCoreMod();
            }
        }
        return ran;
    }

    private static void copyClassNodeState(ClassNode src, ClassNode dst) {
        dst.version = src.version;
        dst.access = src.access;
        dst.name = src.name;
        dst.signature = src.signature;
        dst.superName = src.superName;
        dst.interfaces = src.interfaces;
        dst.sourceFile = src.sourceFile;
        dst.sourceDebug = src.sourceDebug;
        dst.module = src.module;
        dst.outerClass = src.outerClass;
        dst.outerMethod = src.outerMethod;
        dst.outerMethodDesc = src.outerMethodDesc;
        dst.visibleAnnotations = src.visibleAnnotations;
        dst.invisibleAnnotations = src.invisibleAnnotations;
        dst.visibleTypeAnnotations = src.visibleTypeAnnotations;
        dst.invisibleTypeAnnotations = src.invisibleTypeAnnotations;
        dst.attrs = src.attrs;
        dst.innerClasses = src.innerClasses;
        dst.nestHostClass = src.nestHostClass;
        dst.nestMembers = src.nestMembers;
        dst.permittedSubclasses = src.permittedSubclasses;
        dst.recordComponents = src.recordComponents;
        dst.fields = src.fields;
        dst.methods = src.methods;
    }

    @Override
    public void close() throws IOException {
        IOException firstErr = null;
        for (ZipFile zf : openZips) {
            try {
                zf.close();
            } catch (IOException e) {
                if (firstErr == null) firstErr = e;
            }
        }
        openZips.clear();
        if (firstErr != null) throw firstErr;
    }

    private static final class ZipCoreModFile implements ICoreModFile {
        private final ZipFile zip;
        private final String scriptPath;
        private final String ownerId;

        ZipCoreModFile(ZipFile zip, String scriptPath, String ownerId) {
            this.zip = zip;
            this.scriptPath = scriptPath;
            this.ownerId = ownerId;
        }

        @Override
        public Reader readCoreMod() throws IOException {
            return readZipEntry(scriptPath);
        }

        @Override
        public Path getPath() {
            return Path.of(scriptPath);
        }

        @Override
        public Reader getAdditionalFile(String fileName) throws IOException {
            return readZipEntry(fileName);
        }

        @Override
        public String getOwnerId() {
            return ownerId;
        }

        private Reader readZipEntry(String entryPath) throws IOException {
            String normalized = entryPath.startsWith("/") ? entryPath.substring(1) : entryPath;
            ZipEntry ze = zip.getEntry(normalized);
            if (ze == null) {
                throw new FileNotFoundException("Entry not found in forge-universal.jar: " + normalized);
            }
            byte[] data;
            try (InputStream is = zip.getInputStream(ze)) {
                data = is.readAllBytes();
            }
            return new StringReader(new String(data, StandardCharsets.UTF_8));
        }
    }
}
