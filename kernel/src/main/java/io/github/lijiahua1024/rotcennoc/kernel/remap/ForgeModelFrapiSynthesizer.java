package io.github.lijiahua1024.rotcennoc.kernel.remap;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Synthesizes concrete {@code FabricBakedModel} methods ({@code isVanillaAdapter},
 * {@code emitBlockQuads}, {@code emitItemQuads}) onto remapped Forge {@code BakedModel} classes
 * (both concrete and abstract base classes) that implement or override Forge's extended
 * {@code IForgeBakedModel} methods, delegating to
 * {@link io.github.lijiahua1024.rotcennoc.kernel.bridge.ArtynisFrapiBridge} (D3, D15, Task 24 B3).
 *
 * <p>Why concrete class methods are required: external FRAPI chunk-renderer adapters inject
 * {@code default emitBlockQuads} directly onto the {@code BakedModel} interface, shadowing
 * {@code FabricBakedModel}'s default methods. Concrete methods declared in the class hierarchy
 * take JVM method-resolution precedence over all interface {@code default} methods.
 */
public final class ForgeModelFrapiSynthesizer {
    public static final String FABRIC_BAKED_MODEL_INTERNAL =
            "net/fabricmc/fabric/api/renderer/v1/model/FabricBakedModel";
    public static final String FRAPI_BRIDGE_INTERNAL =
            "io/github/lijiahua1024/rotcennoc/kernel/bridge/ArtynisFrapiBridge";

    public static final String IS_VANILLA_ADAPTER_DESC = "()Z";
    public static final String EMIT_BLOCK_QUADS_DESC =
            "(Lnet/minecraft/class_1920;Lnet/minecraft/class_2680;Lnet/minecraft/class_2338;"
                    + "Ljava/util/function/Supplier;Lnet/fabricmc/fabric/api/renderer/v1/render/RenderContext;)V";
    public static final String EMIT_ITEM_QUADS_DESC =
            "(Lnet/minecraft/class_1799;Ljava/util/function/Supplier;"
                    + "Lnet/fabricmc/fabric/api/renderer/v1/render/RenderContext;)V";

    private static final String BRIDGE_IS_VANILLA_DESC = "(Ljava/lang/Object;)Z";
    private static final String BRIDGE_EMIT_BLOCK_DESC =
            "(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;"
                    + "Ljava/lang/Object;Ljava/util/function/Supplier;Ljava/lang/Object;)V";
    private static final String BRIDGE_EMIT_ITEM_DESC =
            "(Ljava/lang/Object;Ljava/lang/Object;Ljava/util/function/Supplier;Ljava/lang/Object;)V";

    // Exact Intermediary signatures of Forge IForgeBakedModel extension hooks
    private static final String FORGE_GET_QUADS_5_DESC =
            "(Lnet/minecraft/class_2680;Lnet/minecraft/class_2350;Lnet/minecraft/class_5819;"
                    + "Lnet/minecraftforge/client/model/data/ModelData;Lnet/minecraft/class_1921;)Ljava/util/List;";
    private static final String FORGE_GET_RENDER_TYPES_BLOCK_DESC =
            "(Lnet/minecraft/class_2680;Lnet/minecraft/class_5819;"
                    + "Lnet/minecraftforge/client/model/data/ModelData;)Lnet/minecraftforge/client/ChunkRenderTypeSet;";
    private static final String FORGE_GET_MODEL_DATA_4_DESC =
            "(Lnet/minecraft/class_1920;Lnet/minecraft/class_2338;Lnet/minecraft/class_2680;"
                    + "Lnet/minecraftforge/client/model/data/ModelData;)Lnet/minecraftforge/client/model/data/ModelData;";
    private static final String FORGE_USE_AO_2_DESC =
            "(Lnet/minecraft/class_2680;Lnet/minecraft/class_1921;)Z";
    private static final String FORGE_GET_RENDER_PASSES_DESC =
            "(Lnet/minecraft/class_1799;Z)Ljava/util/List;";
    private static final String FORGE_GET_RENDER_TYPES_ITEM_DESC =
            "(Lnet/minecraft/class_1799;Z)Ljava/util/List;";

    private static final Set<String> BAKED_MODEL_ROOTS = Set.of(
            "net/minecraft/class_1087",
            "net/minecraft/class_1093",
            "net/minecraft/class_1095",
            "net/minecraft/class_1097",
            "net/minecraft/client/resources/model/BakedModel",
            "net/minecraftforge/client/extensions/IForgeBakedModel",
            "net/minecraftforge/client/model/IDynamicBakedModel",
            "net/minecraftforge/client/model/BakedModelWrapper"
    );

