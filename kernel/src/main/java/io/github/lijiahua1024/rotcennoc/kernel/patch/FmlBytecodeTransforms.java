package io.github.lijiahua1024.rotcennoc.kernel.patch;

import cpw.mods.modlauncher.serviceapi.ILaunchPluginService;
import net.minecraftforge.eventbus.EventAccessTransformer;
import net.minecraftforge.fml.common.asm.CapabilityTokenSubclass;
import net.minecraftforge.fml.common.asm.ObjectHolderDefinalize;
import net.minecraftforge.fml.common.asm.RuntimeEnumExtender;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.ClassNode;

import java.util.Map;

/**
 * Applies Forge/FML launch-time bytecode plugins (D17) directly via Forge's original plugin classes
 * plus EventSubclassApplier for jar-level remapping without ModLauncher.
 */
public final class FmlBytecodeTransforms {
    private final RuntimeEnumExtender enumExtender = new RuntimeEnumExtender();
    private final ObjectHolderDefinalize objectHolderDefinalize = new ObjectHolderDefinalize();
    private final CapabilityTokenSubclass capabilityTokenSubclass = new CapabilityTokenSubclass();
    private final EventAccessTransformer eventAccessTransformer = new EventAccessTransformer();

    public boolean handlesObjectHolder(String mojInternalName) {
        return !objectHolderDefinalize.handlesClass(Type.getObjectType(mojInternalName), false).isEmpty();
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
