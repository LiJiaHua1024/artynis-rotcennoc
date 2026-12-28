package io.github.lijiahua1024.rotcennoc.kernel.patch;

import cpw.mods.modlauncher.serviceapi.ILaunchPluginService;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.eventbus.EventAccessTransformer;
import net.minecraftforge.fml.common.asm.CapabilityTokenSubclass;
import net.minecraftforge.fml.common.asm.ObjectHolderDefinalize;
import net.minecraftforge.fml.common.asm.RuntimeEnumExtender;
import net.minecraftforge.fml.loading.RuntimeDistCleaner;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;

import java.util.List;
import java.util.Map;

/**
 * Applies Forge/FML launch-time bytecode plugins (D17) directly via Forge's original plugin classes
 * plus EventSubclassApplier for jar-level remapping without ModLauncher.
 */
public final class FmlBytecodeTransforms {
    private static final String ONLY_IN_DESC = "Lnet/minecraftforge/api/distmarker/OnlyIn;";
    private static final String ONLY_INS_DESC = "Lnet/minecraftforge/api/distmarker/OnlyIns;";

    private final RuntimeEnumExtender enumExtender = new RuntimeEnumExtender();
    private final ObjectHolderDefinalize objectHolderDefinalize = new ObjectHolderDefinalize();
    private final CapabilityTokenSubclass capabilityTokenSubclass = new CapabilityTokenSubclass();
    private final EventAccessTransformer eventAccessTransformer = new EventAccessTransformer();
    private final RuntimeDistCleaner runtimeDistCleaner = new RuntimeDistCleaner();

    public boolean handlesObjectHolder(String mojInternalName) {
        return !objectHolderDefinalize.handlesClass(Type.getObjectType(mojInternalName), false).isEmpty();
    }

    /**
     * Runs Forge's original RuntimeDistCleaner on a mod ClassNode for the active Dist (D17),
     * stripping @OnlyIn fields, methods, transitive lambdas, and _interface implementations that
     * belong to the opposite physical side so JVM bytecode verification does not load absent
     * client-only Minecraft classes on a dedicated server. Classes annotated as a whole with
     * opposite-side @OnlyIn (without _interface) are left untouched during eager jar remapping
     * so they only fail if erroneously loaded at runtime.
     */
    public boolean applyRuntimeDistCleaner(ClassNode cn, Dist dist) {
        if (cn == null || dist == null || cn.name == null) return false;
        if (cn.name.startsWith("net/minecraftforge/")) return false;
        if (hasClassLevelWrongDistOnlyIn(cn.visibleAnnotations, dist.name())) {
            return false;
        }
        synchronized (runtimeDistCleaner) {
            runtimeDistCleaner.getExtension().accept(dist);
            int flags = runtimeDistCleaner.processClassWithFlags(
                    ILaunchPluginService.Phase.AFTER, cn, Type.getObjectType(cn.name), "classloading"
            );
            return flags != 0;
        }
    }

    private static boolean hasClassLevelWrongDistOnlyIn(List<AnnotationNode> annotations, String activeDistName) {
        if (annotations == null || annotations.isEmpty()) return false;
        for (AnnotationNode an : annotations) {
            if (ONLY_IN_DESC.equals(an.desc)) {
                if (isClassLevelWrongDistAnnotation(an, activeDistName)) return true;
            } else if (ONLY_INS_DESC.equals(an.desc) && an.values != null) {
                for (int i = 0; i + 1 < an.values.size(); i += 2) {
                    if ("value".equals(an.values.get(i)) && an.values.get(i + 1) instanceof List<?> nested) {
                        for (Object item : nested) {
                            if (item instanceof AnnotationNode inner
                                    && isClassLevelWrongDistAnnotation(inner, activeDistName)) {
                                return true;
                            }
                        }
                    }
                }
            }
        }
        return false;
    }

    private static boolean isClassLevelWrongDistAnnotation(AnnotationNode an, String activeDistName) {
        if (an.values == null) return false;
        String annotatedDist = null;
        for (int i = 0; i + 1 < an.values.size(); i += 2) {
            Object k = an.values.get(i);
            Object v = an.values.get(i + 1);
            if ("_interface".equals(k)) {
                return false;
            }
            if ("value".equals(k) && v instanceof String[] enumVal && enumVal.length >= 2) {
                annotatedDist = enumVal[1];
            }
        }
        return annotatedDist != null && !activeDistName.equals(annotatedDist);
    }

    /**
     * Runs Forge's original RuntimeEnumExtender on an Intermediary (or SRG) enum ClassNode.
     * Returns true if the class was transformed (caller must write with COMPUTE_FRAMES).
     */
    public boolean applyRuntimeEnumExtender(ClassNode cn) {
        Type type = Type.getObjectType(cn.name);
        if (enumExtender.handlesClass(type, false).isEmpty()) return false;
        int flags = enumExtender.processClassWithFlags(ILaunchPluginService.Phase.AFTER, cn, type, "classloading");
        return flags != 0;
    }

    /**
     * Runs Forge's original ObjectHolderDefinalize on a ClassNode, using its Mojang internal name
     * so Forge's VANILLA_OBJECT_HOLDERS lookup matches dynamically without hardcoding class names.
     */
    public boolean applyObjectHolderDefinalize(ClassNode cn, String mojInternalName) {
        if (mojInternalName == null) return false;
        Type mojType = Type.getObjectType(mojInternalName);
        if (objectHolderDefinalize.handlesClass(mojType, false).isEmpty()) return false;
        int flags = objectHolderDefinalize.processClassWithFlags(ILaunchPluginService.Phase.AFTER, cn, mojType, "classloading");
        return flags != 0;
    }

    /**
     * Runs Forge's original CapabilityTokenSubclass on a remapped Forge/mod ClassNode.
     * Returns true if the class was transformed (caller should write with COMPUTE_FRAMES).
     */
    public boolean applyCapabilityTokenSubclass(ClassNode cn) {
        Type type = Type.getObjectType(cn.name);
        if (capabilityTokenSubclass.handlesClass(type, false).isEmpty()) return false;
        int flags = capabilityTokenSubclass.processClassWithFlags(ILaunchPluginService.Phase.AFTER, cn, type, "classloading");
        return flags != 0;
    }

    /**
     * Runs Forge's original EventAccessTransformer (widens @SubscribeEvent classes and methods to public).
     */
    public boolean applyEventAccessTransformer(ClassNode cn) {
        return eventAccessTransformer.transform(cn, Type.getObjectType(cn.name));
    }

    public boolean applyEventSubclassTransform(ClassNode cn, Map<String, String> superMap) {
        return EventSubclassApplier.transform(cn, superMap);
    }

    public boolean applyEventSubclassTransform(ClassNode cn, Map<String, String> superMap, ClassLoader fallbackLoader) {
        return EventSubclassApplier.transform(cn, superMap, fallbackLoader);
    }
}
