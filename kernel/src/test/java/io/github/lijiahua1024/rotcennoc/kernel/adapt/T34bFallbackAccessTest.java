package io.github.lijiahua1024.rotcennoc.kernel.adapt;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class T34bFallbackAccessTest {
    @Test
    void t34b_wholeClassFallbackPreservesForgeAccessAndNestMembers() {
        String targetInter = "com/t34b/fallback/Target";
        String targetDot = targetInter.replace('/', '.');
        String forgeNest = targetInter + "$ForgeNest";

        ClassNode vanilla = new ClassNode();
        vanilla.version = Opcodes.V17;
        vanilla.access = Opcodes.ACC_SUPER;
        vanilla.name = targetInter;
        vanilla.superName = "java/lang/Object";
        vanilla.fields.add(new FieldNode(Opcodes.ACC_PRIVATE, "count", "I", null, null));
        vanilla.methods.add(buildWorkMethod(Opcodes.ACC_PRIVATE));

        ClassNode current = new ClassNode();
        current.version = Opcodes.V17;
        current.access = Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER;
        current.name = targetInter;
        current.superName = "java/lang/Object";
        current.fields.add(new FieldNode(Opcodes.ACC_PUBLIC, "count", "I", null, null));
        current.methods.add(buildWorkMethod(Opcodes.ACC_PUBLIC));
        current.methods.get(0).instructions.insert(new InsnNode(Opcodes.NOP));
        current.nestMembers = new java.util.ArrayList<>(java.util.List.of(forgeNest));

        Map<String, byte[]> vanillaByInter = new HashMap<>();
        vanillaByInter.put(targetInter, toBytes(vanilla));
        Map<String, byte[]> patchedByDot = new HashMap<>();
        patchedByDot.put(targetDot, toBytes(current));

        VanillaFallbackManager manager = new VanillaFallbackManager(
                vanillaByInter, patchedByDot, null, null, null, new AdaptModels.AdaptReport()
        );
        byte[] reverted = manager.tryReactiveFallback(targetDot, new RuntimeException("t34b access probe"), null);
        assertNotNull(reverted, "whole-class fallback must restore vanilla methods without refusing AT-only changes");

        ClassNode restored = new ClassNode();
        new ClassReader(reverted).accept(restored, 0);
        assertEquals(Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, restored.access,
                "class access widening must survive whole-class fallback");
        MethodNode work = restored.methods.stream().filter(m -> "work".equals(m.name)).findFirst().orElseThrow();
        assertEquals(Opcodes.ACC_PUBLIC, work.access & (Opcodes.ACC_PUBLIC | Opcodes.ACC_PRIVATE | Opcodes.ACC_PROTECTED),
                "method access widening must survive whole-class fallback");
        FieldNode count = restored.fields.stream().filter(f -> "count".equals(f.name)).findFirst().orElseThrow();
        assertEquals(Opcodes.ACC_PUBLIC, count.access & (Opcodes.ACC_PUBLIC | Opcodes.ACC_PRIVATE | Opcodes.ACC_PROTECTED),
                "field access widening must survive whole-class fallback");
        assertTrue(restored.nestMembers != null && restored.nestMembers.contains(forgeNest),
                "Forge-added nest member must survive whole-class fallback");
    }

    private static MethodNode buildWorkMethod(int access) {
        MethodNode mn = new MethodNode(Opcodes.ASM9, access, "work", "()V", null, null);
        mn.instructions.add(new InsnNode(Opcodes.RETURN));
        mn.maxStack = 0;
        mn.maxLocals = 1;
        return mn;
    }

    private static byte[] toBytes(ClassNode cn) {
        ClassWriter cw = new ClassWriter(0);
        cn.accept(cw);
        return cw.toByteArray();
    }
}
