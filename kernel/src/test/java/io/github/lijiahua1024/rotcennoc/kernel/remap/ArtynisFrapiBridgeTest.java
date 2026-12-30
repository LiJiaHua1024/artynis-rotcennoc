package io.github.lijiahua1024.rotcennoc.kernel.remap;

import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatHooks;
import io.github.lijiahua1024.rotcennoc.kernel.bridge.ArtynisFrapiBridge;
import io.github.lijiahua1024.rotcennoc.kernel.bridge.ArtynisRenderHooks;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.net.URL;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for Task 24 B3 ({@link ArtynisFrapiBridge}, {@link ArtynisRenderHooks}, and
 * {@link ForgeModelFrapiSynthesizer}):
 * 1) Synthesized concrete methods on abstract/concrete Forge BakedModel classes take JVM
 *    precedence over shadowing interface default methods;
 * 2) Non-model classes (such as BlockEntity#getModelData) are never touched;
 * 3) Loading and reflecting on ArtynisFrapiBridge when fabric-renderer-api-v1 is absent never
 *    throws linkage errors and reports FRAPI unavailable / vanillaAdapter=true.
 */
final class ArtynisFrapiBridgeTest {

    @AfterEach
    void clearHooks() {
        CompatHooks.clearForTest();
    }

    public interface BaseFrapiLikeModel {
        default boolean isVanillaAdapter() {
            return true;
        }

        default void emitBlockQuads(
                Object blockView, Object state, Object pos, Supplier<?> rand, Object ctx
        ) {
            throw new AssertionError("BaseFrapiLikeModel default emitBlockQuads must not win");
        }

        default void emitItemQuads(Object stack, Supplier<?> rand, Object ctx) {
            throw new AssertionError("BaseFrapiLikeModel default emitItemQuads must not win");
        }
    }

    /**
     * Simulates an external FRAPI renderer injecting its own {@code default emitBlockQuads} on
     * {@code BakedModel}, which shadows {@code FabricBakedModel}'s default methods unless the
     * model's class hierarchy provides a concrete implementation.
     */
    public interface ShadowingBakedModel extends BaseFrapiLikeModel {
        @Override
        default void emitBlockQuads(
                Object blockView, Object state, Object pos, Supplier<?> rand, Object ctx
        ) {
            throw new AssertionError("ShadowingBakedModel default emitBlockQuads must be overridden by concrete synthesis");
        }
    }

    private static final String TEST_EMIT_BLOCK_DESC =
            "(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;Ljava/util/function/Supplier;Ljava/lang/Object;)V";
    private static final String TEST_EMIT_ITEM_DESC =
            "(Ljava/lang/Object;Ljava/util/function/Supplier;Ljava/lang/Object;)V";
    private static final String FORGE_GET_QUADS_5_DESC =
            "(Lnet/minecraft/class_2680;Lnet/minecraft/class_2350;Lnet/minecraft/class_5819;"
                    + "Lnet/minecraftforge/client/model/data/ModelData;Lnet/minecraft/class_1921;)Ljava/util/List;";

    @Test
    void concreteSynthesizedMethodsOnAbstractParentOverrideShadowingInterfaceDefaults() throws Exception {
        String shadowItf = ShadowingBakedModel.class.getName().replace('.', '/');
        String dynItf = "net/minecraftforge/client/model/IDynamicBakedModel";
        String absInternal = "io/github/lijiahua1024/rotcennoc/kernel/remap/TestAbstractForgeBakedModel";
        String concInternal = "io/github/lijiahua1024/rotcennoc/kernel/remap/TestConcreteForgeBakedModel";

        // Build dummy IDynamicBakedModel marker interface extending ShadowingBakedModel
        ClassNode dynNode = new ClassNode(Opcodes.ASM9);
        dynNode.version = Opcodes.V17;
        dynNode.access = Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT | Opcodes.ACC_INTERFACE;
        dynNode.name = dynItf;
        dynNode.superName = "java/lang/Object";
        dynNode.interfaces = new ArrayList<>(List.of(shadowItf));

        // Abstract parent implementing IDynamicBakedModel and declaring Forge 5-arg getQuads
        ClassNode absNode = new ClassNode(Opcodes.ASM9);
        absNode.version = Opcodes.V17;
        absNode.access = Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT;
        absNode.name = absInternal;
        absNode.superName = "java/lang/Object";
        absNode.interfaces = new ArrayList<>(List.of(dynItf));
        MethodNode absInit = new MethodNode(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        absInit.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        absInit.instructions.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false));
        absInit.instructions.add(new InsnNode(Opcodes.RETURN));
        absNode.methods.add(absInit);

