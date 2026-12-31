package io.github.lijiahua1024.rotcennoc.kernel.patch;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Pure-bytecode implementation matching net.minecraftforge.eventbus.EventSubclassTransformer
 * for net/minecraftforge/eventbus/api/Event and all its subclasses without loading EventBus
 * classes or triggering ClassLoader.loadClass before transformed jars are on the classpath.
 */
public final class EventSubclassApplier {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis-event-subclass");
    public static final String EVENT_INTERNAL = "net/minecraftforge/eventbus/api/Event";
    public static final String GENERIC_EVENT_INTERNAL = "net/minecraftforge/eventbus/api/GenericEvent";
    private static final String LISTENER_LIST_INTERNAL = "net/minecraftforge/eventbus/ListenerList";
    private static final String LISTENER_LIST_DESC = "L" + LISTENER_LIST_INTERNAL + ";";
    private static final String EVENT_LISTENER_HELPER_INTERNAL = "net/minecraftforge/eventbus/api/EventListenerHelper";
    private static final String CANCELABLE_ANN = "Lnet/minecraftforge/eventbus/api/Cancelable;";
    private static final String HAS_RESULT_ANN = "Lnet/minecraftforge/eventbus/api/Event$HasResult;";

    private EventSubclassApplier() {}

    /**
     * Transforms Event or any subclass of Event in-place.
     * Returns true if modified (caller must write with COMPUTE_FRAMES).
     */
    public static boolean transform(ClassNode cn, Map<String, String> superMap) {
        return transform(cn, superMap, null);
    }

    /**
     * Transforms Event or any subclass of Event in-place, optionally resolving unknown superclasses
     * via pure-bytecode resource lookup on fallbackLoader (without triggering ClassLoader.loadClass).
     */
    public static boolean transform(ClassNode cn, Map<String, String> superMap, ClassLoader fallbackLoader) {
        if (EVENT_INTERNAL.equals(cn.name)) {
            transformBaseEvent(cn);
            return true;
        }
        if ((cn.access & Opcodes.ACC_INTERFACE) != 0) return false;
        if (!isSubclassOfEvent(cn.superName, superMap, fallbackLoader)) return false;

        boolean hasGetListenerList = false;
        boolean hasDefaultCtor = false;
        boolean hasIsCancelable = false;
        boolean hasHasResult = false;
        for (MethodNode mn : cn.methods) {
            if ((mn.access & Opcodes.ACC_PUBLIC) != 0) {
                if ("getListenerList".equals(mn.name) && ("()" + LISTENER_LIST_DESC).equals(mn.desc)) hasGetListenerList = true;
                if ("isCancelable".equals(mn.name) && "()Z".equals(mn.desc)) hasIsCancelable = true;
                if ("hasResult".equals(mn.name) && "()Z".equals(mn.desc)) hasHasResult = true;
            }
            if ("<init>".equals(mn.name) && "()V".equals(mn.desc)) hasDefaultCtor = true;
        }

        if (cn.visibleAnnotations != null) {
            for (AnnotationNode an : cn.visibleAnnotations) {
                if (!hasHasResult && HAS_RESULT_ANN.equals(an.desc)) {
                    cn.methods.add(booleanReturnMethod("hasResult", true));
                    hasHasResult = true;
                } else if (!hasIsCancelable && CANCELABLE_ANN.equals(an.desc)) {
                    cn.methods.add(booleanReturnMethod("isCancelable", true));
                    hasIsCancelable = true;
                }
            }
        }

        if (EVENT_INTERNAL.equals(cn.superName)) {
            if (!hasHasResult) cn.methods.add(booleanReturnMethod("hasResult", false));
            if (!hasIsCancelable) cn.methods.add(booleanReturnMethod("isCancelable", false));
        }

        if (!hasDefaultCtor) {
            MethodNode ctor = new MethodNode(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
            ctor.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
            ctor.instructions.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, cn.superName, "<init>", "()V", false));
            ctor.instructions.add(new InsnNode(Opcodes.RETURN));
            cn.methods.add(ctor);
        }

