"""Task 34-a (Round 3 Pre-Freeze Kernel Review) Live KnotServer Game-Launch Reproduction Verifier.

Executes 6 live Minecraft 1.20.1 KnotServer game-launch scenarios reproducing P0/P1 findings
T34A-1 through T34A-6 end-to-end:
  - t34a_rt1_aw_preserved_on_fallback (T34A-1, P0)
  - t34a_rt2_whole_class_fallback_ctor_and_at (T34A-2, P0)
  - t34a_rt3_prelaunch_plugin_deadlock (T34A-3, P0)
  - t34a_rt4_bridge_emitter_group_preserved (T34A-4, P0)
  - t34a_rt5_adapted_mixin_single_method_fallback (T34A-5, P1)
  - t34a_rt6_fabric_subclass_srg_reflection (T34A-6, P1)
"""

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
OUT_LOGS = CACHE / "logs" / "t34a"
BUILD_DIR = CACHE / "tools-build" / "t34a-runtime"
JARS_DIR = BUILD_DIR / "jars"

FABRIC_API_JAR = CACHE / "downloads" / "fabric-api-0.92.13+1.20.1.jar"
FORGE_UNIV_JAR = CACHE / "downloads" / "forge-1.20.1-47.4.32-universal.jar"
KERNEL_JAR = ROOT / "kernel" / "build" / "libs" / "artynis-rotcennoc-kernel-0.1.0.jar"
PATCHES_JAR = ROOT / "patches" / "build" / "libs" / "artynis-rotcennoc-patches-0.1.0.jar"

PROBE_HELPER_JAVA_SRC = r'''package com.t34a.probe;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

public final class T34aProbeHelper {
    private T34aProbeHelper() {}

    private static void writeJsonAndExit(String propName, String json, boolean passed) {
        try {
            String out = System.getProperty(propName, "");
            if (!out.isEmpty()) {
                Files.createDirectories(Paths.get(out).getParent());
                Files.writeString(Paths.get(out), json, StandardCharsets.UTF_8);
            }
        } catch (Throwable t) {
            t.printStackTrace();
        }
        System.exit(passed ? 0 : 3);
    }

    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\"", "'").replace("\n", " ").replace("\r", " ");
    }

    public static void finishRt1() {
        boolean furnacePublic = false;
        boolean boneMealPublic = false;
        boolean furnaceLinkOk = false;
        boolean boneMealLinkOk = false;
        String err = "";
        try {
            ClassLoader cl = T34aProbeHelper.class.getClassLoader();
            Class<?> furnaceCls = Class.forName("net.minecraft.class_2609", false, cl);
            Class<?> tagKeyCls = Class.forName("net.minecraft.class_6862", false, cl);
            Method mFurnace = furnaceCls.getDeclaredMethod("method_11194", java.util.Map.class, tagKeyCls, int.class);
            furnacePublic = Modifier.isPublic(mFurnace.getModifiers());

            Class<?> boneMealCls = Class.forName("net.minecraft.class_1752", false, cl);
            Class<?> stateBaseCls = Class.forName("net.minecraft.class_4970$class_4971", false, cl);
            Method mBone = boneMealCls.getDeclaredMethod("method_40006", stateBaseCls);
            boneMealPublic = Modifier.isPublic(mBone.getModifiers());

            Class<?> caller = Class.forName("com.t34a.rt1.T34aRt1DirectAwCaller", true, cl);
            try {
                caller.getMethod("callFurnaceAdd").invoke(null);
                furnaceLinkOk = true;
            } catch (java.lang.reflect.InvocationTargetException ite) {
                if (ite.getCause() instanceof NullPointerException) {
                    furnaceLinkOk = true;
                } else {
                    err += "furnace:" + ite.getCause() + "; ";
                }
            }
            try {
                caller.getMethod("callBoneMealLambda").invoke(null);
                boneMealLinkOk = true;
            } catch (java.lang.reflect.InvocationTargetException ite) {
                if (ite.getCause() instanceof NullPointerException) {
                    boneMealLinkOk = true;
                } else {
                    err += "bonemeal:" + ite.getCause() + "; ";
                }
            }
        } catch (Throwable t) {
            err += t.toString();
        }
        boolean passed = furnacePublic && boneMealPublic && furnaceLinkOk && boneMealLinkOk && err.isEmpty();
        String json = "{\"scenario\":\"t34a_rt1_aw_preserved_on_fallback\","
                + "\"passed\":" + passed + ","
                + "\"furnace_public\":" + furnacePublic + ","
                + "\"bonemeal_public\":" + boneMealPublic + ","
                + "\"furnace_link_ok\":" + furnaceLinkOk + ","
                + "\"bonemeal_link_ok\":" + boneMealLinkOk + ","
                + "\"error\":\"" + esc(err) + "\"}\n";
        writeJsonAndExit("t34a.rt1.out", json, passed);
    }

    public static void finishRt2b() {
        boolean wholeReverted = true;
        boolean ctorPublic = false;
        String err = "";
        try {
            ClassLoader cl = T34aProbeHelper.class.getClassLoader();
            try {
                Class.forName("net.minecraft.class_1838", false, cl);
            } catch (Throwable expected) {
                // Expected: unadaptable broken injector on AT-only class surfaces Mixin error
            }
            Class<?> vfmCls = Class.forName("io.github.lijiahua1024.rotcennoc.kernel.adapt.VanillaFallbackManager", false, cl);
            Object vfm = vfmCls.getMethod("active").invoke(null);
            Method isRev = vfmCls.getMethod("isMethodReverted", String.class);
            wholeReverted = Boolean.TRUE.equals(isRev.invoke(vfm, "net/minecraft/class_1838#<class>"));

            Class<?> instCls = Class.forName("io.github.lijiahua1024.rotcennoc.kernel.ArtynisPatchInstaller", false, cl);
            byte[] curBytes = (byte[]) instCls.getMethod("getCurrentPatchedClassBytes", String.class)
                    .invoke(null, "net.minecraft.class_1838");
            if (curBytes != null) {
                Class<?> crCls = Class.forName("org.objectweb.asm.ClassReader", false, cl);
                Class<?> cnCls = Class.forName("org.objectweb.asm.tree.ClassNode", false, cl);
                Class<?> cvCls = Class.forName("org.objectweb.asm.ClassVisitor", false, cl);
                Object cn = cnCls.getConstructor().newInstance();
                Object cr = crCls.getConstructor(byte[].class).newInstance((Object) curBytes);
                crCls.getMethod("accept", cvCls, int.class).invoke(cr, cn, 0);
                java.util.List<?> methods = (java.util.List<?>) cnCls.getField("methods").get(cn);
                for (Object mn : methods) {
                    String mname = (String) mn.getClass().getField("name").get(mn);
                    String mdesc = (String) mn.getClass().getField("desc").get(mn);
                    int macc = mn.getClass().getField("access").getInt(mn);
                    if ("<init>".equals(mname) && "(Lnet/minecraft/class_1937;Lnet/minecraft/class_1657;Lnet/minecraft/class_1268;Lnet/minecraft/class_1799;Lnet/minecraft/class_3965;)V".equals(mdesc)) {
                        ctorPublic = (macc & 1) != 0;
                    }
                }
            }
        } catch (Throwable t) {
            err = t.toString();
        }
        boolean passed = (!wholeReverted) && ctorPublic && err.isEmpty();
        String json = "{\"scenario\":\"t34a_rt2b_at_only_no_wipeout\","
                + "\"passed\":" + passed + ","
                + "\"whole_reverted\":" + wholeReverted + ","
                + "\"ctor_public\":" + ctorPublic + ","
                + "\"error\":\"" + esc(err) + "\"}\n";
        writeJsonAndExit("t34a.rt2b.out", json, passed);
    }

    public static void finishRt3() {
        boolean pluginScanOk = "true".equals(System.getProperty("t34a.rt3.plugin_scan_ok", ""));
        boolean bgStarted = false;
        String err = "";
        try {
            ClassLoader cl = T34aProbeHelper.class.getClassLoader();
            Class<?> fmlLoader = Class.forName("net.minecraftforge.fml.loading.FMLLoader", false, cl);
            Object bg = fmlLoader.getDeclaredField("backgroundScanHandler").get(null);
            bgStarted = (bg != null);
        } catch (Throwable t) {
            err = t.toString();
        }
        boolean passed = pluginScanOk && bgStarted && err.isEmpty();
        String json = "{\"scenario\":\"t34a_rt3_prelaunch_plugin_deadlock\","
                + "\"passed\":" + passed + ","
                + "\"plugin_scan_ok\":" + pluginScanOk + ","
                + "\"bg_started\":" + bgStarted + ","
                + "\"error\":\"" + esc(err) + "\"}\n";
        writeJsonAndExit("t34a.rt3.out", json, passed);
    }

    public static void finishRt4() {
        boolean loaded = false;
        String err = "";
        try {
            ClassLoader cl = T34aProbeHelper.class.getClassLoader();
            Class<?> bucketCls = Class.forName("net.minecraft.class_1755", false, cl);
            loaded = (bucketCls != null);
        } catch (Throwable t) {
            err = t.toString();
        }
        boolean passed = loaded && err.isEmpty();
        String json = "{\"scenario\":\"t34a_rt4_bridge_emitter_group_preserved\","
                + "\"passed\":" + passed + ","
                + "\"bucket_loaded\":" + loaded + ","
                + "\"error\":\"" + esc(err) + "\"}\n";
        writeJsonAndExit("t34a.rt4.out", json, passed);
    }

    public static void finishRt5() {
        boolean loaded = false;
        boolean useOnReverted = false;
        boolean growCropReverted = true;
        String err = "";
        try {
            ClassLoader cl = T34aProbeHelper.class.getClassLoader();
            Class<?> boneMealCls = Class.forName("net.minecraft.class_1752", false, cl);
            loaded = (boneMealCls != null);
            Class<?> vfmCls = Class.forName("io.github.lijiahua1024.rotcennoc.kernel.adapt.VanillaFallbackManager", false, cl);
            Object vfm = vfmCls.getMethod("active").invoke(null);
            Method isRev = vfmCls.getMethod("isMethodReverted", String.class);
            useOnReverted = Boolean.TRUE.equals(isRev.invoke(vfm,
                    "net/minecraft/class_1752#method_7884(Lnet/minecraft/class_1838;)Lnet/minecraft/class_1269;"));
            growCropReverted = Boolean.TRUE.equals(isRev.invoke(vfm,
                    "net/minecraft/class_1752#method_7720(Lnet/minecraft/class_1799;Lnet/minecraft/class_1937;Lnet/minecraft/class_2338;)Z"));
        } catch (Throwable t) {
            err = t.toString();
        }
        boolean passed = loaded && useOnReverted && !growCropReverted && err.isEmpty();
        String json = "{\"scenario\":\"t34a_rt5_adapted_mixin_single_method_fallback\","
                + "\"passed\":" + passed + ","
                + "\"use_on_reverted\":" + useOnReverted + ","
                + "\"grow_crop_reverted\":" + growCropReverted + ","
                + "\"error\":\"" + esc(err) + "\"}\n";
        writeJsonAndExit("t34a.rt5.out", json, passed);
    }

    public static void finishRt6() {
        boolean reflectOk = false;
        String err = "";
        try {
            ClassLoader cl = T34aProbeHelper.class.getClassLoader();
            Class<?> fabricSub = Class.forName("com.t34a.rt6.T34aFabricBlockEntity", false, cl);
            Class<?> forgeRef = Class.forName("com.t34a.rt6.T34aForgeReflector", true, cl);
            Object res = forgeRef.getMethod("probeReflection", Class.class).invoke(null, fabricSub);
            reflectOk = Boolean.TRUE.equals(res);
        } catch (Throwable t) {
            Throwable c = (t instanceof java.lang.reflect.InvocationTargetException ite && ite.getCause() != null)
                    ? ite.getCause() : t;
            err = c.toString();
        }
        boolean passed = reflectOk && err.isEmpty();
        String json = "{\"scenario\":\"t34a_rt6_fabric_subclass_srg_reflection\","
                + "\"passed\":" + passed + ","
                + "\"reflect_ok\":" + reflectOk + ","
                + "\"error\":\"" + esc(err) + "\"}\n";
        writeJsonAndExit("t34a.rt6.out", json, passed);
    }
}
'''

