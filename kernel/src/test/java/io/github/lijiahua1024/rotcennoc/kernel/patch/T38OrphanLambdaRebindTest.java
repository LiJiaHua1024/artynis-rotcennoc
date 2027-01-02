package io.github.lijiahua1024.rotcennoc.kernel.patch;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Permanent regression tests for Task 38 (Q0462): orphan Forge-added synthetic lambdas whose host
 * method was not marked replaced in manifest.json.
 */
class T38OrphanLambdaRebindTest {
    private static final Handle LMF_BSM = new Handle(
            Opcodes.H_INVOKESTATIC,
            "java/lang/invoke/LambdaMetafactory",
            "metafactory",
            "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;Ljava/lang/invoke/MethodType;"
                    + "Ljava/lang/invoke/MethodType;Ljava/lang/invoke/MethodHandle;Ljava/lang/invoke/MethodType;)"
                    + "Ljava/lang/invoke/CallSite;",
            false
    );

    @Test
    void rebindsOrphanAddedLambdaToMatchingVanillaSyntheticLambda() {
        ClassNode target = buildHostAndLambdaClass("net/minecraft/class_4519", "method_36074", "method_36078", 1, false);
        ClassNode forge = buildHostAndLambdaClass("net/minecraft/class_4519", "method_36074", "lambda$turnMethodIntoConsumer$3", 42, true);
        // Simulate step 8 having already added Forge's lambda as a dead method
        MethodNode addedCopy = new MethodNode(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_SYNTHETIC,
                "lambda$turnMethodIntoConsumer$3", "(Ljava/lang/Object;)I", null, null);
        forge.methods.get(1).accept(addedCopy);
        target.methods.add(addedCopy);

        List<PatchManifest.MethodEntry> entries = List.of(
                new PatchManifest.MethodEntry(
                        "lambda$turnMethodIntoConsumer$3",
                        "lambda$turnMethodIntoConsumer$3",
                        "(Ljava/lang/Object;)I",
                        "(Ljava/lang/Object;)I",
                        "method",
                        "add",
                        "patch"
                )
        );
        Set<String> handled = new HashSet<>(List.of("lambda$turnMethodIntoConsumer$3(Ljava/lang/Object;)I"));

        boolean changed = PatchEngine.rebindOrphanAddedLambdas(
                target, forge, entries, handled, Collections.emptySet(), Collections.emptySet());
        assertTrue(changed);

        MethodNode rebound = PatchEngine.findMethod(target, "method_36078", "(Ljava/lang/Object;)I");
        assertNotNull(rebound);
        // Should now invoke the copied nested helper rather than returning vanilla constant 1
        boolean callsNestedHelper = false;
        for (var insn = rebound.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof MethodInsnNode min && min.name.equals("artynis$forge$lambda$nested$0")) {
                callsNestedHelper = true;
            }
        }
        assertTrue(callsNestedHelper, "Expected rebound vanilla lambda to invoke copied nested Forge helper");
        assertNotNull(PatchEngine.findMethod(target, "artynis$forge$lambda$nested$0", "()I"));
    }

    @Test
    void skipsOrphanLambdaWhenHostIsManagedByHandwrittenPatchMixin() {
        ClassNode target = buildHostAndLambdaClass("net/minecraft/class_1309", "method_18403", "method_18404", 1, false);
        ClassNode forge = buildHostAndLambdaClass("net/minecraft/class_1309", "method_18403", "lambda$stopSleeping$11", 99, false);

        List<PatchManifest.MethodEntry> entries = List.of(
                new PatchManifest.MethodEntry(
                        "lambda$stopSleeping$11",
                        "lambda$stopSleeping$11",
                        "(Ljava/lang/Object;)I",
                        "(Ljava/lang/Object;)I",
                        "method",
                        "add",
                        "patch"
                )
        );
        Set<String> handled = new HashSet<>(List.of("lambda$stopSleeping$11(Ljava/lang/Object;)I"));
        Set<String> handwritten = Set.of("net/minecraft/class_1309#method_18403()Ljava/util/function/ToIntFunction;");

        boolean changed = PatchEngine.rebindOrphanAddedLambdas(
                target, forge, entries, handled, Collections.emptySet(), handwritten);
        assertFalse(changed);

        MethodNode vanillaLambda = PatchEngine.findMethod(target, "method_18404", "(Ljava/lang/Object;)I");
        assertNotNull(vanillaLambda);
        IntInsnNode push = (IntInsnNode) vanillaLambda.instructions.getFirst();
        assertEquals(1, push.operand);
    }

    @Test
    void skipsOrphanLambdaWhenVanillaDescriptorDiffers() {
        ClassNode target = buildHostAndLambdaClass("net/minecraft/class_7782", "<clinit>", "method_49078", 1, false);
        ClassNode forge = new ClassNode();
        forge.name = "net/minecraft/class_7782";
        MethodNode host = new MethodNode(Opcodes.ACC_STATIC, "<clinit>", "()Ljava/util/function/ToIntFunction;", null, null);
        host.instructions.add(new InvokeDynamicInsnNode(
                "applyAsInt", "()Ljava/util/function/ToIntFunction;", LMF_BSM,
                Type.getMethodType("(Ljava/lang/Object;)I"),
                new Handle(Opcodes.H_INVOKESTATIC, forge.name, "lambda$static$0", "(Ljava/lang/String;)I", false),
                Type.getMethodType("(Ljava/lang/String;)I")
        ));
        host.instructions.add(new InsnNode(Opcodes.ARETURN));
        forge.methods.add(host);
        MethodNode fLambda = new MethodNode(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_SYNTHETIC,
                "lambda$static$0", "(Ljava/lang/String;)I", null, null);
        fLambda.instructions.add(new IntInsnNode(Opcodes.BIPUSH, 77));
        fLambda.instructions.add(new InsnNode(Opcodes.IRETURN));
        forge.methods.add(fLambda);

        List<PatchManifest.MethodEntry> entries = List.of(
                new PatchManifest.MethodEntry(
                        "lambda$static$0", "lambda$static$0", "(Ljava/lang/String;)I", "(Ljava/lang/String;)I",
                        "method", "add", "patch")
        );
        Set<String> handled = new HashSet<>(List.of("lambda$static$0(Ljava/lang/String;)I"));

        assertFalse(PatchEngine.rebindOrphanAddedLambdas(
                target, forge, entries, handled, Collections.emptySet(), Collections.emptySet()));
    }

    private static ClassNode buildHostAndLambdaClass(
            String clsName, String hostName, String lambdaName, int retVal, boolean withNestedHelper
    ) {
        ClassNode cn = new ClassNode();
        cn.name = clsName;
        MethodNode host = new MethodNode(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                hostName, "()Ljava/util/function/ToIntFunction;", null, null);
        host.instructions.add(new InvokeDynamicInsnNode(
                "applyAsInt", "()Ljava/util/function/ToIntFunction;", LMF_BSM,
                Type.getMethodType("(Ljava/lang/Object;)I"),
                new Handle(Opcodes.H_INVOKESTATIC, clsName, lambdaName, "(Ljava/lang/Object;)I", false),
                Type.getMethodType("(Ljava/lang/Object;)I")
        ));
        host.instructions.add(new InsnNode(Opcodes.ARETURN));
        cn.methods.add(host);

        MethodNode lam = new MethodNode(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_SYNTHETIC,
                lambdaName, "(Ljava/lang/Object;)I", null, null);
        if (withNestedHelper) {
            lam.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, clsName, "lambda$nested$0", "()I", false));
        } else {
            lam.instructions.add(new IntInsnNode(Opcodes.BIPUSH, retVal));
        }
        lam.instructions.add(new InsnNode(Opcodes.IRETURN));
        cn.methods.add(lam);

        if (withNestedHelper) {
            MethodNode nested = new MethodNode(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_SYNTHETIC,
                    "lambda$nested$0", "()I", null, null);
            nested.instructions.add(new IntInsnNode(Opcodes.BIPUSH, retVal));
            nested.instructions.add(new InsnNode(Opcodes.IRETURN));
            cn.methods.add(nested);
        }
        return cn;
    }
}
