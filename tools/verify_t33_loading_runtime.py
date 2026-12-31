"""Task 33 Loading Order Runtime Verifier (KnotServer headless probes)."""

from __future__ import annotations

import json
import os
import shutil
import subprocess
import sys
import threading
import time
from pathlib import Path

from dump_real_forge_classes import find_jar
from env_utils import (
    default_low_priority,
    default_max_threads,
    java17_exe,
    javac17_exe,
    jvm_thread_limit_args,
    run_subprocess,
)
from verify_fabric_api import get_fabric_classpath

ROOT = Path(__file__).resolve().parent.parent
CACHE = ROOT / ".cache"
OUT_ANALYSIS = CACHE / "analysis"
OUT_LOGS = CACHE / "logs" / "t33-loading"
BUILD_DIR = CACHE / "tools-build" / "t33-loading-runtime"
JARS_DIR = BUILD_DIR / "jars"

FABRIC_API_JAR = CACHE / "downloads" / "fabric-api-0.92.13+1.20.1.jar"
FORGE_UNIV_JAR = CACHE / "downloads" / "forge-1.20.1-47.4.32-universal.jar"
KERNEL_JAR = ROOT / "kernel" / "build" / "libs" / "artynis-rotcennoc-kernel-0.1.0.jar"
PATCHES_JAR = ROOT / "patches" / "build" / "libs" / "artynis-rotcennoc-patches-0.1.0.jar"