BUILDER_JAVA_SRC = r'''import org.objectweb.asm.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

public final class T34aProbeJarBuilder implements Opcodes {
    public static void main(String[] args) throws Exception {
        Path outDir = Paths.get(args[0]);
        Path classesDir = Paths.get(System.getProperty("t34a.builder.classes.dir"));
        Files.createDirectories(outDir);
        byte[] helperBytes = Files.readAllBytes(classesDir.resolve("com/t34a/probe/T34aProbeHelper.class"));

        buildRt1Jars(outDir, helperBytes);
        buildRt2Jars(outDir, helperBytes);
        buildRt3Jars(outDir, helperBytes);
        buildRt4Jars(outDir, helperBytes);
        buildRt5Jars(outDir, helperBytes);
        buildRt6Jars(outDir, helperBytes);
    }

    private static void putUtf8(ZipOutputStream zos, String name, String content) throws IOException {
        ZipEntry ze = new ZipEntry(name);
        ze.setTime(0L);
        zos.putNextEntry(ze);
        zos.write(content.getBytes(StandardCharsets.UTF_8));
        zos.closeEntry();
    }

    private static void putBytes(ZipOutputStream zos, String name, byte[] bytes) throws IOException {
        ZipEntry ze = new ZipEntry(name);
        ze.setTime(0L);
        zos.putNextEntry(ze);
        zos.write(bytes);
        zos.closeEntry();
    }

    private static byte[] buildModInitCallingHelper(String clsInternal, String helperMethod) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(V17, ACC_PUBLIC | ACC_SUPER, clsInternal, null, "java/lang/Object",
                new String[]{"net/fabricmc/api/ModInitializer"});
        MethodVisitor init = cw.visitMethod(ACC_PUBLIC, "<init>", "()V", null, null);
        init.visitCode();
        init.visitVarInsn(ALOAD, 0);
        init.visitMethodInsn(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        init.visitInsn(RETURN);
        init.visitMaxs(1, 1);
        init.visitEnd();

        MethodVisitor mv = cw.visitMethod(ACC_PUBLIC, "onInitialize", "()V", null, null);
        mv.visitCode();
        mv.visitMethodInsn(INVOKESTATIC, "com/t34a/probe/T34aProbeHelper", helperMethod, "()V", false);
        mv.visitInsn(RETURN);
        mv.visitMaxs(1, 1);
        mv.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] buildAnnotatedForgeModClass(String internalName, String modId) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(V17, ACC_PUBLIC | ACC_SUPER, internalName, null, "java/lang/Object", null);
        AnnotationVisitor av = cw.visitAnnotation("Lnet/minecraftforge/fml/common/Mod;", true);
        av.visit("value", modId);
        av.visitEnd();
        MethodVisitor init = cw.visitMethod(ACC_PUBLIC, "<init>", "()V", null, null);
        init.visitCode();
        init.visitVarInsn(ALOAD, 0);
        init.visitMethodInsn(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        init.visitInsn(RETURN);
        init.visitMaxs(1, 1);
        init.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    // ==================== RT1: FabricTransformer AW preserved on pre-select & reactive fallback ====================
    private static void buildRt1Jars(Path outDir, byte[] helperBytes) throws Exception {
        // Direct bytecode caller invoking Fabric-API-widened class_2609.method_11194 and mod-AW-widened class_1752.method_40006
        ClassWriter callerCw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        callerCw.visit(V17, ACC_PUBLIC | ACC_SUPER, "com/t34a/rt1/T34aRt1DirectAwCaller", null, "java/lang/Object", null);
        MethodVisitor m1 = callerCw.visitMethod(ACC_PUBLIC | ACC_STATIC, "callFurnaceAdd", "()V", null, null);
        m1.visitCode();
        m1.visitInsn(ACONST_NULL);
        m1.visitInsn(ACONST_NULL);
        m1.visitInsn(ICONST_1);
        m1.visitMethodInsn(INVOKESTATIC, "net/minecraft/class_2609", "method_11194",
                "(Ljava/util/Map;Lnet/minecraft/class_6862;I)V", false);
        m1.visitInsn(RETURN);
        m1.visitMaxs(3, 0);
        m1.visitEnd();

        MethodVisitor m2 = callerCw.visitMethod(ACC_PUBLIC | ACC_STATIC, "callBoneMealLambda", "()Z", null, null);
        m2.visitCode();
        m2.visitInsn(ACONST_NULL);
        m2.visitMethodInsn(INVOKESTATIC, "net/minecraft/class_1752", "method_40006",
                "(Lnet/minecraft/class_4970$class_4971;)Z", false);
        m2.visitInsn(IRETURN);
        m2.visitMaxs(1, 0);
        m2.visitEnd();
        callerCw.visitEnd();

        // PreLaunchEntrypoint registering late furnace mixin config and touching class_2609 to trigger pre-select refresh
        String preCls = "com/t34a/rt1/T34aRt1PreLaunch";
        ClassWriter preCw = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
        preCw.visit(V17, ACC_PUBLIC | ACC_SUPER, preCls, null, "java/lang/Object",
                new String[]{"net/fabricmc/loader/api/entrypoint/PreLaunchEntrypoint"});
        MethodVisitor pInit = preCw.visitMethod(ACC_PUBLIC, "<init>", "()V", null, null);
        pInit.visitCode();
        pInit.visitVarInsn(ALOAD, 0);
        pInit.visitMethodInsn(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        pInit.visitInsn(RETURN);
        pInit.visitMaxs(1, 1);
        pInit.visitEnd();

        MethodVisitor onPre = preCw.visitMethod(ACC_PUBLIC, "onPreLaunch", "()V", null, null);
        onPre.visitCode();
        Label ts = new Label(), te = new Label(), ch = new Label(), end = new Label();
        onPre.visitTryCatchBlock(ts, te, ch, "java/lang/Throwable");
        onPre.visitLabel(ts);
        onPre.visitLdcInsn(400L);
        onPre.visitMethodInsn(INVOKESTATIC, "java/lang/Thread", "sleep", "(J)V", false);
        onPre.visitLdcInsn("t34a_rt1_late_furnace.mixins.json");
        onPre.visitMethodInsn(INVOKESTATIC, "org/spongepowered/asm/mixin/Mixins", "addConfiguration", "(Ljava/lang/String;)V", false);
        onPre.visitLdcInsn("net.minecraft.class_2609");
        onPre.visitInsn(ICONST_0);
        onPre.visitLdcInsn(Type.getObjectType(preCls));
        onPre.visitMethodInsn(INVOKEVIRTUAL, "java/lang/Class", "getClassLoader", "()Ljava/lang/ClassLoader;", false);
        onPre.visitMethodInsn(INVOKESTATIC, "java/lang/Class", "forName", "(Ljava/lang/String;ZLjava/lang/ClassLoader;)Ljava/lang/Class;", false);
        onPre.visitInsn(POP);
        onPre.visitLabel(te);
        onPre.visitJumpInsn(GOTO, end);
        onPre.visitLabel(ch);
        onPre.visitVarInsn(ASTORE, 1);
        onPre.visitTypeInsn(NEW, "java/lang/RuntimeException");
        onPre.visitInsn(DUP);
        onPre.visitVarInsn(ALOAD, 1);
        onPre.visitMethodInsn(INVOKESPECIAL, "java/lang/RuntimeException", "<init>", "(Ljava/lang/Throwable;)V", false);
        onPre.visitInsn(ATHROW);
        onPre.visitLabel(end);
        onPre.visitInsn(RETURN);
        onPre.visitMaxs(0, 0);
        onPre.visitEnd();
        preCw.visitEnd();

        // Late Furnace Mixin (@Overwrite on replaced method_5437 triggers Layer A fallback inside adaptUnvisitedFabricMixinsBeforeSelect)
        ClassWriter lfCw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        lfCw.visit(V17, ACC_PUBLIC | ACC_ABSTRACT | ACC_SUPER, "com/t34a/rt1/mixin/T34aLateFurnaceMixin",
                null, "java/lang/Object", null);
        AnnotationVisitor lfav = lfCw.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", false);
        AnnotationVisitor lfarr = lfav.visitArray("value");
        lfarr.visit(null, Type.getObjectType("net/minecraft/class_2609"));
        lfarr.visitEnd();
        lfav.visit("remap", Boolean.FALSE);
        lfav.visitEnd();
        MethodVisitor owMv = lfCw.visitMethod(ACC_PUBLIC, "method_5437", "(ILnet/minecraft/class_1799;)Z", null, null);
        owMv.visitAnnotation("Lorg/spongepowered/asm/mixin/Overwrite;", true).visitEnd();
        owMv.visitCode();
        owMv.visitInsn(ICONST_1);
        owMv.visitInsn(IRETURN);
        owMv.visitMaxs(1, 3);
        owMv.visitEnd();
        lfCw.visitEnd();

        // Reactive BoneMeal Mixin (@ModifyVariable targeting vanilla method_7720 call inside method_7884)
        byte[] bmMixinBytes = buildBoneMealModifyVarMixin("com/t34a/rt1/mixin/T34aRt1BoneMealMixin", "onCtx");

        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(outDir.resolve("t34a_rt1_fabric.jar")))) {
            putUtf8(zos, "fabric.mod.json",
                    "{\n"
                    + "  \"schemaVersion\": 1,\n"
                    + "  \"id\": \"t34a_rt1_fabric\",\n"
                    + "  \"version\": \"0.1.0\",\n"
                    + "  \"name\": \"T34a RT1 AW Probe\",\n"
                    + "  \"environment\": \"*\",\n"
                    + "  \"accessWidener\": \"t34a_rt1.accesswidener\",\n"
                    + "  \"entrypoints\": {\n"
                    + "    \"preLaunch\": [\"com.t34a.rt1.T34aRt1PreLaunch\"],\n"
                    + "    \"main\": [\"com.t34a.rt1.T34aRt1Main\"]\n"
                    + "  },\n"
                    + "  \"mixins\": [\"t34a_rt1.mixins.json\"]\n"
                    + "}\n");
            putUtf8(zos, "t34a_rt1.accesswidener",
                    "accessWidener\tv2\tintermediary\n"
                    + "accessible\tmethod\tnet/minecraft/class_1752\tmethod_40006\t(Lnet/minecraft/class_4970$class_4971;)Z\n");
            putUtf8(zos, "t34a_rt1.mixins.json",
                    "{\n"
                    + "  \"required\": true,\n"
                    + "  \"minVersion\": \"0.8\",\n"
                    + "  \"package\": \"com.t34a.rt1.mixin\",\n"
                    + "  \"compatibilityLevel\": \"JAVA_17\",\n"
                    + "  \"injectors\": {\"defaultRequire\": 1},\n"
                    + "  \"mixins\": [\"T34aRt1BoneMealMixin\"]\n"
                    + "}\n");
            putUtf8(zos, "t34a_rt1_late_furnace.mixins.json",
                    "{\n"
                    + "  \"required\": true,\n"
                    + "  \"minVersion\": \"0.8\",\n"
                    + "  \"package\": \"com.t34a.rt1.mixin\",\n"
                    + "  \"compatibilityLevel\": \"JAVA_17\",\n"
                    + "  \"injectors\": {\"defaultRequire\": 1},\n"
                    + "  \"mixins\": [\"T34aLateFurnaceMixin\"]\n"
                    + "}\n");
            putBytes(zos, "com/t34a/probe/T34aProbeHelper.class", helperBytes);
            putBytes(zos, "com/t34a/rt1/T34aRt1DirectAwCaller.class", callerCw.toByteArray());
            putBytes(zos, preCls + ".class", preCw.toByteArray());
            putBytes(zos, "com/t34a/rt1/T34aRt1Main.class", buildModInitCallingHelper("com/t34a/rt1/T34aRt1Main", "finishRt1"));
            putBytes(zos, "com/t34a/rt1/mixin/T34aLateFurnaceMixin.class", lfCw.toByteArray());
            putBytes(zos, "com/t34a/rt1/mixin/T34aRt1BoneMealMixin.class", bmMixinBytes);
        }

        // Companion D30 compat jar marking T34aRt1BoneMealMixin#onCtx so it hits Layer B REACTIVE retry directly
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(outDir.resolve("t34a_rt1_compat.jar")))) {
            putUtf8(zos, "META-INF/artynis-compat.json",
                    "{\n"
                    + "  \"schema_version\": 1,\n"
                    + "  \"id\": \"t34a_rt1_compat\",\n"
                    + "  \"version\": \"0.1.0\",\n"
                    + "  \"environment\": \"*\",\n"
                    + "  \"targets\": [{\"mod_id\": \"t34a_rt1_fabric\", \"loader\": \"fabric\", \"version_range\": \"=0.1.0\"}],\n"
                    + "  \"rules\": [\n"
                    + "    {\n"
                    + "      \"type\": \"retarget_injection\",\n"
                    + "      \"mixin\": \"com/t34a/rt1/mixin/T34aRt1BoneMealMixin\",\n"
                    + "      \"handler\": \"onCtx\",\n"
                    + "      \"annotation\": \"@ModifyVariable\",\n"
                    + "      \"at\": {\n"
                    + "        \"value\": \"INVOKE\",\n"
                    + "        \"target\": \"Lnet/minecraft/class_1752;method_7720(Lnet/minecraft/class_1799;Lnet/minecraft/class_1937;Lnet/minecraft/class_2338;)Z\"\n"
                    + "      }\n"
                    + "    }\n"
                    + "  ]\n"
                    + "}\n");
        }
    }

    private static byte[] buildBoneMealModifyVarMixin(String mixinInternal, String handlerName) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(V17, ACC_PUBLIC | ACC_ABSTRACT | ACC_SUPER, mixinInternal, null, "java/lang/Object", null);
        AnnotationVisitor av = cw.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", false);
        AnnotationVisitor arr = av.visitArray("value");
        arr.visit(null, Type.getObjectType("net/minecraft/class_1752"));
        arr.visitEnd();
        av.visit("remap", Boolean.FALSE);
        av.visitEnd();

        MethodVisitor mv = cw.visitMethod(ACC_PRIVATE, handlerName,
                "(Lnet/minecraft/class_1838;)Lnet/minecraft/class_1838;", null, null);
        AnnotationVisitor inj = mv.visitAnnotation("Lorg/spongepowered/asm/mixin/injection/ModifyVariable;", true);
        AnnotationVisitor mArr = inj.visitArray("method");
        mArr.visit(null, "method_7884(Lnet/minecraft/class_1838;)Lnet/minecraft/class_1269;");
        mArr.visitEnd();
        inj.visit("argsOnly", Boolean.TRUE);
        AnnotationVisitor at = inj.visitAnnotation("at", "Lorg/spongepowered/asm/mixin/injection/At;");
        at.visit("value", "INVOKE");
        at.visit("target", "Lnet/minecraft/class_1752;method_7720(Lnet/minecraft/class_1799;Lnet/minecraft/class_1937;Lnet/minecraft/class_2338;)Z");
        at.visitEnd();
        inj.visitEnd();
        mv.visitCode();
        mv.visitVarInsn(ALOAD, 1);
        mv.visitInsn(ARETURN);
        mv.visitMaxs(1, 2);
        mv.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    // ==================== RT2: Whole-class fallback refuses added <init> & AT-only wipeout ====================
    private static void buildRt2Jars(Path outDir, byte[] helperBytes) throws Exception {
        buildBrokenTargetTriggerJar(
                outDir.resolve("t34a_rt2a_ctor_fabric.jar"),
                "t34a_rt2a_ctor_fabric",
                "t34a_rt2a.mixins.json",
                "com/t34a/rt2a",
                "T34aHorseArmorBadMixin",
                "net/minecraft/class_4058",
                null
        );
        buildBrokenTargetTriggerJar(
                outDir.resolve("t34a_rt2b_at_fabric.jar"),
                "t34a_rt2b_at_fabric",
                "t34a_rt2b.mixins.json",
                "com/t34a/rt2b",
                "T34aUseOnContextBadMixin",
                "net/minecraft/class_1838",
                helperBytes
        );
    }

    private static void buildBrokenTargetTriggerJar(
            Path jarOut,
            String modId,
            String mixinCfgName,
            String pkgInternal,
            String mixinSimple,
            String targetInter,
            byte[] helperBytes
    ) throws Exception {
        String mainCls = pkgInternal + "/TriggerMain";
        ClassWriter mcw = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
        mcw.visit(V17, ACC_PUBLIC | ACC_SUPER, mainCls, null, "java/lang/Object",
                new String[]{"net/fabricmc/api/ModInitializer"});
        MethodVisitor init = mcw.visitMethod(ACC_PUBLIC, "<init>", "()V", null, null);
        init.visitCode();
        init.visitVarInsn(ALOAD, 0);
        init.visitMethodInsn(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        init.visitInsn(RETURN);
        init.visitMaxs(1, 1);
        init.visitEnd();

        MethodVisitor onInit = mcw.visitMethod(ACC_PUBLIC, "onInitialize", "()V", null, null);
        onInit.visitCode();
        Label ts = new Label(), te = new Label(), ch = new Label(), end = new Label();
        onInit.visitTryCatchBlock(ts, te, ch, "java/lang/Throwable");
        onInit.visitLabel(ts);
        onInit.visitLdcInsn(targetInter.replace('/', '.'));
        onInit.visitInsn(ICONST_0);
        onInit.visitLdcInsn(Type.getObjectType(mainCls));
        onInit.visitMethodInsn(INVOKEVIRTUAL, "java/lang/Class", "getClassLoader", "()Ljava/lang/ClassLoader;", false);
        onInit.visitMethodInsn(INVOKESTATIC, "java/lang/Class", "forName", "(Ljava/lang/String;ZLjava/lang/ClassLoader;)Ljava/lang/Class;", false);
        onInit.visitInsn(POP);
        onInit.visitLabel(te);
        onInit.visitJumpInsn(GOTO, end);
        onInit.visitLabel(ch);
        onInit.visitVarInsn(ASTORE, 1);
        onInit.visitTypeInsn(NEW, "java/lang/RuntimeException");
        onInit.visitInsn(DUP);
        onInit.visitVarInsn(ALOAD, 1);
        onInit.visitMethodInsn(INVOKESPECIAL, "java/lang/RuntimeException", "<init>", "(Ljava/lang/Throwable;)V", false);
        onInit.visitInsn(ATHROW);
        onInit.visitLabel(end);
        onInit.visitInsn(ICONST_0);
        onInit.visitMethodInsn(INVOKESTATIC, "java/lang/System", "exit", "(I)V", false);
        onInit.visitInsn(RETURN);
        onInit.visitMaxs(0, 0);
        onInit.visitEnd();
        mcw.visitEnd();

        String mixinInternal = pkgInternal + "/mixin/" + mixinSimple;
        ClassWriter xcw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        xcw.visit(V17, ACC_PUBLIC | ACC_ABSTRACT | ACC_SUPER, mixinInternal, null, "java/lang/Object", null);
        AnnotationVisitor av = xcw.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", false);
        AnnotationVisitor arr = av.visitArray("value");
        arr.visit(null, Type.getObjectType(targetInter));
        arr.visitEnd();
        av.visit("remap", Boolean.FALSE);
        av.visitEnd();
        MethodVisitor hmv = xcw.visitMethod(ACC_PRIVATE, "unresolvableHook",
                "(Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;)V", null, null);
        AnnotationVisitor inj = hmv.visitAnnotation("Lorg/spongepowered/asm/mixin/injection/Inject;", true);
        AnnotationVisitor mArr = inj.visitArray("method");
        mArr.visit(null, "t34aNonExistentMethod()V");
        mArr.visitEnd();
        AnnotationVisitor atArr = inj.visitArray("at");
        AnnotationVisitor at = atArr.visitAnnotation(null, "Lorg/spongepowered/asm/mixin/injection/At;");
        at.visit("value", "HEAD");
        at.visitEnd();
        atArr.visitEnd();
        inj.visitEnd();
        hmv.visitCode();
        hmv.visitInsn(RETURN);
        hmv.visitMaxs(0, 2);
        hmv.visitEnd();
        xcw.visitEnd();

        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(jarOut))) {
            putUtf8(zos, "fabric.mod.json",
                    "{\n"
                    + "  \"schemaVersion\": 1,\n"
                    + "  \"id\": \"" + modId + "\",\n"
                    + "  \"version\": \"0.1.0\",\n"
                    + "  \"environment\": \"*\",\n"
                    + "  \"entrypoints\": {\"main\": [\"" + mainCls.replace('/', '.') + "\"]},\n"
                    + "  \"mixins\": [\"" + mixinCfgName + "\"]\n"
                    + "}\n");
            putUtf8(zos, mixinCfgName,
                    "{\n"
                    + "  \"required\": true,\n"
                    + "  \"minVersion\": \"0.8\",\n"
                    + "  \"package\": \"" + (pkgInternal + "/mixin").replace('/', '.') + "\",\n"
                    + "  \"compatibilityLevel\": \"JAVA_17\",\n"
                    + "  \"injectors\": {\"defaultRequire\": 1},\n"
                    + "  \"mixins\": [\"" + mixinSimple + "\"]\n"
                    + "}\n");
            if (helperBytes != null) {
                putBytes(zos, "com/t34a/probe/T34aProbeHelper.class", helperBytes);
                putBytes(zos, mainCls + ".class", buildModInitCallingHelper(mainCls, "finishRt2b"));
            } else {
                putBytes(zos, mainCls + ".class", mcw.toByteArray());
            }
            putBytes(zos, mixinInternal + ".class", xcw.toByteArray());
        }
    }

    // ==================== RT3: PreLaunch BackgroundScanHandler <-> IMixinConfigPlugin deadlock ====================
    private static void buildRt3Jars(Path outDir, byte[] helperBytes) throws Exception {
        // Forge mod with IMixinConfigPlugin calling LoadingModList.getModFileById(...).getFile().getScanResult() in onLoad()
        String pluginCls = "com/t34a/rt3/T34aForgeScanPlugin";
        ClassWriter pcw = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
        pcw.visit(V17, ACC_PUBLIC | ACC_SUPER, pluginCls, null, "java/lang/Object",
                new String[]{"org/spongepowered/asm/mixin/extensibility/IMixinConfigPlugin"});
        MethodVisitor pInit = pcw.visitMethod(ACC_PUBLIC, "<init>", "()V", null, null);
        pInit.visitCode();
        pInit.visitVarInsn(ALOAD, 0);
        pInit.visitMethodInsn(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        pInit.visitInsn(RETURN);
        pInit.visitMaxs(1, 1);
        pInit.visitEnd();

        MethodVisitor onLoad = pcw.visitMethod(ACC_PUBLIC, "onLoad", "(Ljava/lang/String;)V", null, null);
        onLoad.visitCode();
        onLoad.visitMethodInsn(INVOKESTATIC, "net/minecraftforge/fml/loading/FMLLoader", "getLoadingModList",
                "()Lnet/minecraftforge/fml/loading/LoadingModList;", false);
        onLoad.visitLdcInsn("t34a_rt3_forge");
        onLoad.visitMethodInsn(INVOKEVIRTUAL, "net/minecraftforge/fml/loading/LoadingModList", "getModFileById",
                "(Ljava/lang/String;)Lnet/minecraftforge/fml/loading/moddiscovery/ModFileInfo;", false);
        onLoad.visitMethodInsn(INVOKEVIRTUAL, "net/minecraftforge/fml/loading/moddiscovery/ModFileInfo", "getFile",
                "()Lnet/minecraftforge/fml/loading/moddiscovery/ModFile;", false);
        onLoad.visitMethodInsn(INVOKEVIRTUAL, "net/minecraftforge/fml/loading/moddiscovery/ModFile", "getScanResult",
                "()Lnet/minecraftforge/forgespi/language/ModFileScanData;", false);
        Label nonNull = new Label();
        onLoad.visitJumpInsn(IFNONNULL, nonNull);
        onLoad.visitInsn(RETURN);
        onLoad.visitLabel(nonNull);
        onLoad.visitLdcInsn("t34a.rt3.plugin_scan_ok");
        onLoad.visitLdcInsn("true");
        onLoad.visitMethodInsn(INVOKESTATIC, "java/lang/System", "setProperty",
                "(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;", false);
        onLoad.visitInsn(POP);
        onLoad.visitInsn(RETURN);
        onLoad.visitMaxs(0, 0);
        onLoad.visitEnd();

        MethodVisitor getRef = pcw.visitMethod(ACC_PUBLIC, "getRefMapperConfig", "()Ljava/lang/String;", null, null);
        getRef.visitCode();
        getRef.visitInsn(ACONST_NULL);
        getRef.visitInsn(ARETURN);
        getRef.visitMaxs(1, 1);
        getRef.visitEnd();

        MethodVisitor should = pcw.visitMethod(ACC_PUBLIC, "shouldApplyMixin", "(Ljava/lang/String;Ljava/lang/String;)Z", null, null);
        should.visitCode();
        should.visitInsn(ICONST_1);
        should.visitInsn(IRETURN);
        should.visitMaxs(1, 3);
        should.visitEnd();

        MethodVisitor acc = pcw.visitMethod(ACC_PUBLIC, "acceptTargets", "(Ljava/util/Set;Ljava/util/Set;)V", null, null);
        acc.visitCode();
        acc.visitInsn(RETURN);
        acc.visitMaxs(0, 3);
        acc.visitEnd();

        MethodVisitor gm = pcw.visitMethod(ACC_PUBLIC, "getMixins", "()Ljava/util/List;", null, null);
        gm.visitCode();
        gm.visitInsn(ACONST_NULL);
        gm.visitInsn(ARETURN);
        gm.visitMaxs(1, 1);
        gm.visitEnd();

        String applyDesc = "(Ljava/lang/String;Lorg/objectweb/asm/tree/ClassNode;Ljava/lang/String;Lorg/spongepowered/asm/mixin/extensibility/IMixinInfo;)V";
        for (String mn : new String[]{"preApply", "postApply"}) {
            MethodVisitor amv = pcw.visitMethod(ACC_PUBLIC, mn, applyDesc, null, null);
            amv.visitCode();
            amv.visitInsn(RETURN);
            amv.visitMaxs(0, 5);
            amv.visitEnd();
        }
        pcw.visitEnd();

        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(outDir.resolve("t34a_rt3_forge.jar")))) {
            putUtf8(zos, "META-INF/MANIFEST.MF", "Manifest-Version: 1.0\r\nMixinConfigs: t34a_rt3_forge.mixins.json\r\n\r\n");
            putUtf8(zos, "META-INF/mods.toml",
                    "modLoader=\"javafml\"\n"
                    + "loaderVersion=\"[47,)\"\n"
                    + "license=\"LGPL-2.1-only\"\n"
                    + "[[mods]]\n"
                    + "modId=\"t34a_rt3_forge\"\n"
                    + "version=\"0.1.0\"\n"
                    + "displayName=\"T34a RT3 Forge Scan Plugin Probe\"\n");
            putUtf8(zos, "t34a_rt3_forge.mixins.json",
                    "{\n"
                    + "  \"required\": true,\n"
                    + "  \"minVersion\": \"0.8\",\n"
                    + "  \"package\": \"com.t34a.rt3.mixin\",\n"
                    + "  \"plugin\": \"com.t34a.rt3.T34aForgeScanPlugin\",\n"
                    + "  \"compatibilityLevel\": \"JAVA_17\",\n"
                    + "  \"mixins\": []\n"
                    + "}\n");
            putBytes(zos, pluginCls + ".class", pcw.toByteArray());
            putBytes(zos, "com/t34a/rt3/T34aRt3ForgeMod.class",
                    buildAnnotatedForgeModClass("com/t34a/rt3/T34aRt3ForgeMod", "t34a_rt3_forge"));
        }

        // Fabric mod whose PreLaunchEntrypoint runs after ArtynisPreLaunch, lets BackgroundScanHandler begin scanning
        // minecraft, registers a late config, and triggers class loading (entering checkSelect -> T34aForgeScanPlugin.onLoad)
        String fPre = "com/t34a/rt3/T34aRt3LatePreLaunch";
        ClassWriter fpcw = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
        fpcw.visit(V17, ACC_PUBLIC | ACC_SUPER, fPre, null, "java/lang/Object",
                new String[]{"net/fabricmc/loader/api/entrypoint/PreLaunchEntrypoint"});
        MethodVisitor fpInit = fpcw.visitMethod(ACC_PUBLIC, "<init>", "()V", null, null);
        fpInit.visitCode();
        fpInit.visitVarInsn(ALOAD, 0);
        fpInit.visitMethodInsn(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        fpInit.visitInsn(RETURN);
        fpInit.visitMaxs(1, 1);
        fpInit.visitEnd();

        MethodVisitor fpRun = fpcw.visitMethod(ACC_PUBLIC, "onPreLaunch", "()V", null, null);
        fpRun.visitCode();
        Label ts = new Label(), te = new Label(), ch = new Label(), end = new Label();
        fpRun.visitTryCatchBlock(ts, te, ch, "java/lang/Throwable");
        fpRun.visitLabel(ts);
        fpRun.visitLdcInsn(80L);
        fpRun.visitMethodInsn(INVOKESTATIC, "java/lang/Thread", "sleep", "(J)V", false);
        fpRun.visitLdcInsn("t34a_rt3_late_fabric.mixins.json");
        fpRun.visitMethodInsn(INVOKESTATIC, "org/spongepowered/asm/mixin/Mixins", "addConfiguration", "(Ljava/lang/String;)V", false);
        fpRun.visitLdcInsn("net.minecraft.class_2338");
        fpRun.visitInsn(ICONST_0);
        fpRun.visitLdcInsn(Type.getObjectType(fPre));
        fpRun.visitMethodInsn(INVOKEVIRTUAL, "java/lang/Class", "getClassLoader", "()Ljava/lang/ClassLoader;", false);
        fpRun.visitMethodInsn(INVOKESTATIC, "java/lang/Class", "forName", "(Ljava/lang/String;ZLjava/lang/ClassLoader;)Ljava/lang/Class;", false);
        fpRun.visitInsn(POP);
        fpRun.visitLabel(te);
        fpRun.visitJumpInsn(GOTO, end);
        fpRun.visitLabel(ch);
        fpRun.visitVarInsn(ASTORE, 1);
        fpRun.visitTypeInsn(NEW, "java/lang/RuntimeException");
        fpRun.visitInsn(DUP);
        fpRun.visitVarInsn(ALOAD, 1);
        fpRun.visitMethodInsn(INVOKESPECIAL, "java/lang/RuntimeException", "<init>", "(Ljava/lang/Throwable;)V", false);
        fpRun.visitInsn(ATHROW);
        fpRun.visitLabel(end);
        fpRun.visitInsn(RETURN);
        fpRun.visitMaxs(0, 0);
        fpRun.visitEnd();
        fpcw.visitEnd();

        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(outDir.resolve("zzz_t34a_rt3_fabric.jar")))) {
            putUtf8(zos, "fabric.mod.json",
                    "{\n"
                    + "  \"schemaVersion\": 1,\n"
                    + "  \"id\": \"zzz_t34a_rt3_fabric\",\n"
                    + "  \"version\": \"0.1.0\",\n"
                    + "  \"environment\": \"*\",\n"
                    + "  \"entrypoints\": {\n"
                    + "    \"preLaunch\": [\"com.t34a.rt3.T34aRt3LatePreLaunch\"],\n"
                    + "    \"main\": [\"com.t34a.rt3.T34aRt3Main\"]\n"
                    + "  }\n"
                    + "}\n");
            putUtf8(zos, "t34a_rt3_late_fabric.mixins.json",
                    "{\n"
                    + "  \"required\": true,\n"
                    + "  \"minVersion\": \"0.8\",\n"
                    + "  \"package\": \"com.t34a.rt3.mixin\",\n"
                    + "  \"compatibilityLevel\": \"JAVA_17\",\n"
                    + "  \"mixins\": []\n"
                    + "}\n");
            putBytes(zos, "com/t34a/probe/T34aProbeHelper.class", helperBytes);
            putBytes(zos, fPre + ".class", fpcw.toByteArray());
            putBytes(zos, "com/t34a/rt3/T34aRt3Main.class", buildModInitCallingHelper("com/t34a/rt3/T34aRt3Main", "finishRt3"));
        }
    }

    // ==================== RT4: BridgeEmitter transfers @Group onto adapted bridge ====================
    private static void buildRt4Jars(Path outDir, byte[] helperBytes) throws Exception {
        String mixinInternal = "com/t34a/rt4/mixin/T34aGroupBucketMixin";
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(V17, ACC_PUBLIC | ACC_ABSTRACT | ACC_SUPER, mixinInternal, null, "java/lang/Object", null);
        AnnotationVisitor av = cw.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", false);
        AnnotationVisitor arr = av.visitArray("value");
        arr.visit(null, Type.getObjectType("net/minecraft/class_1755"));
        arr.visitEnd();
        av.visit("remap", Boolean.FALSE);
        av.visitEnd();

        String hDesc = "(Lnet/minecraft/class_1657;Lnet/minecraft/class_1937;Lnet/minecraft/class_2338;"
                + "Lnet/minecraft/class_3965;Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfoReturnable;)V";
        String targetSel = "method_7731(Lnet/minecraft/class_1657;Lnet/minecraft/class_1937;"
                + "Lnet/minecraft/class_2338;Lnet/minecraft/class_3965;)Z";

        // Handler 1: adapted by Rule 3 via BridgeEmitter onto Forge 5-arg emptyContents
        MethodVisitor h1 = cw.visitMethod(ACC_PRIVATE, "onBucketPlaySound", hDesc, null, null);
        AnnotationVisitor g1 = h1.visitAnnotation("Lorg/spongepowered/asm/mixin/injection/Group;", false);
        g1.visit("name", "t34aBucketGroup");
        g1.visit("min", 1);
        g1.visit("max", 1);
        g1.visitEnd();
        AnnotationVisitor i1 = h1.visitAnnotation("Lorg/spongepowered/asm/mixin/injection/Inject;", true);
        AnnotationVisitor mArr1 = i1.visitArray("method");
        mArr1.visit(null, targetSel);
        mArr1.visitEnd();
        AnnotationVisitor atArr1 = i1.visitArray("at");
        AnnotationVisitor at1 = atArr1.visitAnnotation(null, "Lorg/spongepowered/asm/mixin/injection/At;");
        at1.visit("value", "INVOKE");
        at1.visit("target", "Lnet/minecraft/class_1755;method_7727(Lnet/minecraft/class_1657;Lnet/minecraft/class_1936;Lnet/minecraft/class_2338;)V");
        at1.visitEnd();
        atArr1.visitEnd();
        i1.visitEnd();
        h1.visitCode();
        h1.visitInsn(RETURN);
        h1.visitMaxs(0, 6);
        h1.visitEnd();

        // Handler 2: backup @Group candidate targeting absent legacy call (0 matches in both vanilla and Forge)
        MethodVisitor h2 = cw.visitMethod(ACC_PRIVATE, "onBucketLegacyFallback", hDesc, null, null);
        AnnotationVisitor g2 = h2.visitAnnotation("Lorg/spongepowered/asm/mixin/injection/Group;", false);
        g2.visit("name", "t34aBucketGroup");
        g2.visit("min", 1);
        g2.visit("max", 1);
        g2.visitEnd();
        AnnotationVisitor i2 = h2.visitAnnotation("Lorg/spongepowered/asm/mixin/injection/Inject;", true);
        AnnotationVisitor mArr2 = i2.visitArray("method");
        mArr2.visit(null, targetSel);
        mArr2.visitEnd();
        AnnotationVisitor atArr2 = i2.visitArray("at");
        AnnotationVisitor at2 = atArr2.visitAnnotation(null, "Lorg/spongepowered/asm/mixin/injection/At;");
        at2.visit("value", "INVOKE");
        at2.visit("target", "Lnet/minecraft/class_1755;t34aAbsentLegacyCall()V");
        at2.visitEnd();
        atArr2.visitEnd();
        i2.visitEnd();
        h2.visitCode();
        h2.visitInsn(RETURN);
        h2.visitMaxs(0, 6);
        h2.visitEnd();
        cw.visitEnd();

        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(outDir.resolve("t34a_rt4_fabric.jar")))) {
            putUtf8(zos, "fabric.mod.json",
                    "{\n"
                    + "  \"schemaVersion\": 1,\n"
                    + "  \"id\": \"t34a_rt4_fabric\",\n"
                    + "  \"version\": \"0.1.0\",\n"
                    + "  \"environment\": \"*\",\n"
                    + "  \"entrypoints\": {\"main\": [\"com.t34a.rt4.T34aRt4Main\"]},\n"
                    + "  \"mixins\": [\"t34a_rt4.mixins.json\"]\n"
                    + "}\n");
            putUtf8(zos, "t34a_rt4.mixins.json",
                    "{\n"
                    + "  \"required\": true,\n"
                    + "  \"minVersion\": \"0.8\",\n"
                    + "  \"package\": \"com.t34a.rt4.mixin\",\n"
                    + "  \"compatibilityLevel\": \"JAVA_17\",\n"
                    + "  \"injectors\": {\"defaultRequire\": 1},\n"
                    + "  \"mixins\": [\"T34aGroupBucketMixin\"]\n"
                    + "}\n");
            putBytes(zos, "com/t34a/probe/T34aProbeHelper.class", helperBytes);
            putBytes(zos, "com/t34a/rt4/T34aRt4Main.class", buildModInitCallingHelper("com/t34a/rt4/T34aRt4Main", "finishRt4"));
            putBytes(zos, mixinInternal + ".class", cw.toByteArray());
        }
    }

    // ==================== RT5: classifyFromMixinBytecode reads patchedClasses -> single-method fallback ====================
    private static void buildRt5Jars(Path outDir, byte[] helperBytes) throws Exception {
        String mixinA = "com/t34a/rt5/mixin/T34aRt5HigherPriorityMixin";
        ClassWriter acw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        acw.visit(V17, ACC_PUBLIC | ACC_ABSTRACT | ACC_SUPER, mixinA, null, "java/lang/Object", null);
        AnnotationVisitor aav = acw.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", false);
        AnnotationVisitor aarr = aav.visitArray("value");
        aarr.visit(null, Type.getObjectType("net/minecraft/class_1752"));
        aarr.visitEnd();
        aav.visit("priority", 1100);
        aav.visit("remap", Boolean.FALSE);
        aav.visitEnd();

        MethodVisitor amv = acw.visitMethod(ACC_PRIVATE | ACC_STATIC, "claimForgeApplyBonemeal",
                "(Lnet/minecraft/class_1799;Lnet/minecraft/class_1937;Lnet/minecraft/class_2338;Lnet/minecraft/class_1657;)Z", null, null);
        AnnotationVisitor ared = amv.visitAnnotation("Lorg/spongepowered/asm/mixin/injection/Redirect;", true);
        AnnotationVisitor amArr = ared.visitArray("method");
        amArr.visit(null, "method_7884(Lnet/minecraft/class_1838;)Lnet/minecraft/class_1269;");
        amArr.visitEnd();
        ared.visit("require", 0);
        ared.visit("remap", Boolean.FALSE);
        AnnotationVisitor aat = ared.visitAnnotation("at", "Lorg/spongepowered/asm/mixin/injection/At;");
        aat.visit("value", "INVOKE");
        aat.visit("target", "Lnet/minecraft/class_1752;applyBonemeal(Lnet/minecraft/class_1799;Lnet/minecraft/class_1937;Lnet/minecraft/class_2338;Lnet/minecraft/class_1657;)Z");
        aat.visitEnd();
        ared.visitEnd();
        amv.visitCode();
        amv.visitInsn(ICONST_0);
        amv.visitInsn(IRETURN);
        amv.visitMaxs(1, 4);
        amv.visitEnd();
        acw.visitEnd();

        String mixinB = "com/t34a/rt5/mixin/T34aRt5BoneMealMixin";
        ClassWriter bcw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        bcw.visit(V17, ACC_PUBLIC | ACC_ABSTRACT | ACC_SUPER, mixinB, null, "java/lang/Object", null);
        AnnotationVisitor bav = bcw.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", false);
        AnnotationVisitor barr = bav.visitArray("value");
        barr.visit(null, Type.getObjectType("net/minecraft/class_1752"));
        barr.visitEnd();
        bav.visit("priority", 1000);
        bav.visit("remap", Boolean.FALSE);
        bav.visitEnd();

        MethodVisitor hCollision = bcw.visitMethod(ACC_PRIVATE | ACC_STATIC, "redirectGrow",
                "(Lnet/minecraft/class_1799;Lnet/minecraft/class_1937;Lnet/minecraft/class_2338;Lnet/minecraft/class_1657;)Z", null, null);
        hCollision.visitAnnotation("Lorg/spongepowered/asm/mixin/Unique;", true).visitEnd();
        hCollision.visitCode();
        hCollision.visitInsn(ICONST_0);
        hCollision.visitInsn(IRETURN);
        hCollision.visitMaxs(1, 4);
        hCollision.visitEnd();

        MethodVisitor bmv = bcw.visitMethod(ACC_PRIVATE | ACC_STATIC, "redirectGrow",
                "(Lnet/minecraft/class_1799;Lnet/minecraft/class_1937;Lnet/minecraft/class_2338;)Z", null, null);
        AnnotationVisitor bred = bmv.visitAnnotation("Lorg/spongepowered/asm/mixin/injection/Redirect;", true);
        AnnotationVisitor bmArr = bred.visitArray("method");
        bmArr.visit(null, "method_7884(Lnet/minecraft/class_1838;)Lnet/minecraft/class_1269;");
        bmArr.visitEnd();
        bred.visit("require", 1);
        bred.visit("remap", Boolean.FALSE);
        AnnotationVisitor bat = bred.visitAnnotation("at", "Lorg/spongepowered/asm/mixin/injection/At;");
        bat.visit("value", "INVOKE");
        bat.visit("target", "Lnet/minecraft/class_1752;method_7720(Lnet/minecraft/class_1799;Lnet/minecraft/class_1937;Lnet/minecraft/class_2338;)Z");
        bat.visitEnd();
        bred.visitEnd();
        bmv.visitCode();
        bmv.visitInsn(ICONST_0);
        bmv.visitInsn(IRETURN);
        bmv.visitMaxs(1, 3);
        bmv.visitEnd();
        bcw.visitEnd();

        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(outDir.resolve("t34a_rt5_fabric.jar")))) {
            putUtf8(zos, "fabric.mod.json",
                    "{\n"
                    + "  \"schemaVersion\": 1,\n"
                    + "  \"id\": \"t34a_rt5_fabric\",\n"
                    + "  \"version\": \"0.1.0\",\n"
                    + "  \"environment\": \"*\",\n"
                    + "  \"entrypoints\": {\"main\": [\"com.t34a.rt5.T34aRt5Main\"]},\n"
                    + "  \"mixins\": [\"t34a_rt5.mixins.json\"]\n"
                    + "}\n");
            putUtf8(zos, "t34a_rt5.mixins.json",
                    "{\n"
                    + "  \"required\": true,\n"
                    + "  \"minVersion\": \"0.8\",\n"
                    + "  \"package\": \"com.t34a.rt5.mixin\",\n"
                    + "  \"compatibilityLevel\": \"JAVA_17\",\n"
                    + "  \"injectors\": {\"defaultRequire\": 1},\n"
                    + "  \"mixins\": [\"T34aRt5HigherPriorityMixin\", \"T34aRt5BoneMealMixin\"]\n"
                    + "}\n");
            putBytes(zos, "com/t34a/probe/T34aProbeHelper.class", helperBytes);
            putBytes(zos, "com/t34a/rt5/T34aRt5Main.class", buildModInitCallingHelper("com/t34a/rt5/T34aRt5Main", "finishRt5"));
            putBytes(zos, mixinA + ".class", acw.toByteArray());
            putBytes(zos, mixinB + ".class", bcw.toByteArray());
        }
    }

    // ==================== RT6: Forge reflection on Fabric BlockEntity subclass for ambiguous SRG ====================
    private static void buildRt6Jars(Path outDir, byte[] helperBytes) throws Exception {
        // Fabric mod defining T34aFabricBlockEntity extends net/minecraft/class_2586 (BlockEntity)
        ClassWriter subCw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        subCw.visit(V17, ACC_PUBLIC | ACC_ABSTRACT | ACC_SUPER,
                "com/t34a/rt6/T34aFabricBlockEntity", null, "net/minecraft/class_2586", null);
        subCw.visitEnd();

        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(outDir.resolve("t34a_rt6_fabric.jar")))) {
            putUtf8(zos, "fabric.mod.json",
                    "{\n"
                    + "  \"schemaVersion\": 1,\n"
                    + "  \"id\": \"t34a_rt6_fabric\",\n"
                    + "  \"version\": \"0.1.0\",\n"
                    + "  \"environment\": \"*\",\n"
                    + "  \"entrypoints\": {\"main\": [\"com.t34a.rt6.T34aRt6Main\"]}\n"
                    + "}\n");
            putBytes(zos, "com/t34a/probe/T34aProbeHelper.class", helperBytes);
            putBytes(zos, "com/t34a/rt6/T34aFabricBlockEntity.class", subCw.toByteArray());
            putBytes(zos, "com/t34a/rt6/T34aRt6Main.class", buildModInitCallingHelper("com/t34a/rt6/T34aRt6Main", "finishRt6"));
        }

        // Unmodified Forge mod calling cls.getMethod("m_58483_"), cls.getMethod("m_58483_", null), and Lookup.findVirtual
        ClassWriter refCw = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
        refCw.visit(V17, ACC_PUBLIC | ACC_SUPER, "com/t34a/rt6/T34aForgeReflector", null, "java/lang/Object", null);
        MethodVisitor mv = refCw.visitMethod(ACC_PUBLIC | ACC_STATIC, "probeReflection", "(Ljava/lang/Class;)Z", null,
                new String[]{"java/lang/Throwable"});
        mv.visitCode();
        // 1) cls.getMethod("m_58483_", new Class[0])
        mv.visitVarInsn(ALOAD, 0);
        mv.visitLdcInsn("m_58483_");
        mv.visitInsn(ICONST_0);
        mv.visitTypeInsn(ANEWARRAY, "java/lang/Class");
        mv.visitMethodInsn(INVOKEVIRTUAL, "java/lang/Class", "getMethod",
                "(Ljava/lang/String;[Ljava/lang/Class;)Ljava/lang/reflect/Method;", false);
        mv.visitVarInsn(ASTORE, 1);
        // 2) cls.getMethod("m_58483_", (Class<?>[]) null)
        mv.visitVarInsn(ALOAD, 0);
        mv.visitLdcInsn("m_58483_");
        mv.visitInsn(ACONST_NULL);
        mv.visitTypeInsn(CHECKCAST, "[Ljava/lang/Class;");
        mv.visitMethodInsn(INVOKEVIRTUAL, "java/lang/Class", "getMethod",
                "(Ljava/lang/String;[Ljava/lang/Class;)Ljava/lang/reflect/Method;", false);
        mv.visitVarInsn(ASTORE, 2);
        // 3) MethodHandles.publicLookup().findVirtual(cls, "m_58483_", MethodType.methodType(Packet.class))
        mv.visitMethodInsn(INVOKESTATIC, "java/lang/invoke/MethodHandles", "publicLookup",
                "()Ljava/lang/invoke/MethodHandles$Lookup;", false);
        mv.visitVarInsn(ALOAD, 0);
        mv.visitLdcInsn("m_58483_");
        mv.visitLdcInsn(Type.getObjectType("net/minecraft/network/protocol/Packet"));
        mv.visitMethodInsn(INVOKESTATIC, "java/lang/invoke/MethodType", "methodType",
                "(Ljava/lang/Class;)Ljava/lang/invoke/MethodType;", false);
        mv.visitMethodInsn(INVOKEVIRTUAL, "java/lang/invoke/MethodHandles$Lookup", "findVirtual",
                "(Ljava/lang/Class;Ljava/lang/String;Ljava/lang/invoke/MethodType;)Ljava/lang/invoke/MethodHandle;", false);
        mv.visitVarInsn(ASTORE, 3);

        Label fail = new Label();
        mv.visitVarInsn(ALOAD, 1);
        mv.visitJumpInsn(IFNULL, fail);
        mv.visitVarInsn(ALOAD, 2);
        mv.visitJumpInsn(IFNULL, fail);
        mv.visitVarInsn(ALOAD, 3);
        mv.visitJumpInsn(IFNULL, fail);
        mv.visitInsn(ICONST_1);
        mv.visitInsn(IRETURN);
        mv.visitLabel(fail);
        mv.visitInsn(ICONST_0);
        mv.visitInsn(IRETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
        refCw.visitEnd();

        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(outDir.resolve("t34a_rt6_forge.jar")))) {
            putUtf8(zos, "META-INF/MANIFEST.MF", "Manifest-Version: 1.0\r\n\r\n");
            putUtf8(zos, "META-INF/mods.toml",
                    "modLoader=\"javafml\"\n"
                    + "loaderVersion=\"[47,)\"\n"
                    + "license=\"LGPL-2.1-only\"\n"
                    + "[[mods]]\n"
                    + "modId=\"t34a_rt6_forge\"\n"
                    + "version=\"0.1.0\"\n"
                    + "displayName=\"T34a RT6 Forge Subclass Reflection Probe\"\n");
            putBytes(zos, "com/t34a/rt6/T34aRt6ForgeMod.class",
                    buildAnnotatedForgeModClass("com/t34a/rt6/T34aRt6ForgeMod", "t34a_rt6_forge"));
            putBytes(zos, "com/t34a/rt6/T34aForgeReflector.class", refCw.toByteArray());
        }
    }
}
'''


