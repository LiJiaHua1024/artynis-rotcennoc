package io.github.lijiahua1024.rotcennoc.verifier.mutator;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ForgeMutatorTest {
    private static final String SAMPLE_PATCH = """
            --- a/Example.java
            +++ b/Example.java
            @@ -1,4 +1,5 @@
             class Example {
                 int f(int x) {
            +        x = hookA(x);
                     return x;
                 }
            @@ -10,4 +11,4 @@
                 int g(int y) {
            -        return y + 1;
            +        return hookB(y);
                 }
             }
            """;

    private static final String PATCHED_SOURCE = """
            class Example {
                int f(int x) {
                    x = hookA(x);
                    return x;
                }
                int g(int y) {
                    return hookB(y);
                }
            }
            """;

    @Test
    void reversesOnlySelectedHunk() {
        String revertedFirst = ForgeMutator.reverseUnifiedHunk("t1", PATCHED_SOURCE, SAMPLE_PATCH, 1);
        assertEquals("""
                class Example {
                    int f(int x) {
                        return x;
                    }
                    int g(int y) {
                        return hookB(y);
                    }
                }
                """, revertedFirst);

        String revertedSecond = ForgeMutator.reverseUnifiedHunk("t2", PATCHED_SOURCE, SAMPLE_PATCH, 2);
        assertEquals("""
                class Example {
                    int f(int x) {
                        x = hookA(x);
                        return x;
                    }
                    int g(int y) {
                        return y + 1;
                    }
                }
                """, revertedSecond);
    }

    @Test
    void rejectsOutOfRangeOrUnmatchedHunk() {
        assertThrows(IllegalArgumentException.class,
                () -> ForgeMutator.reverseUnifiedHunk("badIdx", PATCHED_SOURCE, SAMPLE_PATCH, 3));
        assertThrows(IllegalStateException.class,
                () -> ForgeMutator.reverseUnifiedHunk("missing", "class Other {}", SAMPLE_PATCH, 1));
    }

    private static final String MULTI_EDIT_PATCH = """
            --- a/Multi.java
            +++ b/Multi.java
            @@ -1,10 +1,12 @@
             class Multi {
                 int f(int x) {
            +        x = hook1(x);
                     int a = x + 1;
            -        int b = a * 2;
            +        int b = hook2(a);
                     int c = b + 3;
            +        c = hook3(c);
                     return c;
                 }
             }
            """;

    private static final String MULTI_PATCHED_SOURCE = """
            class Multi {
                int f(int x) {
                    x = hook1(x);
                    int a = x + 1;
                    int b = hook2(a);
                    int c = b + 3;
                    c = hook3(c);
                    return c;
                }
            }
            """;

    @Test
    void reversesOnlySingleEditInsideMultiEditHunk() {
        ForgeMutator.ReverseEditResult r1 = ForgeMutator.reverseUnifiedEditDetailed(
                "e1", MULTI_PATCHED_SOURCE, MULTI_EDIT_PATCH, 1, 1, null);
        assertEquals("""
                class Multi {
                    int f(int x) {
                        int a = x + 1;
                        int b = hook2(a);
                        int c = b + 3;
                        c = hook3(c);
                        return c;
                    }
                }
                """, r1.mutatedSource());
        assertEquals(java.util.List.of("        x = hook1(x);"), r1.removedForgeLines());
        assertEquals(java.util.List.of(), r1.restoredVanillaLines());

        ForgeMutator.ReverseEditResult r2 = ForgeMutator.reverseUnifiedEditDetailed(
                "e2", MULTI_PATCHED_SOURCE, MULTI_EDIT_PATCH, 1, 2, null);
        assertEquals("""
                class Multi {
                    int f(int x) {
                        x = hook1(x);
                        int a = x + 1;
                        int b = a * 2;
                        int c = b + 3;
                        c = hook3(c);
                        return c;
                    }
                }
                """, r2.mutatedSource());
        assertEquals(java.util.List.of("        int b = hook2(a);"), r2.removedForgeLines());
        assertEquals(java.util.List.of("        int b = a * 2;"), r2.restoredVanillaLines());

        ForgeMutator.ReverseEditResult r3 = ForgeMutator.reverseUnifiedEditDetailed(
                "e3", MULTI_PATCHED_SOURCE, MULTI_EDIT_PATCH, 1, 3, null);
        assertEquals("""
                class Multi {
                    int f(int x) {
                        x = hook1(x);
                        int a = x + 1;
                        int b = hook2(a);
                        int c = b + 3;
                        return c;
                    }
                }
                """, r3.mutatedSource());
    }

    @Test
    void disambiguatesDuplicateHunkByExpectedLine() {
        String patch = """
                --- a/Dup.java
                +++ b/Dup.java
                @@ -10,3 +10,4 @@
                     void m() {
                +        hook();
                         work();
                     }
                """;
        String source = """
                class Dup {
                    void m() {
                        hook();
                        work();
                    }
                    void filler1() {}
                    void filler2() {}
                    void filler3() {}
                    void filler4() {}
                    void m() {
                        hook();
                        work();
                    }
                }
                """;
        String rev = ForgeMutator.reverseUnifiedEdit("dup", source, patch, 1, 1, 11);
        assertEquals("""
                class Dup {
                    void m() {
                        hook();
                        work();
                    }
                    void filler1() {}
                    void filler2() {}
                    void filler3() {}
                    void filler4() {}
                    void m() {
                        work();
                    }
                }
                """, rev);
    }

    @Test
    void rejectsOutOfRangeEditIndexAndCategorizesCompileErrors() {
        assertThrows(IllegalArgumentException.class,
                () -> ForgeMutator.reverseUnifiedEdit("badEdit", MULTI_PATCHED_SOURCE, MULTI_EDIT_PATCH, 1, 4, null));
        assertThrows(IllegalArgumentException.class,
                () -> ForgeMutator.reverseUnifiedEdit("badHunk", MULTI_PATCHED_SOURCE, MULTI_EDIT_PATCH, 2, 1, null));
        assertEquals("missing_symbol_variable",
                AutoRevertGenerator.categorizeCompileErrors(java.util.List.of("line 100: cannot find symbol\n  symbol:   variable exp")));
        assertEquals("type_or_signature_mismatch",
                AutoRevertGenerator.categorizeCompileErrors(java.util.List.of("line 40: incompatible types: LootPool[] cannot be converted to List<LootPool>")));
        assertEquals("syntax_or_brace_mismatch",
                AutoRevertGenerator.categorizeCompileErrors(java.util.List.of("line 80: 'else' without 'if'")));
    }

    @Test
    void forgeAtOverlayWidensInnerClassAndOuterInnerClassesAttribute() {
        String cfg = """
                # Forge AT sample
                public net.minecraft.util.ExtraCodecs$EitherCodec # widens inner class
                public-f net.minecraft.util.ExtraCodecs f_12345_
                protected net.minecraft.util.ExtraCodecs m_99999_(I)V
                """;
        var rules = ForgeAtOverlay.parseRules(cfg);
        assertEquals(3, rules.size());
        var grouped = ForgeAtOverlay.groupByAffectedClass(rules);
        assertEquals(java.util.Set.of(
                "net/minecraft/util/ExtraCodecs$EitherCodec",
                "net/minecraft/util/ExtraCodecs"
        ), grouped.keySet());

        org.objectweb.asm.tree.ClassNode outer = new org.objectweb.asm.tree.ClassNode();
        outer.version = org.objectweb.asm.Opcodes.V17;
        outer.access = org.objectweb.asm.Opcodes.ACC_PUBLIC;
        outer.name = "net/minecraft/util/ExtraCodecs";
        outer.superName = "java/lang/Object";
        outer.innerClasses.add(new org.objectweb.asm.tree.InnerClassNode(
                "net/minecraft/util/ExtraCodecs$EitherCodec",
                "net/minecraft/util/ExtraCodecs",
                "EitherCodec",
                org.objectweb.asm.Opcodes.ACC_PRIVATE | org.objectweb.asm.Opcodes.ACC_STATIC | org.objectweb.asm.Opcodes.ACC_FINAL
        ));
        outer.fields.add(new org.objectweb.asm.tree.FieldNode(
                org.objectweb.asm.Opcodes.ACC_PRIVATE | org.objectweb.asm.Opcodes.ACC_FINAL,
                "f_12345_", "I", null, null));
        outer.methods.add(new org.objectweb.asm.tree.MethodNode(
                org.objectweb.asm.Opcodes.ACC_PRIVATE,
                "m_99999_", "(I)V", null, null));

        org.objectweb.asm.ClassWriter cw = new org.objectweb.asm.ClassWriter(0);
        outer.accept(cw);
        byte[] transformed = ForgeAtOverlay.applyRulesToClassBytes(cw.toByteArray(), grouped.get("net/minecraft/util/ExtraCodecs"));
        org.objectweb.asm.tree.ClassNode outNode = new org.objectweb.asm.tree.ClassNode();
        new org.objectweb.asm.ClassReader(transformed).accept(outNode, 0);

        int innerAcc = outNode.innerClasses.get(0).access;
        assertEquals(
                org.objectweb.asm.Opcodes.ACC_PUBLIC | org.objectweb.asm.Opcodes.ACC_STATIC | org.objectweb.asm.Opcodes.ACC_FINAL,
                innerAcc
        );
        assertEquals(org.objectweb.asm.Opcodes.ACC_PUBLIC, outNode.fields.get(0).access);
        assertEquals(org.objectweb.asm.Opcodes.ACC_PROTECTED, outNode.methods.get(0).access);
    }

    @Test
    void insertsBlankControlLineInsideMethodAndAfterTypeDeclaration() {
        String source = "public class Example {\n"
                + "    public int f(int x) {\n"
                + "        return x + 1;\n"
                + "    }\n"
                + "    public int g(int y) {\n"
                + "        return y;\n"
                + "    }\n"
                + "}\n";
        String edited = ForgeMutator.insertBlankLineInMethod(source, "f");
        assertEquals("public class Example {\n"
                + "    public int f(int x) {\n"
                + "\n"
                + "        return x + 1;\n"
                + "    }\n"
                + "    public int g(int y) {\n"
                + "        return y;\n"
                + "    }\n"
                + "}\n", edited);
        assertEquals(null, ForgeMutator.insertBlankLineInMethod(source, "missing"));
        String fallback = ForgeMutator.insertBlankLineAfterTypeDeclaration(source);
        assertEquals("public class Example {\n"
                + "\n"
                + "    public int f(int x) {\n"
                + "        return x + 1;\n"
                + "    }\n"
                + "    public int g(int y) {\n"
                + "        return y;\n"
                + "    }\n"
                + "}\n", fallback);

        String multiLineClass = "public class Multi\n"
                + "        extends Object\n"
                + "        implements Runnable {\n"
                + "    public void run() {}\n"
                + "}\n";
        assertEquals("public class Multi\n"
                + "        extends Object\n"
                + "        implements Runnable {\n"
                + "\n"
                + "    public void run() {}\n"
                + "}\n", ForgeMutator.insertBlankLineAfterTypeDeclaration(multiLineClass));
    }

    @Test
    void insertsBlankControlLineInScopedInnerClassMethod() {
        String source = "public class Outer {\n"
                + "    static class First {\n"
                + "        public int getOffer(int x) {\n"
                + "            return x + 1;\n"
                + "        }\n"
                + "    }\n"
                + "    static class Second {\n"
                + "        static class Deep {\n"
                + "            public int getOffer(int x) {\n"
                + "                return x + 2;\n"
                + "            }\n"
                + "        }\n"
                + "        public int getOffer(int x) {\n"
                + "            return x + 3;\n"
                + "        }\n"
                + "    }\n"
                + "}\n";
        String editedSecond = ForgeMutator.insertBlankLineInMethod(source, "getOffer", "Second$Deep");
        assertEquals("public class Outer {\n"
                + "    static class First {\n"
                + "        public int getOffer(int x) {\n"
                + "            return x + 1;\n"
                + "        }\n"
                + "    }\n"
                + "    static class Second {\n"
                + "        static class Deep {\n"
                + "            public int getOffer(int x) {\n"
                + "\n"
                + "                return x + 2;\n"
                + "            }\n"
                + "        }\n"
                + "        public int getOffer(int x) {\n"
                + "            return x + 3;\n"
                + "        }\n"
                + "    }\n"
                + "}\n", editedSecond);
        assertEquals(null, ForgeMutator.insertBlankLineInMethod(source, "missing", "First"));
        assertEquals(null, ForgeMutator.insertBlankLineInMethod(source, "getOffer", "1"));
    }

    @Test
    void stripDebugInfoRemovesSourceAndLineNumbersButKeepsBehaviorDigest() throws Exception {
        byte[] original;
        try (java.io.InputStream is = ForgeMutatorTest.class.getResourceAsStream("ForgeMutatorTest.class")) {
            original = is.readAllBytes();
        }
        byte[] stripped = ForgeMutator.stripDebugInfo(original);
        java.util.concurrent.atomic.AtomicBoolean sawSource = new java.util.concurrent.atomic.AtomicBoolean();
        java.util.concurrent.atomic.AtomicBoolean sawLine = new java.util.concurrent.atomic.AtomicBoolean();
        new org.objectweb.asm.ClassReader(stripped).accept(
                new org.objectweb.asm.ClassVisitor(org.objectweb.asm.Opcodes.ASM9) {
                    @Override
                    public void visitSource(String source, String debug) {
                        sawSource.set(true);
                    }

                    @Override
                    public org.objectweb.asm.MethodVisitor visitMethod(int access, String name, String descriptor,
                                                                       String signature, String[] exceptions) {
                        return new org.objectweb.asm.MethodVisitor(org.objectweb.asm.Opcodes.ASM9) {
                            @Override
                            public void visitLineNumber(int line, org.objectweb.asm.Label start) {
                                sawLine.set(true);
                            }
                        };
                    }
                }, 0);
        assertEquals(false, sawSource.get());
        assertEquals(false, sawLine.get());
        assertEquals(
                io.github.lijiahua1024.rotcennoc.verifier.agent.BytecodeUtils.classBehaviorDigest(original),
                io.github.lijiahua1024.rotcennoc.verifier.agent.BytecodeUtils.classBehaviorDigest(stripped)
        );
    }
}