BUILDER_JAVA_SRC = 'import org.objectweb.asm.*;\n\nimport java.io.*;\nimport java.nio.charset.StandardCharsets;\nimport java.nio.file.*;\nimport java.util.*;\nimport java.util.zip.*;\n\npublic final class T33LoadingProbeJarBuilder implements Opcodes {\n    public static void main(String[] args) throws Exception {\n        Path outDir = Paths.get(args[0]);\n        Path fmlcoreJar = Paths.get(args[1]);\n        Path forgeUnivJar = Paths.get(args[2]);\n        Files.createDirectories(outDir);\n        buildScenarioD1Jars(outDir);\n        buildScenarioD3Jars(outDir);\n        buildScenarioCleanAndD4Jars(outDir, fmlcoreJar, forgeUnivJar);\n    }\n\n    private static void putUtf8(ZipOutputStream zos, String name, String content) throws IOException {\n        ZipEntry ze = new ZipEntry(name);\n        ze.setTime(0L);\n        zos.putNextEntry(ze);\n        zos.write(content.getBytes(StandardCharsets.UTF_8));\n        zos.closeEntry();\n    }\n\n    private static void putBytes(ZipOutputStream zos, String name, byte[] bytes) throws IOException {\n        ZipEntry ze = new ZipEntry(name);\n        ze.setTime(0L);\n        zos.putNextEntry(ze);\n        zos.write(bytes);\n        zos.closeEntry();\n    }\n\n    private static void emitAppendSeqProp(MethodVisitor mv, String token) {\n        mv.visitLdcInsn("t33.rt1.seq");\n        mv.visitLdcInsn("");\n        mv.visitMethodInsn(INVOKESTATIC, "java/lang/System", "getProperty", "(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;", false);\n        mv.visitVarInsn(ASTORE, 1);\n        Label nonEmpty = new Label();\n        Label doneJoin = new Label();\n        mv.visitVarInsn(ALOAD, 1);\n        mv.visitMethodInsn(INVOKEVIRTUAL, "java/lang/String", "isEmpty", "()Z", false);\n        mv.visitJumpInsn(IFEQ, nonEmpty);\n        mv.visitLdcInsn(token);\n        mv.visitJumpInsn(GOTO, doneJoin);\n        mv.visitLabel(nonEmpty);\n        mv.visitVarInsn(ALOAD, 1);\n        mv.visitLdcInsn("," + token);\n        mv.visitMethodInsn(INVOKEVIRTUAL, "java/lang/String", "concat", "(Ljava/lang/String;)Ljava/lang/String;", false);\n        mv.visitLabel(doneJoin);\n        mv.visitVarInsn(ASTORE, 2);\n        mv.visitLdcInsn("t33.rt1.seq");\n        mv.visitVarInsn(ALOAD, 2);\n        mv.visitMethodInsn(INVOKESTATIC, "java/lang/System", "setProperty", "(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;", false);\n        mv.visitInsn(POP);\n    }\n\n    private static void buildScenarioD1Jars(Path outDir) throws Exception {\n        String markerItf = "com/t33loading/rt1/T33ForgeBlockPosMarker";\n        ClassWriter mcw = new ClassWriter(ClassWriter.COMPUTE_MAXS);\n        mcw.visit(V17, ACC_PUBLIC | ACC_INTERFACE | ACC_ABSTRACT, markerItf, null, "java/lang/Object", null);\n        mcw.visitEnd();\n        byte[] markerBytes = mcw.toByteArray();\n\n        String earlyPre = "com/t33loading/rt1/EarlyFabricPreLaunch";\n        ClassWriter epCw = new ClassWriter(ClassWriter.COMPUTE_FRAMES);\n        epCw.visit(V17, ACC_PUBLIC | ACC_SUPER, earlyPre, null, "java/lang/Object",\n                new String[]{"net/fabricmc/loader/api/entrypoint/PreLaunchEntrypoint"});\n        MethodVisitor init = epCw.visitMethod(ACC_PUBLIC, "<init>", "()V", null, null);\n        init.visitCode();\n        init.visitVarInsn(ALOAD, 0);\n        init.visitMethodInsn(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);\n        init.visitInsn(RETURN);\n        init.visitMaxs(0, 0);\n        init.visitEnd();\n\n        MethodVisitor onPre = epCw.visitMethod(ACC_PUBLIC, "onPreLaunch", "()V", null, null);\n        onPre.visitCode();\n        emitAppendSeqProp(onPre, "early_fabric");\n        Label tryStart = new Label();\n        Label tryEnd = new Label();\n        Label catchHandler = new Label();\n        Label afterTry = new Label();\n        onPre.visitTryCatchBlock(tryStart, tryEnd, catchHandler, "java/lang/Throwable");\n        onPre.visitLabel(tryStart);\n        onPre.visitLdcInsn("net.minecraft.class_2338");\n        onPre.visitInsn(ICONST_0);\n        onPre.visitLdcInsn(Type.getType("L" + earlyPre + ";"));\n        onPre.visitMethodInsn(INVOKEVIRTUAL, "java/lang/Class", "getClassLoader", "()Ljava/lang/ClassLoader;", false);\n        onPre.visitMethodInsn(INVOKESTATIC, "java/lang/Class", "forName", "(Ljava/lang/String;ZLjava/lang/ClassLoader;)Ljava/lang/Class;", false);\n        onPre.visitInsn(POP);\n        onPre.visitLabel(tryEnd);\n        onPre.visitJumpInsn(GOTO, afterTry);\n        onPre.visitLabel(catchHandler);\n        onPre.visitVarInsn(ASTORE, 3);\n        onPre.visitTypeInsn(NEW, "java/lang/RuntimeException");\n        onPre.visitInsn(DUP);\n        onPre.visitVarInsn(ALOAD, 3);\n        onPre.visitMethodInsn(INVOKESPECIAL, "java/lang/RuntimeException", "<init>", "(Ljava/lang/Throwable;)V", false);\n        onPre.visitInsn(ATHROW);\n        onPre.visitLabel(afterTry);\n        onPre.visitInsn(RETURN);\n        onPre.visitMaxs(0, 0);\n        onPre.visitEnd();\n        epCw.visitEnd();\n\n        byte[] helperBytes = buildRuntimeProbeHelperClass();\n\n        String earlyMain = "com/t33loading/rt1/EarlyFabricMain";\n        ClassWriter emCw = new ClassWriter(ClassWriter.COMPUTE_FRAMES);\n        emCw.visit(V17, ACC_PUBLIC | ACC_SUPER, earlyMain, null, "java/lang/Object",\n                new String[]{"net/fabricmc/api/ModInitializer"});\n        MethodVisitor emInit = emCw.visitMethod(ACC_PUBLIC, "<init>", "()V", null, null);\n        emInit.visitCode();\n        emInit.visitVarInsn(ALOAD, 0);\n        emInit.visitMethodInsn(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);\n        emInit.visitInsn(RETURN);\n        emInit.visitMaxs(0, 0);\n        emInit.visitEnd();\n\n        MethodVisitor onInit = emCw.visitMethod(ACC_PUBLIC, "onInitialize", "()V", null, null);\n        onInit.visitCode();\n        onInit.visitMethodInsn(INVOKESTATIC, "com/t33loading/probe/T33ProbeHelper", "finishD1", "()V", false);\n        onInit.visitInsn(RETURN);\n        onInit.visitMaxs(0, 0);\n        onInit.visitEnd();\n        emCw.visitEnd();\n\n        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(outDir.resolve("aaa_t33_loading_early_fabric.jar")))) {\n            putUtf8(zos, "fabric.mod.json",\n                    "{\\n"\n                    + "  \\"schemaVersion\\": 1,\\n"\n                    + "  \\"id\\": \\"aaa_t33_loading_early_fabric\\",\\n"\n                    + "  \\"version\\": \\"0.1.0\\",\\n"\n                    + "  \\"name\\": \\"T33 Loading Early Fabric Probe\\",\\n"\n                    + "  \\"environment\\": \\"*\\",\\n"\n                    + "  \\"entrypoints\\": {\\n"\n                    + "    \\"preLaunch\\": [\\"com.t33loading.rt1.EarlyFabricPreLaunch\\"],\\n"\n                    + "    \\"main\\": [\\"com.t33loading.rt1.EarlyFabricMain\\"]\\n"\n                    + "  }\\n"\n                    + "}\\n");\n            putBytes(zos, markerItf + ".class", markerBytes);\n            putBytes(zos, earlyPre + ".class", epCw.toByteArray());\n            putBytes(zos, earlyMain + ".class", emCw.toByteArray());\n            putBytes(zos, "com/t33loading/probe/T33ProbeHelper.class", helperBytes);\n        }\n\n        String forgeConn = "com/t33loading/rt1/ForgeProbeConnector";\n        ClassWriter fcCw = new ClassWriter(ClassWriter.COMPUTE_FRAMES);\n        fcCw.visit(V17, ACC_PUBLIC | ACC_SUPER, forgeConn, null, "java/lang/Object",\n                new String[]{"org/spongepowered/asm/mixin/connect/IMixinConnector"});\n        MethodVisitor fcInit = fcCw.visitMethod(ACC_PUBLIC, "<init>", "()V", null, null);\n        fcInit.visitCode();\n        fcInit.visitVarInsn(ALOAD, 0);\n        fcInit.visitMethodInsn(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);\n        fcInit.visitInsn(RETURN);\n        fcInit.visitMaxs(0, 0);\n        fcInit.visitEnd();\n        MethodVisitor connM = fcCw.visitMethod(ACC_PUBLIC, "connect", "()V", null, null);\n        connM.visitCode();\n        emitAppendSeqProp(connM, "forge_connector");\n        connM.visitInsn(RETURN);\n        connM.visitMaxs(0, 0);\n        connM.visitEnd();\n        fcCw.visitEnd();\n\n        String forgeModCls = "com/t33loading/rt1/T33Rt1ForgeMod";\n        byte[] forgeModBytes = buildAnnotatedForgeModClass(forgeModCls, "t33_loading_forge_mixin");\n\n        String forgeMixinCls = "com/t33loading/rt1/mixin/ForgeBlockPosMixin";\n        ClassWriter fmCw = new ClassWriter(ClassWriter.COMPUTE_MAXS);\n        fmCw.visit(V17, ACC_PUBLIC | ACC_ABSTRACT | ACC_SUPER, forgeMixinCls, null, "java/lang/Object",\n                new String[]{markerItf});\n        AnnotationVisitor av = fmCw.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", false);\n        AnnotationVisitor valArr = av.visitArray("value");\n        valArr.visit(null, Type.getType("Lnet/minecraft/core/BlockPos;"));\n        valArr.visitEnd();\n        av.visitEnd();\n        MethodVisitor fmInit = fmCw.visitMethod(ACC_PUBLIC, "<init>", "()V", null, null);\n        fmInit.visitCode();\n        fmInit.visitVarInsn(ALOAD, 0);\n        fmInit.visitMethodInsn(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);\n        fmInit.visitInsn(RETURN);\n        fmInit.visitMaxs(1, 1);\n        fmInit.visitEnd();\n        fmCw.visitEnd();\n\n        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(outDir.resolve("zzz_t33_loading_forge_mixin.jar")))) {\n            putUtf8(zos, "META-INF/MANIFEST.MF",\n                    "Manifest-Version: 1.0\\r\\nMixinConnector: com.t33loading.rt1.ForgeProbeConnector\\r\\nMixinConfigs: t33_loading_forge.mixins.json\\r\\n\\r\\n");\n            putUtf8(zos, "META-INF/mods.toml",\n                    "modLoader=\\"javafml\\"\\n"\n                    + "loaderVersion=\\"[47,)\\"\\n"\n                    + "license=\\"LGPL-2.1-only\\"\\n"\n                    + "[[mods]]\\n"\n                    + "modId=\\"t33_loading_forge_mixin\\"\\n"\n                    + "version=\\"0.1.0\\"\\n"\n                    + "displayName=\\"T33 Loading Forge Mixin Probe\\"\\n");\n            putUtf8(zos, "t33_loading_forge.mixins.json",\n                    "{\\n"\n                    + "  \\"required\\": true,\\n"\n                    + "  \\"minVersion\\": \\"0.8\\",\\n"\n                    + "  \\"package\\": \\"com.t33loading.rt1.mixin\\",\\n"\n                    + "  \\"compatibilityLevel\\": \\"JAVA_17\\",\\n"\n                    + "  \\"mixins\\": [\\"ForgeBlockPosMixin\\"]\\n"\n                    + "}\\n");\n            putBytes(zos, forgeConn + ".class", fcCw.toByteArray());\n            putBytes(zos, forgeModCls + ".class", forgeModBytes);\n            putBytes(zos, forgeMixinCls + ".class", fmCw.toByteArray());\n        }\n    }\n\n    private static void buildScenarioD3Jars(Path outDir) throws Exception {\n        ClassWriter secCw = new ClassWriter(ClassWriter.COMPUTE_MAXS);\n        secCw.visit(V17, ACC_PUBLIC | ACC_SUPER, "com/t33loading/rt3/PreLangSecret", null, "java/lang/Object", null);\n        secCw.visitField(ACC_PRIVATE | ACC_STATIC, "secretValue", "I", null, 77).visitEnd();\n        MethodVisitor sInit = secCw.visitMethod(ACC_PUBLIC, "<init>", "()V", null, null);\n        sInit.visitCode();\n        sInit.visitVarInsn(ALOAD, 0);\n        sInit.visitMethodInsn(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);\n        sInit.visitInsn(RETURN);\n        sInit.visitMaxs(1, 1);\n        sInit.visitEnd();\n        secCw.visitEnd();\n\n        ClassWriter callCw = new ClassWriter(ClassWriter.COMPUTE_FRAMES);\n        callCw.visit(V17, ACC_PUBLIC | ACC_SUPER, "com/t33loading/rt3/PreLangEntityCaller", null, "java/lang/Object", null);\n        MethodVisitor cInit = callCw.visitMethod(ACC_PUBLIC, "<init>", "()V", null, null);\n        cInit.visitCode();\n        cInit.visitVarInsn(ALOAD, 0);\n        cInit.visitMethodInsn(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);\n        cInit.visitInsn(RETURN);\n        cInit.visitMaxs(0, 0);\n        cInit.visitEnd();\n\n        MethodVisitor cmv = callCw.visitMethod(\n                ACC_PUBLIC | ACC_STATIC,\n                "callIsInvisible",\n                "(Lcom/t33loading/rt3/ModEntitySub;)Z",\n                null,\n                null\n        );\n        cmv.visitCode();\n        Label nonNull = new Label();\n        cmv.visitVarInsn(ALOAD, 0);\n        cmv.visitJumpInsn(IFNONNULL, nonNull);\n        cmv.visitInsn(ICONST_0);\n        cmv.visitInsn(IRETURN);\n        cmv.visitLabel(nonNull);\n        cmv.visitVarInsn(ALOAD, 0);\n        cmv.visitMethodInsn(INVOKEVIRTUAL, "com/t33loading/rt3/ModEntitySub", "m_20145_", "()Z", false);\n        cmv.visitInsn(IRETURN);\n        cmv.visitMaxs(0, 0);\n        cmv.visitEnd();\n        callCw.visitEnd();\n\n        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(outDir.resolve("aaa_t33_prelang_lib.jar")))) {\n            putUtf8(zos, "META-INF/MANIFEST.MF", "Manifest-Version: 1.0\\r\\nFMLModType: LIBRARY\\r\\n\\r\\n");\n            putBytes(zos, "com/t33loading/rt3/PreLangSecret.class", secCw.toByteArray());\n            putBytes(zos, "com/t33loading/rt3/PreLangEntityCaller.class", callCw.toByteArray());\n        }\n\n        ClassWriter lpCw = new ClassWriter(ClassWriter.COMPUTE_MAXS);\n        lpCw.visit(V17, ACC_PUBLIC | ACC_SUPER, "com/t33loading/rt3/DummyLangProviderRef", null, "java/lang/Object", null);\n        MethodVisitor lpMv = lpCw.visitMethod(ACC_PUBLIC | ACC_STATIC, "touch", "()Ljava/lang/Class;", null, null);\n        lpMv.visitCode();\n        lpMv.visitLdcInsn(Type.getType("Lcom/t33loading/rt3/PreLangSecret;"));\n        lpMv.visitInsn(ARETURN);\n        lpMv.visitMaxs(1, 0);\n        lpMv.visitEnd();\n        lpCw.visitEnd();\n\n        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(outDir.resolve("mmm_t33_lang_provider.jar")))) {\n            putUtf8(zos, "META-INF/MANIFEST.MF", "Manifest-Version: 1.0\\r\\nFMLModType: LANGPROVIDER\\r\\n\\r\\n");\n            putBytes(zos, "com/t33loading/rt3/DummyLangProviderRef.class", lpCw.toByteArray());\n        }\n\n        ClassWriter subCw = new ClassWriter(ClassWriter.COMPUTE_MAXS);\n        subCw.visit(V17, ACC_PUBLIC | ACC_ABSTRACT | ACC_SUPER,\n                "com/t33loading/rt3/ModEntitySub", null, "net/minecraft/world/entity/Entity", null);\n        subCw.visitEnd();\n\n        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(outDir.resolve("zzz_t33_forge_mod.jar")))) {\n            putUtf8(zos, "META-INF/MANIFEST.MF", "Manifest-Version: 1.0\\r\\n\\r\\n");\n            putUtf8(zos, "META-INF/mods.toml",\n                    "modLoader=\\"javafml\\"\\n"\n                    + "loaderVersion=\\"[47,)\\"\\n"\n                    + "license=\\"LGPL-2.1-only\\"\\n"\n                    + "[[mods]]\\n"\n                    + "modId=\\"t33_loading_rt3_mod\\"\\n"\n                    + "version=\\"0.1.0\\"\\n"\n                    + "displayName=\\"T33 Loading RT3 Mod\\"\\n");\n            putUtf8(zos, "META-INF/accesstransformer.cfg",\n                    "public com.t33loading.rt3.PreLangSecret secretValue\\n");\n            putBytes(zos, "com/t33loading/rt3/ModEntitySub.class", subCw.toByteArray());\n            putBytes(zos, "com/t33loading/rt3/T33Rt3ForgeMod.class",\n                    buildAnnotatedForgeModClass("com/t33loading/rt3/T33Rt3ForgeMod", "t33_loading_rt3_mod"));\n        }\n\n        String probeMain = "com/t33loading/rt3/Rt3FabricMain";\n        ClassWriter pmCw = new ClassWriter(ClassWriter.COMPUTE_MAXS);\n        pmCw.visit(V17, ACC_PUBLIC | ACC_SUPER, probeMain, null, "java/lang/Object",\n                new String[]{"net/fabricmc/api/ModInitializer"});\n        MethodVisitor pmInit = pmCw.visitMethod(ACC_PUBLIC, "<init>", "()V", null, null);\n        pmInit.visitCode();\n        pmInit.visitVarInsn(ALOAD, 0);\n        pmInit.visitMethodInsn(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);\n        pmInit.visitInsn(RETURN);\n        pmInit.visitMaxs(1, 1);\n        pmInit.visitEnd();\n        MethodVisitor pmOn = pmCw.visitMethod(ACC_PUBLIC, "onInitialize", "()V", null, null);\n        pmOn.visitCode();\n        pmOn.visitMethodInsn(INVOKESTATIC, "com/t33loading/probe/T33ProbeHelper", "finishD3", "()V", false);\n        pmOn.visitInsn(RETURN);\n        pmOn.visitMaxs(0, 0);\n        pmOn.visitEnd();\n        pmCw.visitEnd();\n\n        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(outDir.resolve("zzz_t33_rt3_probe_fabric.jar")))) {\n            putUtf8(zos, "fabric.mod.json",\n                    "{\\n"\n                    + "  \\"schemaVersion\\": 1,\\n"\n                    + "  \\"id\\": \\"t33_loading_rt3_probe\\",\\n"\n                    + "  \\"version\\": \\"0.1.0\\",\\n"\n                    + "  \\"name\\": \\"T33 Loading RT3 Fabric Probe\\",\\n"\n                    + "  \\"environment\\": \\"*\\",\\n"\n                    + "  \\"entrypoints\\": {\\n"\n                    + "    \\"main\\": [\\"com.t33loading.rt3.Rt3FabricMain\\"]\\n"\n                    + "  }\\n"\n                    + "}\\n");\n            putBytes(zos, probeMain + ".class", pmCw.toByteArray());\n            putBytes(zos, "com/t33loading/probe/T33ProbeHelper.class", buildRuntimeProbeHelperClass());\n        }\n    }\n\n    private static byte[] readZipEntryFromAny(String entryName, Path... jars) throws IOException {\n        for (Path jar : jars) {\n            try (ZipFile zf = new ZipFile(jar.toFile())) {\n                ZipEntry ze = zf.getEntry(entryName);\n                if (ze != null) {\n                    try (InputStream is = zf.getInputStream(ze)) {\n                        return is.readAllBytes();\n                    }\n                }\n            }\n        }\n        throw new IllegalStateException("Entry not found in provided Forge jars: " + entryName);\n    }\n\n    private static void buildScenarioCleanAndD4Jars(Path outDir, Path fmlcoreJar, Path forgeUnivJar) throws Exception {\n        byte[] origConfigEvent = readZipEntryFromAny("net/minecraftforge/fml/config/IConfigEvent.class", fmlcoreJar, forgeUnivJar);\n        ClassReader cr = new ClassReader(origConfigEvent);\n        ClassWriter collidingCw = new ClassWriter(cr, 0);\n        cr.accept(new ClassVisitor(ASM9, collidingCw) {\n            @Override\n            public void visitEnd() {\n                MethodVisitor mv = cv.visitMethod(ACC_PUBLIC | ACC_STATIC, "t33LoadingCleanExtra", "()I", null, null);\n                mv.visitCode();\n                mv.visitIntInsn(SIPUSH, 2026);\n                mv.visitInsn(IRETURN);\n                mv.visitMaxs(1, 0);\n                mv.visitEnd();\n                super.visitEnd();\n            }\n        }, 0);\n\n        String d4Main = "com/t33loading/clean/D4FabricMain";\n        ClassWriter d4Cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);\n        d4Cw.visit(V17, ACC_PUBLIC | ACC_SUPER, d4Main, null, "java/lang/Object",\n                new String[]{"net/fabricmc/api/ModInitializer"});\n        MethodVisitor d4Init = d4Cw.visitMethod(ACC_PUBLIC, "<init>", "()V", null, null);\n        d4Init.visitCode();\n        d4Init.visitVarInsn(ALOAD, 0);\n        d4Init.visitMethodInsn(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);\n        d4Init.visitInsn(RETURN);\n        d4Init.visitMaxs(1, 1);\n        d4Init.visitEnd();\n        MethodVisitor d4On = d4Cw.visitMethod(ACC_PUBLIC, "onInitialize", "()V", null, null);\n        d4On.visitCode();\n        d4On.visitMethodInsn(INVOKESTATIC, "com/t33loading/probe/T33ProbeHelper", "finishD4", "()V", false);\n        d4On.visitInsn(RETURN);\n        d4On.visitMaxs(0, 0);\n        d4On.visitEnd();\n        d4Cw.visitEnd();\n\n        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(outDir.resolve("aaa_t33_d4_fabric.jar")))) {\n            putUtf8(zos, "fabric.mod.json",\n                    "{\\n"\n                    + "  \\"schemaVersion\\": 1,\\n"\n                    + "  \\"id\\": \\"t33_loading_d4_fabric\\",\\n"\n                    + "  \\"version\\": \\"0.1.0\\",\\n"\n                    + "  \\"name\\": \\"T33 Loading D4 Fabric Probe\\",\\n"\n                    + "  \\"environment\\": \\"*\\",\\n"\n                    + "  \\"entrypoints\\": {\\n"\n                    + "    \\"main\\": [\\"com.t33loading.clean.D4FabricMain\\"]\\n"\n                    + "  }\\n"\n                    + "}\\n");\n            putBytes(zos, "net/minecraftforge/fml/config/IConfigEvent.class", collidingCw.toByteArray());\n            putBytes(zos, d4Main + ".class", d4Cw.toByteArray());\n            putBytes(zos, "com/t33loading/probe/T33ProbeHelper.class", buildRuntimeProbeHelperClass());\n        }\n\n        String cleanMain = "com/t33loading/clean/PureCleanFabricMain";\n        ClassWriter cmCw = new ClassWriter(ClassWriter.COMPUTE_MAXS);\n        cmCw.visit(V17, ACC_PUBLIC | ACC_SUPER, cleanMain, null, "java/lang/Object",\n                new String[]{"net/fabricmc/api/ModInitializer"});\n        MethodVisitor cmInit = cmCw.visitMethod(ACC_PUBLIC, "<init>", "()V", null, null);\n        cmInit.visitCode();\n        cmInit.visitVarInsn(ALOAD, 0);\n        cmInit.visitMethodInsn(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);\n        cmInit.visitInsn(RETURN);\n        cmInit.visitMaxs(1, 1);\n        cmInit.visitEnd();\n        MethodVisitor cmOn = cmCw.visitMethod(ACC_PUBLIC, "onInitialize", "()V", null, null);\n        cmOn.visitCode();\n        cmOn.visitMethodInsn(INVOKESTATIC, "com/t33loading/probe/T33ProbeHelper", "finishPureClean", "()V", false);\n        cmOn.visitInsn(RETURN);\n        cmOn.visitMaxs(0, 0);\n        cmOn.visitEnd();\n        cmCw.visitEnd();\n\n        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(outDir.resolve("aaa_t33_pure_clean_fabric.jar")))) {\n            putUtf8(zos, "fabric.mod.json",\n                    "{\\n"\n                    + "  \\"schemaVersion\\": 1,\\n"\n                    + "  \\"id\\": \\"t33_loading_pure_clean_fabric\\",\\n"\n                    + "  \\"version\\": \\"0.1.0\\",\\n"\n                    + "  \\"name\\": \\"T33 Loading Pure Clean Fabric Probe\\",\\n"\n                    + "  \\"environment\\": \\"*\\",\\n"\n                    + "  \\"entrypoints\\": {\\n"\n                    + "    \\"main\\": [\\"com.t33loading.clean.PureCleanFabricMain\\"]\\n"\n                    + "  }\\n"\n                    + "}\\n");\n            putBytes(zos, cleanMain + ".class", cmCw.toByteArray());\n            putBytes(zos, "com/t33loading/probe/T33ProbeHelper.class", buildRuntimeProbeHelperClass());\n        }\n\n        ByteArrayOutputStream jijBaos = new ByteArrayOutputStream();\n        try (ZipOutputStream jzos = new ZipOutputStream(jijBaos)) {\n            putUtf8(jzos, "META-INF/MANIFEST.MF", "Manifest-Version: 1.0\\r\\nFMLModType: GAMELIBRARY\\r\\n\\r\\n");\n            ClassWriter jijCw = new ClassWriter(ClassWriter.COMPUTE_MAXS);\n            jijCw.visit(V17, ACC_PUBLIC | ACC_SUPER, "com/t33loading/clean/JijBaseApi", null, "java/lang/Object", null);\n            MethodVisitor jInit = jijCw.visitMethod(ACC_PUBLIC, "<init>", "()V", null, null);\n            jInit.visitCode();\n            jInit.visitVarInsn(ALOAD, 0);\n            jInit.visitMethodInsn(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);\n            jInit.visitInsn(RETURN);\n            jInit.visitMaxs(1, 1);\n            jInit.visitEnd();\n            jijCw.visitEnd();\n            putBytes(jzos, "com/t33loading/clean/JijBaseApi.class", jijCw.toByteArray());\n        }\n\n        ClassWriter peCw = new ClassWriter(ClassWriter.COMPUTE_MAXS);\n        peCw.visit(V17, ACC_PUBLIC | ACC_SUPER, "com/t33loading/clean/ParentCustomEvent", null,\n                "net/minecraftforge/eventbus/api/Event", null);\n        MethodVisitor peInit = peCw.visitMethod(ACC_PUBLIC, "<init>", "()V", null, null);\n        peInit.visitCode();\n        peInit.visitVarInsn(ALOAD, 0);\n        peInit.visitMethodInsn(INVOKESPECIAL, "net/minecraftforge/eventbus/api/Event", "<init>", "()V", false);\n        peInit.visitInsn(RETURN);\n        peInit.visitMaxs(1, 1);\n        peInit.visitEnd();\n        MethodVisitor peClinit = peCw.visitMethod(ACC_STATIC, "<clinit>", "()V", null, null);\n        peClinit.visitCode();\n        peClinit.visitLdcInsn("t33.clean.event.clinit");\n        peClinit.visitLdcInsn("true");\n        peClinit.visitMethodInsn(INVOKESTATIC, "java/lang/System", "setProperty",\n                "(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;", false);\n        peClinit.visitInsn(POP);\n        peClinit.visitInsn(RETURN);\n        peClinit.visitMaxs(2, 0);\n        peClinit.visitEnd();\n        peCw.visitEnd();\n\n        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(outDir.resolve("zzz_t33_parent_mod.jar")))) {\n            putUtf8(zos, "META-INF/MANIFEST.MF", "Manifest-Version: 1.0\\r\\n\\r\\n");\n            putUtf8(zos, "META-INF/mods.toml",\n                    "modLoader=\\"javafml\\"\\n"\n                    + "loaderVersion=\\"[47,)\\"\\n"\n                    + "license=\\"LGPL-2.1-only\\"\\n"\n                    + "[[mods]]\\n"\n                    + "modId=\\"t33_loading_parent\\"\\n"\n                    + "version=\\"0.1.0\\"\\n"\n                    + "displayName=\\"T33 Loading Parent Mod\\"\\n");\n            putUtf8(zos, "META-INF/jarjar/metadata.json",\n                    "{\\n"\n                    + "  \\"jars\\": [\\n"\n                    + "    {\\n"\n                    + "      \\"identifier\\": { \\"group\\": \\"com.t33loading\\", \\"artifact\\": \\"jij-base-api\\" },\\n"\n                    + "      \\"version\\": { \\"range\\": \\"[0.1.0,)\\", \\"artifactVersion\\": \\"0.1.0\\" },\\n"\n                    + "      \\"path\\": \\"META-INF/jarjar/jij-base-api-0.1.0.jar\\",\\n"\n                    + "      \\"isObfuscated\\": false\\n"\n                    + "    }\\n"\n                    + "  ]\\n"\n                    + "}\\n");\n            putBytes(zos, "META-INF/jarjar/jij-base-api-0.1.0.jar", jijBaos.toByteArray());\n            putBytes(zos, "com/t33loading/clean/ParentCustomEvent.class", peCw.toByteArray());\n            putBytes(zos, "com/t33loading/clean/T33ParentForgeMod.class",\n                    buildAnnotatedForgeModClass("com/t33loading/clean/T33ParentForgeMod", "t33_loading_parent"));\n        }\n\n        ClassWriter ceCw = new ClassWriter(ClassWriter.COMPUTE_MAXS);\n        ceCw.visit(V17, ACC_PUBLIC | ACC_SUPER, "com/t33loading/clean/ChildCustomEvent", null,\n                "com/t33loading/clean/ParentCustomEvent", null);\n        MethodVisitor ceInit = ceCw.visitMethod(ACC_PUBLIC, "<init>", "()V", null, null);\n        ceInit.visitCode();\n        ceInit.visitVarInsn(ALOAD, 0);\n        ceInit.visitMethodInsn(INVOKESPECIAL, "com/t33loading/clean/ParentCustomEvent", "<init>", "()V", false);\n        ceInit.visitInsn(RETURN);\n        ceInit.visitMaxs(1, 1);\n        ceInit.visitEnd();\n        ceCw.visitEnd();\n\n        ClassWriter csCw = new ClassWriter(ClassWriter.COMPUTE_MAXS);\n        csCw.visit(V17, ACC_PUBLIC | ACC_SUPER, "com/t33loading/clean/ChildJijService", null,\n                "com/t33loading/clean/JijBaseApi", null);\n        MethodVisitor csInit = csCw.visitMethod(ACC_PUBLIC, "<init>", "()V", null, null);\n        csInit.visitCode();\n        csInit.visitVarInsn(ALOAD, 0);\n        csInit.visitMethodInsn(INVOKESPECIAL, "com/t33loading/clean/JijBaseApi", "<init>", "()V", false);\n        csInit.visitInsn(RETURN);\n        csInit.visitMaxs(1, 1);\n        csInit.visitEnd();\n        csCw.visitEnd();\n\n        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(outDir.resolve("aaa_t33_child_mod.jar")))) {\n            putUtf8(zos, "META-INF/MANIFEST.MF", "Manifest-Version: 1.0\\r\\n\\r\\n");\n            putUtf8(zos, "META-INF/mods.toml",\n                    "modLoader=\\"javafml\\"\\n"\n                    + "loaderVersion=\\"[47,)\\"\\n"\n                    + "license=\\"LGPL-2.1-only\\"\\n"\n                    + "[[mods]]\\n"\n                    + "modId=\\"t33_loading_child\\"\\n"\n                    + "version=\\"0.1.0\\"\\n"\n                    + "displayName=\\"T33 Loading Child Mod\\"\\n"\n                    + "[[dependencies.t33_loading_child]]\\n"\n                    + "modId=\\"t33_loading_parent\\"\\n"\n                    + "mandatory=true\\n"\n                    + "versionRange=\\"[0.1.0,)\\"\\n"\n                    + "ordering=\\"AFTER\\"\\n"\n                    + "side=\\"BOTH\\"\\n");\n            putBytes(zos, "com/t33loading/clean/ChildCustomEvent.class", ceCw.toByteArray());\n            putBytes(zos, "com/t33loading/clean/ChildJijService.class", csCw.toByteArray());\n            putBytes(zos, "com/t33loading/clean/T33ChildForgeMod.class",\n                    buildAnnotatedForgeModClass("com/t33loading/clean/T33ChildForgeMod", "t33_loading_child"));\n        }\n    }\n\n    private static byte[] buildAnnotatedForgeModClass(String internalName, String modId) {\n        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);\n        cw.visit(V17, ACC_PUBLIC | ACC_SUPER, internalName, null, "java/lang/Object", null);\n        AnnotationVisitor av = cw.visitAnnotation("Lnet/minecraftforge/fml/common/Mod;", true);\n        av.visit("value", modId);\n        av.visitEnd();\n        MethodVisitor mv = cw.visitMethod(ACC_PUBLIC, "<init>", "()V", null, null);\n        mv.visitCode();\n        mv.visitVarInsn(ALOAD, 0);\n        mv.visitMethodInsn(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);\n        mv.visitInsn(RETURN);\n        mv.visitMaxs(1, 1);\n        mv.visitEnd();\n        cw.visitEnd();\n        return cw.toByteArray();\n    }\n\n    private static byte[] buildRuntimeProbeHelperClass() throws IOException {\n        Path cls = Paths.get(System.getProperty("t33.builder.classes.dir"),\n                "com/t33loading/probe/T33ProbeHelper.class");\n        return Files.readAllBytes(cls);\n    }\n}\n'