def build_probe_jars(low_priority: bool) -> None:
    if BUILD_DIR.exists():
        shutil.rmtree(BUILD_DIR)
    classes_dir = BUILD_DIR / "classes"
    src_dir = BUILD_DIR / "src"
    helper_dir = src_dir / "com" / "t34a" / "probe"
    classes_dir.mkdir(parents=True, exist_ok=True)
    helper_dir.mkdir(parents=True, exist_ok=True)
    JARS_DIR.mkdir(parents=True, exist_ok=True)

    asm_jar = find_jar(CACHE / "forge-client" / "libraries", "asm-9.*.jar")
    helper_src = helper_dir / "T34aProbeHelper.java"
    builder_src = src_dir / "T34aProbeJarBuilder.java"
    helper_src.write_text(PROBE_HELPER_JAVA_SRC, encoding="utf-8")
    builder_src.write_text(BUILDER_JAVA_SRC, encoding="utf-8")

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
            f"-Dt34a.builder.classes.dir={classes_dir}",
            "-cp", os.pathsep.join([str(classes_dir), str(asm_jar)]),
            "T34aProbeJarBuilder",
            str(JARS_DIR),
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


def launch_knot_server(
    *,
    scenario_name: str,
    mod_jars: list[Path],
    extra_jvm_args: list[str],
    max_threads: int,
    timeout_s: int = 150,
) -> tuple[int, bool, int, list[str]]:
    run_dir = CACHE / "t34a-runs" / scenario_name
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
        *extra_jvm_args,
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
    return proc.returncode, timed_out, elapsed_ms, lines