        MethodNode getQuads5 = new MethodNode(Opcodes.ACC_PUBLIC, "getQuads", FORGE_GET_QUADS_5_DESC, null, null);
        getQuads5.instructions.add(new InsnNode(Opcodes.ACONST_NULL));
        getQuads5.instructions.add(new InsnNode(Opcodes.ARETURN));
        absNode.methods.add(getQuads5);

        // Concrete subclass inheriting 5-arg getQuads from abstract parent without re-declaring it
        ClassNode concNode = new ClassNode(Opcodes.ASM9);
        concNode.version = Opcodes.V17;
        concNode.access = Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL;
        concNode.name = concInternal;
        concNode.superName = absInternal;
        MethodNode concInit = new MethodNode(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        concInit.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        concInit.instructions.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, absInternal, "<init>", "()V", false));
        concInit.instructions.add(new InsnNode(Opcodes.RETURN));
        concNode.methods.add(concInit);

        Map<String, String> superMap = Map.of(
                absInternal, "java/lang/Object",
                concInternal, absInternal
        );
        Map<String, List<String>> itfMap = Map.of(
                dynItf, List.of(shadowItf),
                absInternal, List.of(dynItf),
                concInternal, List.of()
        );

        assertTrue(ForgeModelFrapiSynthesizer.injectIfForgeBakedModel(
                absNode, superMap, itfMap, getClass().getClassLoader(), TEST_EMIT_BLOCK_DESC, TEST_EMIT_ITEM_DESC
        ), "Abstract Forge BakedModel base class must receive concrete FRAPI bridge methods");

        Map<String, byte[]> extraClasses = new HashMap<>();
        extraClasses.put(dynItf.replace('/', '.'), toBytes(dynNode));
        extraClasses.put(absInternal.replace('/', '.'), toBytes(absNode));
        extraClasses.put(concInternal.replace('/', '.'), toBytes(concNode));

        ClassLoader memCl = new ClassLoader(getClass().getClassLoader()) {
            @Override
            protected Class<?> findClass(String name) throws ClassNotFoundException {
                byte[] b = extraClasses.get(name);
                if (b != null) {
                    return defineClass(name, b, 0, b.length);
                }
                throw new ClassNotFoundException(name);
            }
        };

        Class<?> concCls = Class.forName(concInternal.replace('/', '.'), true, memCl);
        ShadowingBakedModel instance = (ShadowingBakedModel) concCls.getDeclaredConstructor().newInstance();

        // In unit test runtime (Mojang client classes + FRAPI on testClasspath), isFrapiAvailable() is true,
        // so concrete isVanillaAdapter() returns false instead of BaseFrapiLikeModel's default true,
        // and emitBlockQuads / emitItemQuads invoke ArtynisFrapiBridge rather than throwing from ShadowingBakedModel!
        assertFalse(instance.isVanillaAdapter(), "Concrete synthesized isVanillaAdapter must override interface default true");
        assertDoesNotThrow(() -> instance.emitBlockQuads(null, null, null, () -> null, new Object()));
        assertDoesNotThrow(() -> instance.emitItemQuads(null, () -> null, new Object()));
    }

    @Test
    void doesNotInjectBridgeIntoBlockEntityGetModelDataOrNonModelClasses() {
        // 0-arg BlockEntity#getModelData() -> ()Lnet/minecraftforge/client/model/data/ModelData;
        ClassNode beNode = new ClassNode(Opcodes.ASM9);
        beNode.version = Opcodes.V17;
        beNode.access = Opcodes.ACC_PUBLIC;
        beNode.name = "com/example/MyBlockEntity";
        beNode.superName = "net/minecraft/class_2586";
        MethodNode beGetModelData = new MethodNode(
                Opcodes.ACC_PUBLIC,
                "getModelData",
                "()Lnet/minecraftforge/client/model/data/ModelData;",
                null,
                null
        );
        beGetModelData.instructions.add(new InsnNode(Opcodes.ACONST_NULL));
        beGetModelData.instructions.add(new InsnNode(Opcodes.ARETURN));
        beNode.methods.add(beGetModelData);

        assertFalse(ForgeModelFrapiSynthesizer.injectIfForgeBakedModel(
                beNode, Map.of("com/example/MyBlockEntity", "net/minecraft/class_2586"), Map.of(), getClass().getClassLoader()
        ));
        assertEquals(1, beNode.methods.size());

        // Unrelated helper class with 5-arg getQuads signature but NOT in BakedModel hierarchy
        ClassNode helperNode = new ClassNode(Opcodes.ASM9);
        helperNode.version = Opcodes.V17;
        helperNode.access = Opcodes.ACC_PUBLIC;
        helperNode.name = "com/example/UnrelatedQuadHelper";
        helperNode.superName = "java/lang/Object";
        MethodNode helperGetQuads = new MethodNode(Opcodes.ACC_PUBLIC, "getQuads", FORGE_GET_QUADS_5_DESC, null, null);
        helperGetQuads.instructions.add(new InsnNode(Opcodes.ACONST_NULL));
        helperGetQuads.instructions.add(new InsnNode(Opcodes.ARETURN));
        helperNode.methods.add(helperGetQuads);

        assertFalse(ForgeModelFrapiSynthesizer.injectIfForgeBakedModel(
                helperNode, Map.of(), Map.of(), getClass().getClassLoader()
        ));
        assertEquals(1, helperNode.methods.size());
    }

    @Test
    void isolatedNoFrapiAndNoClientClassLoaderLoadsAndReflectsBridgeCleanly() throws Exception {
        ClassLoader parent = getClass().getClassLoader();
        ClassLoader strippedLoader = new ClassLoader(null) {
            private boolean isBlockedFrapiOrClient(String pathOrName) {
                String norm = pathOrName.replace('.', '/');
                return norm.startsWith("net/fabricmc/fabric/api/renderer/")
                        || norm.startsWith("net/minecraft/client/")
                        || norm.startsWith("net/minecraft/class_1087");
            }

            @Override
            public URL getResource(String name) {
                if (isBlockedFrapiOrClient(name)) {
                    return null;
                }
                return parent.getResource(name);
            }

            @Override
            public Enumeration<URL> getResources(String name) throws IOException {
                if (isBlockedFrapiOrClient(name)) {
                    return java.util.Collections.emptyEnumeration();
                }
                return parent.getResources(name);
            }

            @Override
            protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                if (name.startsWith("java.") || name.startsWith("jdk.") || name.startsWith("sun.")) {
                    return Class.forName(name, false, ClassLoader.getSystemClassLoader());
                }
                if (isBlockedFrapiOrClient(name)) {
                    throw new ClassNotFoundException("Simulated missing FRAPI/client class: " + name);
                }
                Class<?> loaded = findLoadedClass(name);
                if (loaded == null) {
                    if (name.startsWith("io.github.lijiahua1024.rotcennoc.kernel.bridge.")
                            || name.startsWith("io.github.lijiahua1024.rotcennoc.kernel.api.compat.")) {
                        String res = name.replace('.', '/') + ".class";
                        try (InputStream is = parent.getResourceAsStream(res)) {
                            if (is == null) {
                                throw new ClassNotFoundException(name);
                            }
                            byte[] bytes = is.readAllBytes();
                            loaded = defineClass(name, bytes, 0, bytes.length);
                        } catch (IOException e) {
                            throw new ClassNotFoundException(name, e);
                        }
                    } else {
                        loaded = parent.loadClass(name);
                    }
                }
                if (resolve) {
                    resolveClass(loaded);
                }
                return loaded;
            }
        };

        Class<?> isolatedBridge = Class.forName(ArtynisFrapiBridge.class.getName(), true, strippedLoader);
        Method[] declared = assertDoesNotThrow(isolatedBridge::getDeclaredMethods);
        assertTrue(declared.length >= 6);

        boolean avail = (Boolean) isolatedBridge.getMethod("isFrapiAvailable").invoke(null);
        assertFalse(avail, "isFrapiAvailable() must return false when FRAPI is absent");

        boolean isVanilla = (Boolean) isolatedBridge.getMethod("isVanillaAdapter", Object.class).invoke(null, new Object());
        assertTrue(isVanilla, "isVanillaAdapter(model) must degrade to true when FRAPI is absent");

        assertDoesNotThrow(() -> isolatedBridge.getMethod(
                "emitBlockQuads", Object.class, Object.class, Object.class, Object.class, Supplier.class, Object.class
        ).invoke(null, new Object(), null, null, null, (Supplier<?>) () -> null, new Object()));
        assertDoesNotThrow(() -> isolatedBridge.getMethod("beginItemRenderVanillaBypass", Object.class)
                .invoke(null, new Object()));
        assertDoesNotThrow(() -> isolatedBridge.getMethod("endItemRenderVanillaBypass", Object.class)
                .invoke(null, new Object()));
        boolean isolatedBridged = (Boolean) isolatedBridge.getMethod("isBridgedModel", Object.class)
                .invoke(null, new Object());
        assertFalse(isolatedBridged, "isBridgedModel must return false when FRAPI is absent");

        // Verify ArtynisRenderHooks backed by CompatHooks
        AtomicBoolean shadow = new AtomicBoolean(false);
        assertFalse(ArtynisRenderHooks.isShadowPass());
        CompatHooks.register(ArtynisRenderHooks.HOOK_IS_SHADOW_PASS, BooleanSupplier.class, shadow::get);
        assertFalse(ArtynisRenderHooks.isShadowPass());
        shadow.set(true);
        assertTrue(ArtynisRenderHooks.isShadowPass());

        Object dummyState = new Object();
        CompatHooks.register(ArtynisRenderHooks.HOOK_BLOCK_LAYER_OVERRIDE, Function.class, s -> s == dummyState ? "CUSTOM_LAYER" : null);
        assertEquals("CUSTOM_LAYER", ArtynisRenderHooks.queryBlockLayerOverride(dummyState));
        assertNull(ArtynisRenderHooks.queryBlockLayerOverride(new Object()));
    }

    @Test
    void itemRenderVanillaBypassAppliesOnlyToBridgedModelsWithoutLeakingOnNativeFabricModels() {
        net.fabricmc.fabric.api.renderer.v1.model.FabricBakedModel bridgedA =
                new net.fabricmc.fabric.api.renderer.v1.model.FabricBakedModel() {
                    @Override
                    public boolean isVanillaAdapter() {
                        return ArtynisFrapiBridge.isVanillaAdapter(this);
                    }
                };
        net.fabricmc.fabric.api.renderer.v1.model.FabricBakedModel bridgedB =
                new net.fabricmc.fabric.api.renderer.v1.model.FabricBakedModel() {
                    @Override
                    public boolean isVanillaAdapter() {
                        return ArtynisFrapiBridge.isVanillaAdapter(this);
                    }
                };
        net.fabricmc.fabric.api.renderer.v1.model.FabricBakedModel nativeFabric =
                new net.fabricmc.fabric.api.renderer.v1.model.FabricBakedModel() {
                    @Override
                    public boolean isVanillaAdapter() {
                        return false;
                    }
                };

        assertFalse(bridgedA.isVanillaAdapter());
        assertFalse(bridgedB.isVanillaAdapter());
        assertFalse(nativeFabric.isVanillaAdapter());
        assertTrue(ArtynisFrapiBridge.isBridgedModel(bridgedA), "Bridged model must be identified by isBridgedModel");
        assertFalse(ArtynisFrapiBridge.isBridgedModel(nativeFabric), "Native Fabric model must not be identified as bridged");
        assertFalse(ArtynisFrapiBridge.isBridgedModel(new net.fabricmc.fabric.api.renderer.v1.model.FabricBakedModel() {}),
                "Vanilla default FabricBakedModel must not be identified as bridged");

        // Bridged Forge model enters bypass window -> only that exact instance returns true
        ArtynisFrapiBridge.beginItemRenderVanillaBypass(bridgedA);
        assertTrue(bridgedA.isVanillaAdapter(), "Bridged model must report vanilla adapter inside ItemRenderer bypass");
        assertFalse(bridgedB.isVanillaAdapter(), "Other bridged models must remain FRAPI-bridged");
        assertFalse(nativeFabric.isVanillaAdapter(), "Native Fabric model must never be bypassed");

        ArtynisFrapiBridge.endItemRenderVanillaBypass(bridgedA);
        assertFalse(bridgedA.isVanillaAdapter(), "Bridged model must return to FRAPI-bridged after bypass ends");

        // Native Fabric model does not hit ArtynisFrapiBridge -> bypass restores immediately even without end()
        ArtynisFrapiBridge.beginItemRenderVanillaBypass(nativeFabric);
        assertFalse(nativeFabric.isVanillaAdapter(), "Native Fabric model must still route through FRAPI");
        assertFalse(bridgedA.isVanillaAdapter(), "No leaked state after native Fabric early cancellation");
    }

    private static byte[] toBytes(ClassNode cn) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS | ClassWriter.COMPUTE_FRAMES);
        cn.accept(cw);
        return cw.toByteArray();
    }
}