PROBE_HELPER_JAVA_SRC = 'package com.t33loading.probe;\n\nimport java.io.InputStream;\nimport java.lang.reflect.Field;\nimport java.lang.reflect.Method;\nimport java.lang.reflect.Modifier;\nimport java.nio.charset.StandardCharsets;\nimport java.nio.file.Files;\nimport java.nio.file.Paths;\n\npublic final class T33ProbeHelper {\n    private T33ProbeHelper() {}\n\n    private static boolean containsAscii(byte[] haystack, String needle) {\n        byte[] n = needle.getBytes(StandardCharsets.UTF_8);\n        if (n.length == 0 || haystack.length < n.length) return false;\n        outer:\n        for (int i = 0; i <= haystack.length - n.length; i++) {\n            for (int j = 0; j < n.length; j++) {\n                if (haystack[i + j] != n[j]) continue outer;\n            }\n            return true;\n        }\n        return false;\n    }\n\n    private static void writeJsonAndExit(String propName, String json, boolean passed) {\n        try {\n            String out = System.getProperty(propName, "");\n            if (!out.isEmpty()) {\n                Files.createDirectories(Paths.get(out).getParent());\n                Files.writeString(Paths.get(out), json, StandardCharsets.UTF_8);\n            }\n        } catch (Throwable t) {\n            t.printStackTrace();\n        }\n        System.exit(passed ? 0 : 3);\n    }\n\n    public static void finishD1() {\n        boolean passed = false;\n        String seq = System.getProperty("t33.rt1.seq", "");\n        boolean markerApplied = false;\n        String err = "";\n        try {\n            ClassLoader cl = T33ProbeHelper.class.getClassLoader();\n            Class<?> marker = Class.forName("com.t33loading.rt1.T33ForgeBlockPosMarker", false, cl);\n            Class<?> blockPos = Class.forName("net.minecraft.class_2338", false, cl);\n            markerApplied = marker.isAssignableFrom(blockPos);\n            boolean forgeFirst = seq.startsWith("forge_connector,early_fabric");\n            passed = forgeFirst && markerApplied;\n        } catch (Throwable t) {\n            err = t.toString();\n        }\n        String json = "{\\"scenario\\":\\"t33_loading_runtime_d1_prelaunch_order\\","\n                + "\\"passed\\":" + passed + ","\n                + "\\"seq\\":\\"" + seq.replace("\\"", "\'") + "\\","\n                + "\\"marker_applied\\":" + markerApplied + ","\n                + "\\"error\\":\\"" + err.replace("\\"", "\'") + "\\"}\\n";\n        writeJsonAndExit("t33.rt1.out", json, passed);\n    }\n\n    public static void finishD3() {\n        boolean passed = false;\n        boolean atPublic = false;\n        boolean hasMethod5767 = false;\n        boolean hasRawSrg = false;\n        boolean callLinked = false;\n        String err = "";\n        try {\n            ClassLoader cl = T33ProbeHelper.class.getClassLoader();\n            Class<?> secretCls = Class.forName("com.t33loading.rt3.PreLangSecret", false, cl);\n            Field f = secretCls.getDeclaredField("secretValue");\n            atPublic = Modifier.isPublic(f.getModifiers());\n\n            try (InputStream is = cl.getResourceAsStream("com/t33loading/rt3/PreLangEntityCaller.class")) {\n                if (is != null) {\n                    byte[] raw = is.readAllBytes();\n                    hasMethod5767 = containsAscii(raw, "method_5767");\n                    hasRawSrg = containsAscii(raw, "m_20145_");\n                }\n            }\n\n            Class<?> callerCls = Class.forName("com.t33loading.rt3.PreLangEntityCaller", true, cl);\n            Class<?> subCls = Class.forName("com.t33loading.rt3.ModEntitySub", false, cl);\n            Method m = callerCls.getMethod("callIsInvisible", subCls);\n            Object res = m.invoke(null, new Object[]{null});\n            callLinked = Boolean.FALSE.equals(res);\n\n            passed = atPublic && hasMethod5767 && !hasRawSrg && callLinked;\n        } catch (Throwable t) {\n            err = t.toString();\n        }\n        String json = "{\\"scenario\\":\\"t33_loading_runtime_d3_prelang_hierarchy_and_at\\","\n                + "\\"passed\\":" + passed + ","\n                + "\\"at_public\\":" + atPublic + ","\n                + "\\"has_method_5767\\":" + hasMethod5767 + ","\n                + "\\"has_raw_m_20145\\":" + hasRawSrg + ","\n                + "\\"call_linked\\":" + callLinked + ","\n                + "\\"error\\":\\"" + err.replace("\\"", "\'") + "\\"}\\n";\n        writeJsonAndExit("t33.rt3.out", json, passed);\n    }\n\n    public static void finishD4() {\n        boolean passed = false;\n        boolean d28ExtraMerged = false;\n        boolean forgeModClassLoadedAfterD28 = false;\n        boolean jijLoadedAfterD28 = false;\n        String err = "";\n        try {\n            ClassLoader cl = T33ProbeHelper.class.getClassLoader();\n            Class<?> cfgEvent = Class.forName("net.minecraftforge.fml.config.IConfigEvent", false, cl);\n            Method extraM = cfgEvent.getMethod("t33LoadingCleanExtra");\n            d28ExtraMerged = Integer.valueOf(2026).equals(extraM.invoke(null));\n\n            Class<?> childEventCls = Class.forName("com.t33loading.clean.ChildCustomEvent", true, cl);\n            Object ev = childEventCls.getDeclaredConstructor().newInstance();\n            Object listenerList = childEventCls.getMethod("getListenerList").invoke(ev);\n            forgeModClassLoadedAfterD28 = (listenerList != null);\n\n            Class<?> jijBase = Class.forName("com.t33loading.clean.JijBaseApi", true, cl);\n            Class<?> childSvc = Class.forName("com.t33loading.clean.ChildJijService", true, cl);\n            boolean parentSeesForgeMod = cl.getParent() != null\n                    && cl.getParent().getResource("com/t33loading/clean/ChildCustomEvent.class") != null\n                    && cl.getParent().getResource("com/t33loading/clean/JijBaseApi.class") != null;\n            jijLoadedAfterD28 = jijBase.isAssignableFrom(childSvc) && parentSeesForgeMod;\n\n            passed = d28ExtraMerged && forgeModClassLoadedAfterD28 && jijLoadedAfterD28;\n        } catch (Throwable t) {\n            err = t.toString();\n        }\n        String json = "{\\"scenario\\":\\"t33_loading_runtime_d4_d28_forge_mod_classpath\\","\n                + "\\"passed\\":" + passed + ","\n                + "\\"d28_extra_merged\\":" + d28ExtraMerged + ","\n                + "\\"forge_mod_class_loaded_after_d28\\":" + forgeModClassLoadedAfterD28 + ","\n                + "\\"jij_loaded_after_d28\\":" + jijLoadedAfterD28 + ","\n                + "\\"error\\":\\"" + err.replace("\\"", "\'") + "\\"}\\n";\n        writeJsonAndExit("t33.rt4.out", json, passed);\n    }\n\n    public static void finishPureClean() {\n        boolean passed = false;\n        boolean preMixinItemStack = false;\n        boolean noPrematureEventClinit = false;\n        boolean crossJarEventListener = false;\n        boolean jijHierarchyLoaded = false;\n        String err = "";\n        try {\n            ClassLoader cl = T33ProbeHelper.class.getClassLoader();\n            Class<?> itemStack = Class.forName("net.minecraft.class_1799", false, cl);\n            Class<?> iforgeStack = Class.forName("net.minecraftforge.common.extensions.IForgeItemStack", false, cl);\n            preMixinItemStack = iforgeStack.isAssignableFrom(itemStack);\n\n            noPrematureEventClinit = System.getProperty("t33.clean.event.clinit", "").isEmpty();\n\n            Class<?> childEventCls = Class.forName("com.t33loading.clean.ChildCustomEvent", true, cl);\n            Object ev = childEventCls.getDeclaredConstructor().newInstance();\n            Object listenerList = childEventCls.getMethod("getListenerList").invoke(ev);\n            crossJarEventListener = (listenerList != null);\n\n            Class<?> jijBase = Class.forName("com.t33loading.clean.JijBaseApi", true, cl);\n            Class<?> childSvc = Class.forName("com.t33loading.clean.ChildJijService", true, cl);\n            jijHierarchyLoaded = jijBase.isAssignableFrom(childSvc);\n\n            passed = preMixinItemStack && noPrematureEventClinit\n                    && crossJarEventListener && jijHierarchyLoaded;\n        } catch (Throwable t) {\n            err = t.toString();\n        }\n        String json = "{\\"scenario\\":\\"t33_loading_runtime_clean_premixin_jij_and_event\\","\n                + "\\"passed\\":" + passed + ","\n                + "\\"pre_mixin_itemstack\\":" + preMixinItemStack + ","\n                + "\\"no_premature_event_clinit\\":" + noPrematureEventClinit + ","\n                + "\\"cross_jar_event_listener\\":" + crossJarEventListener + ","\n                + "\\"jij_hierarchy_loaded\\":" + jijHierarchyLoaded + ","\n                + "\\"error\\":\\"" + err.replace("\\"", "\'") + "\\"}\\n";\n        writeJsonAndExit("t33.clean.out", json, passed);\n    }\n}\n'