def run_probe_scenario(
    *,
    scenario_name: str,
    mod_jars: list[Path],
    out_prop: str,
    out_json: Path,
    max_threads: int,
    timeout_s: int = 150,
    extra_jvm_args: list[str] | None = None,
) -> dict:
    if out_json.exists():
        out_json.unlink()
    args = [f"-D{out_prop}={out_json}"]
    if extra_jvm_args:
        args.extend(extra_jvm_args)

    rc, timed_out, elapsed_ms, lines = launch_knot_server(
        scenario_name=scenario_name,
        mod_jars=mod_jars,
        extra_jvm_args=args,
        max_threads=max_threads,
        timeout_s=timeout_s,
    )
    payload: dict = {}
    if out_json.is_file():
        try:
            payload = json.loads(out_json.read_text(encoding="utf-8"))
        except Exception as exc:
            payload = {"parse_error": str(exc)}

    passed = (not timed_out) and rc == 0 and bool(payload.get("passed"))
    res = {
        "scenario": scenario_name,
        "passed": passed,
        "exit_code": rc,
        "timed_out": timed_out,
        "elapsed_ms": elapsed_ms,
        "probe_output": payload,
        "log_tail": lines[-25:],
    }
    print(
        f"[t34a] {scenario_name:48s} passed={passed} exit={rc} timed_out={timed_out} elapsed={elapsed_ms}ms",
        flush=True,
    )
    return res