        if (!hasGetListenerList) {
            addListenerList(cn, true);
        }
        return true;
    }

    public static boolean isSubclassOfEvent(String superName, Map<String, String> superMap) {
        return isSubclassOfEvent(superName, superMap, null);
    }

    public static boolean isSubclassOfEvent(String superName, Map<String, String> superMap, ClassLoader fallbackLoader) {
        String cur = superName;
        Set<String> seen = new HashSet<>();
        while (cur != null && seen.add(cur)) {
            if (EVENT_INTERNAL.equals(cur) || GENERIC_EVENT_INTERNAL.equals(cur)) return true;
            if ("java/lang/Object".equals(cur)) return false;
            String next = superMap != null ? superMap.get(cur) : null;
            if (next == null && fallbackLoader != null && !isJdkInternal(cur)) {
                next = readSuperNameFromLoader(cur, fallbackLoader);
            }
            cur = next;
        }
        return false;
    }

    private static boolean isJdkInternal(String internalName) {
        return internalName.startsWith("java/") || internalName.startsWith("javax/")
                || internalName.startsWith("jdk/") || internalName.startsWith("sun/");
    }

    private static String readSuperNameFromLoader(String internalName, ClassLoader loader) {
        try (InputStream is = loader.getResourceAsStream(internalName + ".class")) {
            if (is == null) return null;
            return new ClassReader(is).getSuperName();
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to read superclass bytecode for " + internalName, e);
        }
    }

    private static void transformBaseEvent(ClassNode cn) {
        for (MethodNode mn : cn.methods) {
            if (("isCancelable".equals(mn.name) || "hasResult".equals(mn.name)) && "()Z".equals(mn.desc)) {
                clearMethod(mn);
                mn.instructions.add(new InsnNode(Opcodes.ICONST_0));
                mn.instructions.add(new InsnNode(Opcodes.IRETURN));
            }
        }
        addListenerList(cn, false);
    }

    private static MethodNode booleanReturnMethod(String name, boolean value) {
        MethodNode mn = new MethodNode(Opcodes.ACC_PUBLIC, name, "()Z", null, null);
        mn.instructions.add(new InsnNode(value ? Opcodes.ICONST_1 : Opcodes.ICONST_0));
        mn.instructions.add(new InsnNode(Opcodes.IRETURN));
        return mn;
    }

    private static void addListenerList(ClassNode cn, boolean useSuperParent) {
        boolean fieldExists = false;
        for (FieldNode fn : cn.fields) {
            if ("LISTENER_LIST".equals(fn.name) && LISTENER_LIST_DESC.equals(fn.desc)) {
                fieldExists = true;
                break;
            }
        }
        if (!fieldExists) {
            cn.fields.add(new FieldNode(
                    Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL,
                    "LISTENER_LIST", LISTENER_LIST_DESC, null, null
            ));
        }

        InsnList initList = new InsnList();
        initList.add(new TypeInsnNode(Opcodes.NEW, LISTENER_LIST_INTERNAL));
        initList.add(new InsnNode(Opcodes.DUP));
        if (useSuperParent) {
            initList.add(new LdcInsnNode(Type.getObjectType(cn.name)));
            initList.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/lang/Class", "getSuperclass", "()Ljava/lang/Class;", false));
            initList.add(new MethodInsnNode(Opcodes.INVOKESTATIC, EVENT_LISTENER_HELPER_INTERNAL, "getListenerList",
                    "(Ljava/lang/Class;)" + LISTENER_LIST_DESC, false));
            initList.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, LISTENER_LIST_INTERNAL, "<init>",
                    "(" + LISTENER_LIST_DESC + ")V", false));
        } else {
            initList.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, LISTENER_LIST_INTERNAL, "<init>", "()V", false));
        }
        initList.add(new FieldInsnNode(Opcodes.PUTSTATIC, cn.name, "LISTENER_LIST", LISTENER_LIST_DESC));

        MethodNode clinit = null;
        for (MethodNode mn : cn.methods) {
            if ("<clinit>".equals(mn.name) && "()V".equals(mn.desc)) {
                clinit = mn;
                break;
            }
        }
        if (clinit == null) {
            clinit = new MethodNode(Opcodes.ACC_STATIC, "<clinit>", "()V", null, null);
            clinit.instructions.add(initList);
            clinit.instructions.add(new InsnNode(Opcodes.RETURN));
            cn.methods.add(clinit);
        } else {
            clinit.instructions.insert(initList);
        }

        MethodNode getter = null;
        for (MethodNode mn : cn.methods) {
            if ("getListenerList".equals(mn.name) && ("()" + LISTENER_LIST_DESC).equals(mn.desc)) {
                getter = mn;
                break;
            }
        }
        if (getter == null) {
            getter = new MethodNode(Opcodes.ACC_PUBLIC, "getListenerList", "()" + LISTENER_LIST_DESC, null, null);
            cn.methods.add(getter);
        } else {
            clearMethod(getter);
        }
        getter.instructions.add(new FieldInsnNode(Opcodes.GETSTATIC, cn.name, "LISTENER_LIST", LISTENER_LIST_DESC));
        getter.instructions.add(new InsnNode(Opcodes.ARETURN));
    }

    private static void clearMethod(MethodNode mn) {
        mn.instructions.clear();
        if (mn.localVariables != null) mn.localVariables.clear();
        if (mn.tryCatchBlocks != null) mn.tryCatchBlocks.clear();
        if (mn.visibleLocalVariableAnnotations != null) mn.visibleLocalVariableAnnotations.clear();
        if (mn.invisibleLocalVariableAnnotations != null) mn.invisibleLocalVariableAnnotations.clear();
    }
}