def build_probe_jars(low_priority: bool) -> None:
    if BUILD_DIR.exists():
        shutil.rmtree(BUILD_DIR)
    classes_dir = BUILD_DIR / "classes"
    src_dir = BUILD_DIR / "src"
    classes_dir.mkdir(parents=True, exist_ok=True)
    src_dir.mkdir(parents=True, exist_ok=True)
    JARS_DIR.mkdir(parents=True, exist_ok=True)

    asm_jar = find_jar(CACHE / "forge-client" / "libraries", "asm-9.*.jar")
    fmlcore_jar = find_jar(CACHE / "forge-client" / "libraries", "fmlcore-*.jar")
    builder_src = src_dir / "T33LoadingProbeJarBuilder.java"
    helper_dir = src_dir / "com" / "t33loading" / "probe"
    helper_dir.mkdir(parents=True, exist_ok=True)
    helper_src = helper_dir / "T33ProbeHelper.java"

    builder_src.write_text(BUILDER_JAVA_SRC, encoding="utf-8")
    helper_src.write_text(PROBE_HELPER_JAVA_SRC, encoding="utf-8")

    run_subprocess(
        [
            javac17_exe(),
            "-encoding", "UTF-8",
            "-cp", str(asm_jar),
            "-d", str(classes_dir),
            str(helper_src),
            str(builder_src),
        ],
        check=True,
        low_priority=low_priority,
    )
    run_subprocess(
        [
            java17_exe(),
            f"-Dt33.builder.classes.dir={classes_dir}",
            "-cp", os.pathsep.join([str(classes_dir), str(asm_jar)]),
            "T33LoadingProbeJarBuilder",
            str(JARS_DIR),
            str(fmlcore_jar),
            str(FORGE_UNIV_JAR),
        ],
        check=True,
        low_priority=low_priority,
    )