def run_rt2_whole_class_fallback_scenario(max_threads: int) -> dict:
    out_b = OUT_ANALYSIS / "t34a_rt2b.json"
    if out_b.exists():
        out_b.unlink()

    rc_a, to_a, ms_a, lines_a = launch_knot_server(
        scenario_name="t34a_rt2a_ctor_refusal",
        mod_jars=[JARS_DIR / "t34a_rt2a_ctor_fabric.jar"],
        extra_jvm_args=[],
        max_threads=max_threads,
        timeout_s=150,
    )
    text_a = chr(10).join(lines_a)
    whole_reverted_a = "net/minecraft/class_4058#<class>" in text_a
    saw_refusal_a = "net/minecraft/class_4058 cannot be restored to vanilla, Forge code uses" in text_a
    saw_ctor_a = "<init>(ILnet/minecraft/class_2960;Lnet/minecraft/class_1792$class_1793;)V" in text_a
    ok_a = (not to_a) and (not whole_reverted_a) and saw_refusal_a and saw_ctor_a

    rc_b, to_b, ms_b, lines_b = launch_knot_server(
        scenario_name="t34a_rt2b_at_only_no_wipeout",
        mod_jars=[JARS_DIR / "t34a_rt2b_at_fabric.jar"],
        extra_jvm_args=[f"-Dt34a.rt2b.out={out_b}"],
        max_threads=max_threads,
        timeout_s=150,
    )
    text_b = chr(10).join(lines_b)
    payload_b = json.loads(out_b.read_text(encoding="utf-8")) if out_b.is_file() else {}
    whole_reverted_b = ("net/minecraft/class_1838#<class>" in text_b) or bool(payload_b.get("whole_reverted", True))
    ctor_public_b = bool(payload_b.get("ctor_public", False))
    ok_b = (not to_b) and rc_b == 0 and (not whole_reverted_b) and ctor_public_b

    passed = ok_a and ok_b
    res = {
        "scenario": "t34a_rt2_whole_class_fallback_ctor_and_at",
        "passed": passed,
        "elapsed_ms": ms_a + ms_b,
        "rt2a_ctor_refusal": {
            "passed": ok_a,
            "exit_code": rc_a,
            "timed_out": to_a,
            "whole_class_reverted": whole_reverted_a,
            "saw_refusal_log": saw_refusal_a,
            "saw_ctor_in_log": saw_ctor_a,
            "log_tail": lines_a[-20:],
        },
        "rt2b_at_only_no_wipeout": {
            "passed": ok_b,
            "exit_code": rc_b,
            "timed_out": to_b,
            "whole_class_reverted": whole_reverted_b,
            "ctor_public": ctor_public_b,
            "probe_output": payload_b,
            "log_tail": lines_b[-20:],
        },
    }
    print(
        f"[t34a] {'t34a_rt2_whole_class_fallback_ctor_and_at':48s} passed={passed} rt2a={ok_a} rt2b={ok_b}",
        flush=True,
    )
    return res