    private ForgeModelFrapiSynthesizer() {}

    public static boolean injectIfForgeBakedModel(
            ClassNode cn,
            Map<String, String> superMap,
            Map<String, List<String>> interfacesMap,
            ClassLoader hierarchyLoader
    ) {
        return injectIfForgeBakedModel(cn, superMap, interfacesMap, hierarchyLoader, EMIT_BLOCK_QUADS_DESC, EMIT_ITEM_QUADS_DESC);
    }

    static boolean injectIfForgeBakedModel(
            ClassNode cn,
            Map<String, String> superMap,
            Map<String, List<String>> interfacesMap,
            ClassLoader hierarchyLoader,
            String emitBlockDesc,
            String emitItemDesc
    ) {
        if (cn == null || cn.methods == null) {
            return false;
        }
        if ((cn.access & (Opcodes.ACC_INTERFACE | Opcodes.ACC_ENUM | Opcodes.ACC_ANNOTATION | Opcodes.ACC_MODULE)) != 0) {
            return false;
        }

        boolean hasForgeModelHook = "net/minecraftforge/client/model/BakedModelWrapper".equals(cn.name);
        boolean hasIsVanilla = false;
        boolean hasEmitBlock = false;
        boolean hasEmitItem = false;

        for (MethodNode mn : cn.methods) {
            if ((mn.access & Opcodes.ACC_STATIC) != 0) {
                continue;
            }
            if (isForgeBakedModelHookMethod(mn.name, mn.desc)) {
                hasForgeModelHook = true;
            } else if ("isVanillaAdapter".equals(mn.name) && IS_VANILLA_ADAPTER_DESC.equals(mn.desc)) {
                hasIsVanilla = true;
            } else if ("emitBlockQuads".equals(mn.name) && emitBlockDesc.equals(mn.desc)) {
                hasEmitBlock = true;
            } else if ("emitItemQuads".equals(mn.name) && emitItemDesc.equals(mn.desc)) {
                hasEmitItem = true;
            }
        }

        if (!hasForgeModelHook) {
            return false;
        }
        if (!isInBakedModelHierarchy(cn, superMap, interfacesMap, hierarchyLoader)) {
            return false;
        }

        boolean changed = false;
        if (EMIT_BLOCK_QUADS_DESC.equals(emitBlockDesc)
                && hierarchyLoader != null
                && hierarchyLoader.getResource(FABRIC_BAKED_MODEL_INTERNAL + ".class") != null) {
            if (cn.interfaces == null) {
                cn.interfaces = new java.util.ArrayList<>();
            }
            if (!cn.interfaces.contains(FABRIC_BAKED_MODEL_INTERNAL)) {
                cn.interfaces.add(FABRIC_BAKED_MODEL_INTERNAL);
                changed = true;
            }
        }
        if (!hasIsVanilla) {
            MethodNode m = new MethodNode(Opcodes.ACC_PUBLIC, "isVanillaAdapter", IS_VANILLA_ADAPTER_DESC, null, null);
            m.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
            m.instructions.add(new MethodInsnNode(
                    Opcodes.INVOKESTATIC, FRAPI_BRIDGE_INTERNAL, "isVanillaAdapter", BRIDGE_IS_VANILLA_DESC, false
            ));
            m.instructions.add(new InsnNode(Opcodes.IRETURN));
            m.maxStack = 1;
            m.maxLocals = 1;
            cn.methods.add(m);
            changed = true;
        }
        if (!hasEmitBlock) {
            MethodNode m = new MethodNode(Opcodes.ACC_PUBLIC, "emitBlockQuads", emitBlockDesc, null, null);
            m.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
            m.instructions.add(new VarInsnNode(Opcodes.ALOAD, 1));
            m.instructions.add(new VarInsnNode(Opcodes.ALOAD, 2));
            m.instructions.add(new VarInsnNode(Opcodes.ALOAD, 3));
            m.instructions.add(new VarInsnNode(Opcodes.ALOAD, 4));
            m.instructions.add(new VarInsnNode(Opcodes.ALOAD, 5));
            m.instructions.add(new MethodInsnNode(
                    Opcodes.INVOKESTATIC, FRAPI_BRIDGE_INTERNAL, "emitBlockQuads", BRIDGE_EMIT_BLOCK_DESC, false
            ));
            m.instructions.add(new InsnNode(Opcodes.RETURN));
            m.maxStack = 6;
            m.maxLocals = 6;
            cn.methods.add(m);
            changed = true;
        }
        if (!hasEmitItem) {
            MethodNode m = new MethodNode(Opcodes.ACC_PUBLIC, "emitItemQuads", emitItemDesc, null, null);
            m.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
            m.instructions.add(new VarInsnNode(Opcodes.ALOAD, 1));
            m.instructions.add(new VarInsnNode(Opcodes.ALOAD, 2));
            m.instructions.add(new VarInsnNode(Opcodes.ALOAD, 3));
            m.instructions.add(new MethodInsnNode(
                    Opcodes.INVOKESTATIC, FRAPI_BRIDGE_INTERNAL, "emitItemQuads", BRIDGE_EMIT_ITEM_DESC, false
            ));
            m.instructions.add(new InsnNode(Opcodes.RETURN));
            m.maxStack = 4;
            m.maxLocals = 4;
            cn.methods.add(m);
            changed = true;
        }
        return changed;
    }