def write_server_files(run_dir: Path) -> None:
    (run_dir / "eula.txt").write_text("eula=true\n", encoding="utf-8")
    (run_dir / "server.properties").write_text(
        "\n".join([
            "online-mode=false",
            "server-port=0",
            "level-name=world",
            "level-type=minecraft\\:flat",
            "difficulty=peaceful",
            "spawn-protection=0",
            "max-tick-time=-1",
            "enable-status=false",
            "view-distance=4",
            "simulation-distance=4",
        ]) + "\n",
        encoding="utf-8",
    )


def run_knot_server_scenario(
    *,
    scenario_name: str,
    mod_jars: list[Path],
    out_prop: str,
    out_json: Path,
    max_threads: int,
    timeout_s: int = 180,
) -> dict:
    run_dir = CACHE / "t33-loading-runs" / scenario_name
    if run_dir.exists():
        shutil.rmtree(run_dir)
    mods_dir = run_dir / "mods"
    mods_dir.mkdir(parents=True, exist_ok=True)

    shutil.copy2(FABRIC_API_JAR, mods_dir / FABRIC_API_JAR.name)
    shutil.copy2(KERNEL_JAR, mods_dir / KERNEL_JAR.name)
    shutil.copy2(PATCHES_JAR, mods_dir / PATCHES_JAR.name)
    for mj in mod_jars:
        shutil.copy2(mj, mods_dir / mj.name)
    write_server_files(run_dir)

    if out_json.exists():
        out_json.unlink()

    cp_entries, _ = get_fabric_classpath("server")
    isolated_remap_dir = run_dir / "remapped-cache"
    cmd = [
        java17_exe(),
        "-Xmx2G",
        *jvm_thread_limit_args(max_threads),
        f"-Dartynis.cache.dir={CACHE}",
        f"-Dartynis.remapped.dir={isolated_remap_dir}",
        f"-Dartynis.manifest.path={ROOT / 'patches' / 'manifest.json'}",
        f"-Dartynis.conflicts.path={ROOT / 'patches' / 'conflicts.json'}",
        f"-D{out_prop}={out_json}",
        "-cp", os.pathsep.join(cp_entries),
        "net.fabricmc.loader.impl.launch.knot.KnotServer",
        "nogui",
    ]

    OUT_LOGS.mkdir(parents=True, exist_ok=True)
    log_file = OUT_LOGS / f"{scenario_name}.log"
    lines: list[str] = []
    t0 = time.monotonic()

    proc = subprocess.Popen(
        cmd,
        cwd=run_dir,
        stdin=subprocess.DEVNULL,
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
        text=True,
        encoding="utf-8",
        errors="replace",
        bufsize=1,
    )

    def reader() -> None:
        assert proc.stdout is not None
        with log_file.open("w", encoding="utf-8", errors="replace") as lf:
            for raw in proc.stdout:
                lf.write(raw)
                lf.flush()
                lines.append(raw.rstrip("\r\n"))

    th = threading.Thread(target=reader, daemon=True)
    th.start()
    timed_out = False
    try:
        proc.wait(timeout=timeout_s)
    except subprocess.TimeoutExpired:
        timed_out = True
        proc.kill()
        proc.wait(timeout=15)
    th.join(timeout=10)
    elapsed_ms = int((time.monotonic() - t0) * 1000)

    payload: dict = {}
    if out_json.is_file():
        try:
            payload = json.loads(out_json.read_text(encoding="utf-8"))
        except Exception as exc:
            payload = {"parse_error": str(exc)}

    passed = (not timed_out) and proc.returncode == 0 and bool(payload.get("passed"))
    result = {
        "scenario": scenario_name,
        "passed": passed,
        "exit_code": proc.returncode,
        "timed_out": timed_out,
        "elapsed_ms": elapsed_ms,
        "probe_output": payload,
        "log_tail": lines[-25:],
    }
    print(
        f"[t33-loading] {scenario_name:48s} passed={passed} exit={proc.returncode} elapsed={elapsed_ms}ms",
        flush=True,
    )
    return result