def main() -> int:
    low_priority = default_low_priority()
    max_threads = default_max_threads()
    OUT_ANALYSIS.mkdir(parents=True, exist_ok=True)

    for required in (FABRIC_API_JAR, FORGE_UNIV_JAR, KERNEL_JAR, PATCHES_JAR):
        if not required.is_file():
            raise FileNotFoundError(f"Missing required artifact for T34a runtime probes: {required}")

    build_probe_jars(low_priority)

    scenarios = [
        run_probe_scenario(
            scenario_name="t34a_rt1_aw_preserved_on_fallback",
            mod_jars=[
                JARS_DIR / "t34a_rt1_fabric.jar",
                JARS_DIR / "t34a_rt1_compat.jar",
            ],
            out_prop="t34a.rt1.out",
            out_json=OUT_ANALYSIS / "t34a_rt1.json",
            max_threads=max_threads,
        ),
        run_rt2_whole_class_fallback_scenario(max_threads),
        run_probe_scenario(
            scenario_name="t34a_rt3_prelaunch_plugin_deadlock",
            mod_jars=[
                JARS_DIR / "t34a_rt3_forge.jar",
                JARS_DIR / "zzz_t34a_rt3_fabric.jar",
            ],
            out_prop="t34a.rt3.out",
            out_json=OUT_ANALYSIS / "t34a_rt3.json",
            max_threads=max_threads,
            timeout_s=35,
        ),
        run_probe_scenario(
            scenario_name="t34a_rt4_bridge_emitter_group_preserved",
            mod_jars=[
                JARS_DIR / "t34a_rt4_fabric.jar",
            ],
            out_prop="t34a.rt4.out",
            out_json=OUT_ANALYSIS / "t34a_rt4.json",
            max_threads=max_threads,
        ),
        run_probe_scenario(
            scenario_name="t34a_rt5_adapted_mixin_single_method_fallback",
            mod_jars=[
                JARS_DIR / "t34a_rt5_fabric.jar",
            ],
            out_prop="t34a.rt5.out",
            out_json=OUT_ANALYSIS / "t34a_rt5.json",
            max_threads=max_threads,
        ),
        run_probe_scenario(
            scenario_name="t34a_rt6_fabric_subclass_srg_reflection",
            mod_jars=[
                JARS_DIR / "t34a_rt6_fabric.jar",
                JARS_DIR / "t34a_rt6_forge.jar",
            ],
            out_prop="t34a.rt6.out",
            out_json=OUT_ANALYSIS / "t34a_rt6.json",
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
    summary_path = OUT_ANALYSIS / "t34a_freeze_review.json"
    summary_path.write_text(json.dumps(summary, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print(f"[t34a] Summary written to {summary_path} (passed={all_passed})", flush=True)
    return 0 if all_passed else 1


if __name__ == "__main__":
    sys.exit(main())