    public static boolean isForgeBakedModelHookMethod(String name, String desc) {
        if ("getQuads".equals(name)) {
            return FORGE_GET_QUADS_5_DESC.equals(desc);
        }
        if ("getRenderTypes".equals(name)) {
            return FORGE_GET_RENDER_TYPES_BLOCK_DESC.equals(desc) || FORGE_GET_RENDER_TYPES_ITEM_DESC.equals(desc);
        }
        if ("getModelData".equals(name)) {
            return FORGE_GET_MODEL_DATA_4_DESC.equals(desc);
        }
        if ("useAmbientOcclusion".equals(name)) {
            return FORGE_USE_AO_2_DESC.equals(desc);
        }
        if ("getRenderPasses".equals(name)) {
            return FORGE_GET_RENDER_PASSES_DESC.equals(desc);
        }
        return false;
    }

    static boolean isInBakedModelHierarchy(
            ClassNode cn,
            Map<String, String> superMap,
            Map<String, List<String>> interfacesMap,
            ClassLoader cl
    ) {
        if (BAKED_MODEL_ROOTS.contains(cn.name)) {
            return true;
        }
        Deque<String> queue = new ArrayDeque<>();
        Set<String> visited = new HashSet<>();
        visited.add(cn.name);
        if (cn.superName != null && !"java/lang/Object".equals(cn.superName)) {
            queue.add(cn.superName);
        }
        if (cn.interfaces != null) {
            queue.addAll(cn.interfaces);
        }

        Map<String, HeaderParents> loaderCache = new HashMap<>();
        while (!queue.isEmpty()) {
            String cur = queue.poll();
            if (cur == null || "java/lang/Object".equals(cur) || !visited.add(cur)) {
                continue;
            }
            if (BAKED_MODEL_ROOTS.contains(cur)) {
                return true;
            }
            boolean hasSuper = superMap != null && superMap.containsKey(cur);
            if (hasSuper) {
                String sup = superMap.get(cur);
                if (sup != null && !"java/lang/Object".equals(sup)) {
                    queue.add(sup);
                }
            }
            boolean hasInterfaces = interfacesMap != null && interfacesMap.containsKey(cur);
            if (hasInterfaces) {
                List<String> itfs = interfacesMap.get(cur);
                if (itfs != null) {
                    queue.addAll(itfs);
                }
            }
            if ((!hasSuper || !hasInterfaces) && cl != null) {
                HeaderParents hp = loaderCache.computeIfAbsent(cur, k -> readHeaderParents(cl, k));
                if (hp != null) {
                    if (!hasSuper && hp.superName() != null && !"java/lang/Object".equals(hp.superName())) {
                        queue.add(hp.superName());
                    }
                    if (!hasInterfaces) {
                        queue.addAll(hp.interfaces());
                    }
                }
            }
        }
        return false;
    }

    private record HeaderParents(String superName, List<String> interfaces) {}

    private static HeaderParents readHeaderParents(ClassLoader cl, String internalName) {
        try (InputStream is = cl.getResourceAsStream(internalName + ".class")) {
            if (is == null) {
                return null;
            }
            ClassReader cr = new ClassReader(is);
            String[] itfs = cr.getInterfaces();
            return new HeaderParents(
                    cr.getSuperName(),
                    itfs != null && itfs.length > 0 ? List.of(itfs) : Collections.emptyList()
            );
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to read class header bytecode for " + internalName, e);
        }
    }
}