def main() -> int:
    low_priority = default_low_priority()
    max_threads = default_max_threads()
    OUT_ANALYSIS.mkdir(parents=True, exist_ok=True)

    for required in (FABRIC_API_JAR, FORGE_UNIV_JAR, KERNEL_JAR, PATCHES_JAR):
        if not required.is_file():
            raise FileNotFoundError(f"Missing required artifact for T33 runtime probes: {required}")

    build_probe_jars(low_priority)

    scenarios = [
        run_knot_server_scenario(
            scenario_name="t33_loading_runtime_d1_prelaunch_order",
            mod_jars=[
                JARS_DIR / "aaa_t33_loading_early_fabric.jar",
                JARS_DIR / "zzz_t33_loading_forge_mixin.jar",
            ],
            out_prop="t33.rt1.out",
            out_json=OUT_ANALYSIS / "t33_loading_rt_d1.json",
            max_threads=max_threads,
        ),
        run_knot_server_scenario(
            scenario_name="t33_loading_runtime_d3_prelang_hierarchy_and_at",
            mod_jars=[
                JARS_DIR / "aaa_t33_prelang_lib.jar",
                JARS_DIR / "mmm_t33_lang_provider.jar",
                JARS_DIR / "zzz_t33_forge_mod.jar",
                JARS_DIR / "zzz_t33_rt3_probe_fabric.jar",
            ],
            out_prop="t33.rt3.out",
            out_json=OUT_ANALYSIS / "t33_loading_rt_d3.json",
            max_threads=max_threads,
        ),
        run_knot_server_scenario(
            scenario_name="t33_loading_runtime_d4_d28_forge_mod_classpath",
            mod_jars=[
                JARS_DIR / "aaa_t33_d4_fabric.jar",
                JARS_DIR / "zzz_t33_parent_mod.jar",
                JARS_DIR / "aaa_t33_child_mod.jar",
            ],
            out_prop="t33.rt4.out",
            out_json=OUT_ANALYSIS / "t33_loading_rt_d4.json",
            max_threads=max_threads,
        ),
        run_knot_server_scenario(
            scenario_name="t33_loading_runtime_clean_premixin_jij_and_event",
            mod_jars=[
                JARS_DIR / "aaa_t33_pure_clean_fabric.jar",
                JARS_DIR / "zzz_t33_parent_mod.jar",
                JARS_DIR / "aaa_t33_child_mod.jar",
            ],
            out_prop="t33.clean.out",
            out_json=OUT_ANALYSIS / "t33_loading_rt_clean.json",
            max_threads=max_threads,
        ),
    ]

    all_passed = all(s["passed"] for s in scenarios)
    summary = {
        "passed": all_passed,
        "total": len(scenarios),
        "passed_count": sum(1 for s in scenarios if s["passed"]),
        "scenarios": scenarios,
    }
    summary_path = OUT_ANALYSIS / "t33_loading_runtime.json"
    summary_path.write_text(json.dumps(summary, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print(f"[t33-loading] Summary written to {summary_path} (passed={all_passed})", flush=True)
    return 0 if all_passed else 1


if __name__ == "__main__":
    sys.exit(main())
