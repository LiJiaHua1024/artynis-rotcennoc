package io.github.lijiahua1024.rotcennoc.kernel.adapt;

import io.github.lijiahua1024.rotcennoc.kernel.patch.PatchManifest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for Task 10 generic Mixin auto-adaptation rules R1-R6, runtime Operation binder,
 * execution trace hook, and Layer A vanilla fallback + missing Forge feature extraction.
 */
final class MixinAutoAdapterTest {

    @AfterEach
    void cleanupProps() {
        System.clearProperty("artynis.adapt.enabled");
        System.clearProperty("artynis.adapt.fallback.enabled");
        System.clearProperty("artynis.adapt.traceOut");
        System.clearProperty("artynis.adapt.reportOut");
        ArtynisAdaptRuntime.resetTraceForTest();
        VanillaFallbackManager.clearActiveForTest();
    }

    // ---- Test helpers ----

    private static byte[] toBytes(ClassNode cn) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS | ClassWriter.COMPUTE_FRAMES);
        cn.accept(cw);
        return cw.toByteArray();
    }

    private static ClassNode fromBytes(byte[] bytes) {
        ClassNode cn = new ClassNode();
        new ClassReader(bytes).accept(cn, 0);
        return cn;
    }

    private static ClassNode makeClass(String internalName) {
        ClassNode cn = new ClassNode(Opcodes.ASM9);
        cn.version = Opcodes.V17;
        cn.access = Opcodes.ACC_PUBLIC;
        cn.name = internalName;
        cn.superName = "java/lang/Object";
        return cn;
    }

    private static ClassNode makeMixinClass(String mixinInternal, String targetInternal) {
        ClassNode cn = makeClass(mixinInternal);
        AnnotationNode mAnn = new AnnotationNode(Opcodes.ASM9, AdaptModels.MIXIN_DESC);
        AdaptModels.setAnnValue(mAnn, "value", Collections.singletonList(Type.getObjectType(targetInternal)));
        cn.invisibleAnnotations = new ArrayList<>(List.of(mAnn));
        return cn;
    }

    private static AnnotationNode makeAt(String value, String target, Integer ordinal) {
        AnnotationNode at = new AnnotationNode(Opcodes.ASM9, AdaptModels.AT_DESC);
        AdaptModels.setAnnValue(at, "value", value);
        if (target != null) AdaptModels.setAnnValue(at, "target", target);
        if (ordinal != null) AdaptModels.setAnnValue(at, "ordinal", ordinal);
        return at;
    }

    // ---- Rule 1A: @ModifyExpressionValue same-site INVOKE retarget ----

    @Test
    void rule1RetargetsModifyExpressionValueToForgeExtensionCall() {
        String target = "net/minecraft/class_1472";
        String mSig = "method_5992(Lnet/minecraft/class_1799;)Z";

        // Vanilla: return stack.is(Items.SHEARS);
        ClassNode vcn = makeClass(target);
        MethodNode vmn = new MethodNode(Opcodes.ACC_PUBLIC, "method_5992", "(Lnet/minecraft/class_1799;)Z", null, null);
        vmn.instructions.add(new VarInsnNode(Opcodes.ALOAD, 1));
        vmn.instructions.add(new FieldInsnNode(Opcodes.GETSTATIC, "net/minecraft/class_1802", "field_8868", "Lnet/minecraft/class_1792;"));
        vmn.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "net/minecraft/class_1799", "method_31574", "(Lnet/minecraft/class_1792;)Z", false));
        vmn.instructions.add(new InsnNode(Opcodes.IRETURN));
        vcn.methods.add(vmn);

        // Forge: return stack.canPerformAction(ToolActions.SHEARS_HARVEST);
        ClassNode fcn = makeClass(target);
        MethodNode fmn = new MethodNode(Opcodes.ACC_PUBLIC, "method_5992", "(Lnet/minecraft/class_1799;)Z", null, null);
        fmn.instructions.add(new VarInsnNode(Opcodes.ALOAD, 1));
        fmn.instructions.add(new FieldInsnNode(Opcodes.GETSTATIC, "net/minecraftforge/common/ToolActions", "SHEARS_HARVEST", "Lnet/minecraftforge/common/ToolAction;"));
        fmn.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "net/minecraft/class_1799", "canPerformAction", "(Lnet/minecraftforge/common/ToolAction;)Z", false));
        fmn.instructions.add(new InsnNode(Opcodes.IRETURN));
        fcn.methods.add(fmn);

        // Mixin: @ModifyExpressionValue targeting stack.is(Item)
        ClassNode mcn = makeMixinClass("example/SheepMixin", target);
        MethodNode h = new MethodNode(Opcodes.ACC_PRIVATE, "checkShears", "(Z)Z", null, null);
        h.instructions.add(new VarInsnNode(Opcodes.ILOAD, 1));
        h.instructions.add(new InsnNode(Opcodes.IRETURN));
        AnnotationNode mev = new AnnotationNode(Opcodes.ASM9, AdaptModels.ME_MODIFY_EXPR_DESC);
        AdaptModels.setAnnValue(mev, "method", Collections.singletonList(mSig));
        AdaptModels.setAnnValue(mev, "at", Collections.singletonList(
                makeAt("INVOKE", "Lnet/minecraft/class_1799;method_31574(Lnet/minecraft/class_1792;)Z", null)
        ));
        h.visibleAnnotations = new ArrayList<>(List.of(mev));
        mcn.methods.add(h);

        Map<String, byte[]> vMap = new HashMap<>(Map.of(target, toBytes(vcn)));
        Map<String, byte[]> fMap = new HashMap<>(Map.of(target.replace('/', '.'), toBytes(fcn)));
        MixinAutoAdapter adapter = new MixinAutoAdapter(vMap, fMap, Map.of(), null, null, null, true);

        byte[] out = adapter.adaptMixinClassBytes("testmod", "test.mixins.json", toBytes(mcn), AdaptModels.Refmap.empty());
        assertNotNull(out);
        assertEquals(1, adapter.report().adapted().size());
        assertEquals(Rule1InvokeSameSiteRetarget.RULE_ID, adapter.report().adapted().get(0).ruleId());
        assertEquals(0, adapter.report().fallbacks().size());

        ClassNode resCn = fromBytes(out);
        MethodNode resH = AdaptModels.findMethod(resCn, "checkShears", "(Z)Z");
        assertNotNull(resH);
        AnnotationNode resAnn = AdaptModels.findAnnotation(resH.visibleAnnotations, resH.invisibleAnnotations, AdaptModels.ME_MODIFY_EXPR_DESC);
        List<AdaptModels.AtSpec> ats = AdaptModels.parseAts(resAnn, AdaptModels.Refmap.empty(), resCn.name, false);
        assertEquals("Lnet/minecraft/class_1799;canPerformAction(Lnet/minecraftforge/common/ToolAction;)Z", ats.get(0).target);
        assertEquals(-1, ats.get(0).ordinal);
        assertEquals(Boolean.FALSE, AdaptModels.getAnnValue(ats.get(0).node, "remap"));
    }

    // ---- Rule 1B: @WrapOperation signature-changing bridge + ArtynisAdaptRuntime.bindOperation ----

    @Test
    void rule1BuildsSafeBridgeForWrapOperationWithChangedArgType() {
        String target = "net/minecraft/class_1472";
        String mSig = "method_5992(Lnet/minecraft/class_1799;)Z";

        ClassNode vcn = makeClass(target);
        MethodNode vmn = new MethodNode(Opcodes.ACC_PUBLIC, "method_5992", "(Lnet/minecraft/class_1799;)Z", null, null);
        vmn.instructions.add(new VarInsnNode(Opcodes.ALOAD, 1));
        vmn.instructions.add(new FieldInsnNode(Opcodes.GETSTATIC, "net/minecraft/class_1802", "field_8868", "Lnet/minecraft/class_1792;"));
        vmn.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "net/minecraft/class_1799", "method_31574", "(Lnet/minecraft/class_1792;)Z", false));
        vmn.instructions.add(new InsnNode(Opcodes.IRETURN));
        vcn.methods.add(vmn);

        ClassNode fcn = makeClass(target);
        MethodNode fmn = new MethodNode(Opcodes.ACC_PUBLIC, "method_5992", "(Lnet/minecraft/class_1799;)Z", null, null);
        fmn.instructions.add(new VarInsnNode(Opcodes.ALOAD, 1));
        fmn.instructions.add(new FieldInsnNode(Opcodes.GETSTATIC, "net/minecraftforge/common/ToolActions", "SHEARS_HARVEST", "Lnet/minecraftforge/common/ToolAction;"));
        fmn.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "net/minecraft/class_1799", "canPerformAction", "(Lnet/minecraftforge/common/ToolAction;)Z", false));
        fmn.instructions.add(new InsnNode(Opcodes.IRETURN));
        fcn.methods.add(fmn);

        ClassNode mcn = makeMixinClass("example/WrapShearsMixin", target);
        String origDesc = "(Lnet/minecraft/class_1799;Lnet/minecraft/class_1792;L" + AdaptModels.ME_OPERATION_INTERNAL + ";)Z";
        MethodNode h = new MethodNode(Opcodes.ACC_PRIVATE, "wrapShears", origDesc, null, null);
        h.instructions.add(new InsnNode(Opcodes.ICONST_1));
        h.instructions.add(new InsnNode(Opcodes.IRETURN));
        AnnotationNode wrap = new AnnotationNode(Opcodes.ASM9, AdaptModels.ME_WRAP_OP_DESC);
        AdaptModels.setAnnValue(wrap, "method", Collections.singletonList(mSig));
        AdaptModels.setAnnValue(wrap, "at", Collections.singletonList(
                makeAt("INVOKE", "Lnet/minecraft/class_1799;method_31574(Lnet/minecraft/class_1792;)Z", null)
        ));
        h.visibleAnnotations = new ArrayList<>(List.of(wrap));
        mcn.methods.add(h);

        Map<String, byte[]> vMap = new HashMap<>(Map.of(target, toBytes(vcn)));
        Map<String, byte[]> fMap = new HashMap<>(Map.of(target.replace('/', '.'), toBytes(fcn)));
        MixinAutoAdapter adapter = new MixinAutoAdapter(vMap, fMap, Map.of(), null, null, null, true);

        byte[] out = adapter.adaptMixinClassBytes("testmod", "test.mixins.json", toBytes(mcn), AdaptModels.Refmap.empty());
        assertNotNull(out);
        assertEquals(1, adapter.report().adapted().size());
        assertEquals(Rule1InvokeSameSiteRetarget.RULE_ID, adapter.report().adapted().get(0).ruleId());

        ClassNode resCn = fromBytes(out);
        String expectedBridgeDesc = "(Lnet/minecraft/class_1799;Lnet/minecraftforge/common/ToolAction;L" + AdaptModels.ME_OPERATION_INTERNAL + ";)Z";
        MethodNode bridge = AdaptModels.findMethod(resCn, "wrapShears", expectedBridgeDesc);
        assertNotNull(bridge, "Bridge method with Forge signature must exist");
        MethodNode demotedOrig = AdaptModels.findMethod(resCn, "artynis$orig$wrapShears$0", origDesc);
        assertNotNull(demotedOrig, "Original handler must be demoted to private @Unique helper");
        assertNotNull(AdaptModels.findAnnotation(demotedOrig.visibleAnnotations, demotedOrig.invisibleAnnotations, AdaptModels.UNIQUE_DESC));
    }

    // ---- Rule 2: RETURN early-cancel insertion expands @Inject @At("RETURN") to explicit ordinals ----

    @Test
    void rule2ExpandsReturnInjectionExcludingForgeEarlyCancelReturn() {
        String target = "net/minecraft/class_2248";
        String mSig = "method_9607(Z)Z";

        // Vanilla: 2 returns (if arg return false; return true;)
        ClassNode vcn = makeClass(target);
        MethodNode vmn = new MethodNode(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "method_9607", "(Z)Z", null, null);
        LabelNode vAfter = new LabelNode();
        vmn.instructions.add(new VarInsnNode(Opcodes.ILOAD, 0));
        vmn.instructions.add(new JumpInsnNode(Opcodes.IFEQ, vAfter));
        vmn.instructions.add(new InsnNode(Opcodes.ICONST_0));
        vmn.instructions.add(new InsnNode(Opcodes.IRETURN));
        vmn.instructions.add(vAfter);
        vmn.instructions.add(new InsnNode(Opcodes.ICONST_1));
        vmn.instructions.add(new InsnNode(Opcodes.IRETURN));
        vcn.methods.add(vmn);

        // Forge: inserts early-cancel ForgeHooks return at top, total 3 returns!
        ClassNode fcn = makeClass(target);
        MethodNode fmn = new MethodNode(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "method_9607", "(Z)Z", null, null);
        LabelNode fNorm = new LabelNode();
        LabelNode fAfter = new LabelNode();
        fmn.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "net/minecraftforge/common/ForgeHooks", "onCheck", "()Z", false));
        fmn.instructions.add(new JumpInsnNode(Opcodes.IFEQ, fNorm));
        fmn.instructions.add(new InsnNode(Opcodes.ICONST_0));
        fmn.instructions.add(new InsnNode(Opcodes.IRETURN));
        fmn.instructions.add(fNorm);
        fmn.instructions.add(new VarInsnNode(Opcodes.ILOAD, 0));
        fmn.instructions.add(new JumpInsnNode(Opcodes.IFEQ, fAfter));
        fmn.instructions.add(new InsnNode(Opcodes.ICONST_0));
        fmn.instructions.add(new InsnNode(Opcodes.IRETURN));
        fmn.instructions.add(fAfter);
        fmn.instructions.add(new InsnNode(Opcodes.ICONST_1));
        fmn.instructions.add(new InsnNode(Opcodes.IRETURN));
        fcn.methods.add(fmn);

        ClassNode mcn = makeMixinClass("example/BlockReturnMixin", target);
        MethodNode h = new MethodNode(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, "onReturn", "(ZLorg/spongepowered/asm/mixin/injection/callback/CallbackInfoReturnable;)V", null, null);
        h.instructions.add(new InsnNode(Opcodes.RETURN));
        AnnotationNode inj = new AnnotationNode(Opcodes.ASM9, AdaptModels.INJECT_DESC);
        AdaptModels.setAnnValue(inj, "method", Collections.singletonList(mSig));
        AdaptModels.setAnnValue(inj, "at", Collections.singletonList(makeAt("RETURN", null, null)));
        h.visibleAnnotations = new ArrayList<>(List.of(inj));
        mcn.methods.add(h);

        Map<String, byte[]> vMap = new HashMap<>(Map.of(target, toBytes(vcn)));
        Map<String, byte[]> fMap = new HashMap<>(Map.of(target.replace('/', '.'), toBytes(fcn)));
        MixinAutoAdapter adapter = new MixinAutoAdapter(vMap, fMap, Map.of(), null, null, null, true);

        byte[] out = adapter.adaptMixinClassBytes("testmod", "test.mixins.json", toBytes(mcn), AdaptModels.Refmap.empty());
        assertNotNull(out);
        assertEquals(Rule2OrdinalAndCountAlign.RULE_ID, adapter.report().adapted().get(0).ruleId());

        ClassNode resCn = fromBytes(out);
        MethodNode resH = AdaptModels.findMethod(resCn, "onReturn", h.desc);
        AnnotationNode resAnn = AdaptModels.findAnnotation(resH.visibleAnnotations, resH.invisibleAnnotations, AdaptModels.INJECT_DESC);
        List<AdaptModels.AtSpec> ats = AdaptModels.parseAts(resAnn, AdaptModels.Refmap.empty(), resCn.name, false);
        assertEquals(2, ats.size());
        assertEquals(1, ats.get(0).ordinal);
        assertEquals(2, ats.get(1).ordinal);
    }

    // ---- Rule 3: Thin delegate redirect with parameter-forwarding bridge ----

    @Test
    void rule3RedirectsThinDelegateToForgeOverload() {
        String target = "net/minecraft/class_315";

        // Vanilla load(int x) calls helper
        ClassNode vcn = makeClass(target);
        MethodNode vmn = new MethodNode(Opcodes.ACC_PUBLIC, "method_1636", "(I)V", null, null);
        vmn.instructions.add(new VarInsnNode(Opcodes.ILOAD, 1));
        vmn.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/Math", "abs", "(I)I", false));
        vmn.instructions.add(new InsnNode(Opcodes.POP));
        vmn.instructions.add(new InsnNode(Opcodes.RETURN));
        vcn.methods.add(vmn);

        // Forge: method_1636(I)V delegates to load(IZ)V which holds the real body
        ClassNode fcn = makeClass(target);
        MethodNode fWrap = new MethodNode(Opcodes.ACC_PUBLIC, "method_1636", "(I)V", null, null);
        fWrap.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        fWrap.instructions.add(new VarInsnNode(Opcodes.ILOAD, 1));
        fWrap.instructions.add(new InsnNode(Opcodes.ICONST_0));
        fWrap.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, target, "load", "(IZ)V", false));
        fWrap.instructions.add(new InsnNode(Opcodes.RETURN));
        fcn.methods.add(fWrap);

        MethodNode fDel = new MethodNode(Opcodes.ACC_PUBLIC, "load", "(IZ)V", null, null);
        fDel.instructions.add(new VarInsnNode(Opcodes.ILOAD, 1));
        fDel.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/Math", "abs", "(I)I", false));
        fDel.instructions.add(new InsnNode(Opcodes.POP));
        fDel.instructions.add(new InsnNode(Opcodes.RETURN));
        fcn.methods.add(fDel);

        ClassNode mcn = makeMixinClass("example/OptionsMixin", target);
        MethodNode h = new MethodNode(Opcodes.ACC_PRIVATE, "onLoad", "(ILorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;)V", null, null);
        h.instructions.add(new InsnNode(Opcodes.RETURN));
        AnnotationNode inj = new AnnotationNode(Opcodes.ASM9, AdaptModels.INJECT_DESC);
        AdaptModels.setAnnValue(inj, "method", Collections.singletonList("method_1636(I)V"));
        AdaptModels.setAnnValue(inj, "at", Collections.singletonList(makeAt("INVOKE", "Ljava/lang/Math;abs(I)I", null)));
        h.visibleAnnotations = new ArrayList<>(List.of(inj));
        mcn.methods.add(h);

        Map<String, byte[]> vMap = new HashMap<>(Map.of(target, toBytes(vcn)));
        Map<String, byte[]> fMap = new HashMap<>(Map.of(target.replace('/', '.'), toBytes(fcn)));
        MixinAutoAdapter adapter = new MixinAutoAdapter(vMap, fMap, Map.of(), null, null, null, true);

        byte[] out = adapter.adaptMixinClassBytes("testmod", "test.mixins.json", toBytes(mcn), AdaptModels.Refmap.empty());
        assertNotNull(out);
        assertEquals(Rule3DelegateAndOverload.RULE_ID, adapter.report().adapted().get(0).ruleId());

        ClassNode resCn = fromBytes(out);
        MethodNode bridge = AdaptModels.findMethod(resCn, "onLoad", "(IZLorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;)V");
        assertNotNull(bridge, "Bridge forwarding delegate params must exist");
        AnnotationNode resAnn = AdaptModels.findAnnotation(bridge.visibleAnnotations, bridge.invisibleAnnotations, AdaptModels.INJECT_DESC);
        assertEquals(List.of("load(IZ)V"), AdaptModels.getAnnValue(resAnn, "method"));
    }

    // ---- Rule 4: Broken LocalCapture -> MixinExtras @Local(index = fSlot) bridge ----

    @Test
    void rule4ConvertsBrokenLocalCaptureToMixinExtrasLocalBridge() {
        String target = "net/minecraft/class_1308";
        String mSig = "method_6007()V";

        // Vanilla: local 1 = String (unused by handler), local 2 = Integer (read by handler), then call target()
        ClassNode vcn = makeClass(target);
        MethodNode vmn = new MethodNode(Opcodes.ACC_PUBLIC, "method_6007", "()V", null, null);
        vmn.instructions.add(new LdcInsnNode("unused"));
        vmn.instructions.add(new VarInsnNode(Opcodes.ASTORE, 1));
        vmn.instructions.add(new IntInsnNode(Opcodes.BIPUSH, 7));
        vmn.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/Integer", "valueOf", "(I)Ljava/lang/Integer;", false));
        vmn.instructions.add(new VarInsnNode(Opcodes.ASTORE, 2));
        vmn.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/System", "gc", "()V", false));
        vmn.instructions.add(new InsnNode(Opcodes.RETURN));
        vcn.methods.add(vmn);

        // Forge: drops unused String local, inserts extra int at slot 1, moves Integer to slot 2? Make Integer move to slot 3!
        ClassNode fcn = makeClass(target);
        MethodNode fmn = new MethodNode(Opcodes.ACC_PUBLIC, "method_6007", "()V", null, null);
        fmn.instructions.add(new InsnNode(Opcodes.ICONST_1));
        fmn.instructions.add(new VarInsnNode(Opcodes.ISTORE, 1));
        fmn.instructions.add(new InsnNode(Opcodes.ICONST_2));
        fmn.instructions.add(new VarInsnNode(Opcodes.ISTORE, 2));
        fmn.instructions.add(new IntInsnNode(Opcodes.BIPUSH, 7));
        fmn.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/Integer", "valueOf", "(I)Ljava/lang/Integer;", false));
        fmn.instructions.add(new VarInsnNode(Opcodes.ASTORE, 3));
        fmn.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/System", "gc", "()V", false));
        fmn.instructions.add(new InsnNode(Opcodes.RETURN));
        fcn.methods.add(fmn);

        // Mixin: @Inject(locals = CAPTURE_FAILHARD) capturing (CallbackInfo, String unused, Integer used)
        ClassNode mcn = makeMixinClass("example/MobLocalCaptureMixin", target);
        String origDesc = "(Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;Ljava/lang/String;Ljava/lang/Integer;)V";
        MethodNode h = new MethodNode(Opcodes.ACC_PRIVATE, "onPick", origDesc, null, null);
        // Only reads param 3 (Integer, local slot 3 since instance method: 0=this,1=ci,2=String,3=Integer)
        h.instructions.add(new VarInsnNode(Opcodes.ALOAD, 3));
        h.instructions.add(new InsnNode(Opcodes.POP));
        h.instructions.add(new InsnNode(Opcodes.RETURN));
        AnnotationNode inj = new AnnotationNode(Opcodes.ASM9, AdaptModels.INJECT_DESC);
        AdaptModels.setAnnValue(inj, "method", Collections.singletonList(mSig));
        AdaptModels.setAnnValue(inj, "at", Collections.singletonList(makeAt("INVOKE", "Ljava/lang/System;gc()V", null)));
        AdaptModels.setAnnValue(inj, "locals", new String[]{AdaptModels.LOCAL_CAPTURE_DESC, "CAPTURE_FAILHARD"});
        h.visibleAnnotations = new ArrayList<>(List.of(inj));
        mcn.methods.add(h);

        Map<String, byte[]> vMap = new HashMap<>(Map.of(target, toBytes(vcn)));
        Map<String, byte[]> fMap = new HashMap<>(Map.of(target.replace('/', '.'), toBytes(fcn)));
        MixinAutoAdapter adapter = new MixinAutoAdapter(vMap, fMap, Map.of(), null, null, null, true);

        byte[] out = adapter.adaptMixinClassBytes("testmod", "test.mixins.json", toBytes(mcn), AdaptModels.Refmap.empty());
        assertNotNull(out);
        assertEquals(Rule4LocalCaptureAndLvt.RULE_ID, adapter.report().adapted().get(0).ruleId());

        ClassNode resCn = fromBytes(out);
        String expectedBridgeDesc = "(Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;Ljava/lang/Integer;)V";
        MethodNode bridge = AdaptModels.findMethod(resCn, "onPick", expectedBridgeDesc);
        assertNotNull(bridge, "Bridge dropping unread String and keeping Integer must exist");
        AnnotationNode resAnn = AdaptModels.findAnnotation(bridge.visibleAnnotations, bridge.invisibleAnnotations, AdaptModels.INJECT_DESC);
        String[] locs = (String[]) AdaptModels.getAnnValue(resAnn, "locals");
        assertEquals("NO_CAPTURE", locs[1]);
        assertNull(bridge.visibleParameterAnnotations, "@Local has RetentionPolicy.CLASS and must NOT be in visibleParameterAnnotations");
        assertNotNull(bridge.invisibleParameterAnnotations);
        assertNotNull(bridge.invisibleParameterAnnotations[1]);
        AnnotationNode localAnn = bridge.invisibleParameterAnnotations[1].get(0);
        assertEquals(AdaptModels.ME_LOCAL_DESC, localAnn.desc);
        assertEquals(3, AdaptModels.getAnnValue(localAnn, "index"));
    }

    // ---- Rule 5: @Slice boundary retargeting ----

    @Test
    void rule5RetargetsBrokenSliceBoundary() {
        String target = "net/minecraft/class_1821";
        String mSig = "method_7884(I)I";

        ClassNode vcn = makeClass(target);
        MethodNode vmn = new MethodNode(Opcodes.ACC_PUBLIC, "method_7884", "(I)I", null, null);
        vmn.instructions.add(new VarInsnNode(Opcodes.ILOAD, 1));
        vmn.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/Math", "abs", "(I)I", false));
        vmn.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/Integer", "signum", "(I)I", false));
        vmn.instructions.add(new InsnNode(Opcodes.IRETURN));
        vcn.methods.add(vmn);

        ClassNode fcn = makeClass(target);
        MethodNode fmn = new MethodNode(Opcodes.ACC_PUBLIC, "method_7884", "(I)I", null, null);
        fmn.instructions.add(new VarInsnNode(Opcodes.ILOAD, 1));
        fmn.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "net/minecraftforge/common/ForgeHooks", "absHook", "(I)I", false));
        fmn.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/Integer", "signum", "(I)I", false));
        fmn.instructions.add(new InsnNode(Opcodes.IRETURN));
        fcn.methods.add(fmn);

        ClassNode mcn = makeMixinClass("example/SliceMixin", target);
        MethodNode h = new MethodNode(Opcodes.ACC_PRIVATE, "onSign", "(ILorg/spongepowered/asm/mixin/injection/callback/CallbackInfoReturnable;)V", null, null);
        h.instructions.add(new InsnNode(Opcodes.RETURN));
        AnnotationNode sliceAnn = new AnnotationNode(Opcodes.ASM9, "Lorg/spongepowered/asm/mixin/injection/Slice;");
        AdaptModels.setAnnValue(sliceAnn, "from", makeAt("INVOKE", "Ljava/lang/Math;abs(I)I", null));
        AnnotationNode inj = new AnnotationNode(Opcodes.ASM9, AdaptModels.INJECT_DESC);
        AdaptModels.setAnnValue(inj, "method", Collections.singletonList(mSig));
        AdaptModels.setAnnValue(inj, "slice", Collections.singletonList(sliceAnn));
        AdaptModels.setAnnValue(inj, "at", Collections.singletonList(makeAt("INVOKE", "Ljava/lang/Integer;signum(I)I", null)));
        h.visibleAnnotations = new ArrayList<>(List.of(inj));
        mcn.methods.add(h);

        Map<String, byte[]> vMap = new HashMap<>(Map.of(target, toBytes(vcn)));
        Map<String, byte[]> fMap = new HashMap<>(Map.of(target.replace('/', '.'), toBytes(fcn)));
        MixinAutoAdapter adapter = new MixinAutoAdapter(vMap, fMap, Map.of(), null, null, null, true);

        byte[] out = adapter.adaptMixinClassBytes("testmod", "test.mixins.json", toBytes(mcn), AdaptModels.Refmap.empty());
        assertNotNull(out);
        assertEquals(Rule5SliceBoundaryRetarget.RULE_ID, adapter.report().adapted().get(0).ruleId());
    }

    // ---- Rule 6: @ModifyConstant -> MixinExtras @ModifyExpressionValue on Forge static field ----

    @Test
    void rule6ConvertsModifyConstantToModifyExpressionValueOnForgeField() {
        String target = "net/minecraft/class_1869";
        String mSig = "method_8153(I)Z";

        // Vanilla: return x > 3;
        ClassNode vcn = makeClass(target);
        MethodNode vmn = new MethodNode(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "method_8153", "(I)Z", null, null);
        LabelNode vFalse = new LabelNode();
        vmn.instructions.add(new VarInsnNode(Opcodes.ILOAD, 0));
        vmn.instructions.add(new InsnNode(Opcodes.ICONST_3));
        vmn.instructions.add(new JumpInsnNode(Opcodes.IF_ICMPLE, vFalse));
        vmn.instructions.add(new InsnNode(Opcodes.ICONST_1));
        vmn.instructions.add(new InsnNode(Opcodes.IRETURN));
        vmn.instructions.add(vFalse);
        vmn.instructions.add(new InsnNode(Opcodes.ICONST_0));
        vmn.instructions.add(new InsnNode(Opcodes.IRETURN));
        vcn.methods.add(vmn);

        // Forge: return x > MAX_WIDTH;
        ClassNode fcn = makeClass(target);
        fcn.fields.add(new FieldNode(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "MAX_WIDTH", "I", null, 3));
        MethodNode fmn = new MethodNode(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "method_8153", "(I)Z", null, null);
        LabelNode fFalse = new LabelNode();
        fmn.instructions.add(new VarInsnNode(Opcodes.ILOAD, 0));
        fmn.instructions.add(new FieldInsnNode(Opcodes.GETSTATIC, target, "MAX_WIDTH", "I"));
        fmn.instructions.add(new JumpInsnNode(Opcodes.IF_ICMPLE, fFalse));
        fmn.instructions.add(new InsnNode(Opcodes.ICONST_1));
        fmn.instructions.add(new InsnNode(Opcodes.IRETURN));
        fmn.instructions.add(fFalse);
        fmn.instructions.add(new InsnNode(Opcodes.ICONST_0));
        fmn.instructions.add(new InsnNode(Opcodes.IRETURN));
        fcn.methods.add(fmn);

        // Mixin: @ModifyConstant(constant = @Constant(intValue = 3)) taking (int val, int x)
        ClassNode mcn = makeMixinClass("example/RecipeConstMixin", target);
        MethodNode h = new MethodNode(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, "modWidth", "(II)I", null, null);
        h.instructions.add(new VarInsnNode(Opcodes.ILOAD, 0));
        h.instructions.add(new InsnNode(Opcodes.IRETURN));
        AnnotationNode cAnn = new AnnotationNode(Opcodes.ASM9, "Lorg/spongepowered/asm/mixin/injection/Constant;");
        AdaptModels.setAnnValue(cAnn, "intValue", 3);
        AnnotationNode mc = new AnnotationNode(Opcodes.ASM9, AdaptModels.MODIFY_CONSTANT_DESC);
        AdaptModels.setAnnValue(mc, "method", Collections.singletonList(mSig));
        AdaptModels.setAnnValue(mc, "constant", Collections.singletonList(cAnn));
        h.visibleAnnotations = new ArrayList<>(List.of(mc));
        mcn.methods.add(h);

        Map<String, byte[]> vMap = new HashMap<>(Map.of(target, toBytes(vcn)));
        Map<String, byte[]> fMap = new HashMap<>(Map.of(target.replace('/', '.'), toBytes(fcn)));
        MixinAutoAdapter adapter = new MixinAutoAdapter(vMap, fMap, Map.of(), null, null, null, true);

        byte[] out = adapter.adaptMixinClassBytes("testmod", "test.mixins.json", toBytes(mcn), AdaptModels.Refmap.empty());
        assertNotNull(out);
        assertEquals(Rule6ConstantToExpr.RULE_ID, adapter.report().adapted().get(0).ruleId());

        ClassNode resCn = fromBytes(out);
        MethodNode resH = AdaptModels.findMethod(resCn, "modWidth", "(II)I");
        assertNull(AdaptModels.findAnnotation(resH.visibleAnnotations, resH.invisibleAnnotations, AdaptModels.MODIFY_CONSTANT_DESC));
        AnnotationNode mev = AdaptModels.findAnnotation(resH.visibleAnnotations, resH.invisibleAnnotations, AdaptModels.ME_MODIFY_EXPR_DESC);
        assertNotNull(mev, "Must be converted to @ModifyExpressionValue");
        List<AdaptModels.AtSpec> ats = AdaptModels.parseAts(mev, AdaptModels.Refmap.empty(), resCn.name, false);
        assertEquals("FIELD", ats.get(0).value);
        assertEquals("L" + target + ";MAX_WIDTH:I", ats.get(0).target);
        assertEquals(Opcodes.GETSTATIC, ats.get(0).opcode);
        // Trailing target method parameter must now carry @Local(index = 0) in invisibleParameterAnnotations
        assertNull(resH.visibleParameterAnnotations);
        assertNotNull(resH.invisibleParameterAnnotations);
        assertEquals(AdaptModels.ME_LOCAL_DESC, resH.invisibleParameterAnnotations[1].get(0).desc);
        assertEquals(0, AdaptModels.getAnnValue(resH.invisibleParameterAnnotations[1].get(0), "index"));
    }

    // ---- Fallback: Unadaptable conflict reverts ONLY that method and reports missing Forge features ----

    @Test
    void fallbackRevertsOnlyConflictingMethodAndExtractsMissingForgeFeatures() {
        String target = "net/minecraft/class_9999";

        ClassNode vcn = makeClass(target);
        MethodNode vConf = new MethodNode(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "method_1", "()I", null, null);
        vConf.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/System", "nanoTime", "()J", false));
        vConf.instructions.add(new InsnNode(Opcodes.L2I));
        vConf.instructions.add(new InsnNode(Opcodes.IRETURN));
        vcn.methods.add(vConf);

        MethodNode vSibling = new MethodNode(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "method_2", "()I", null, null);
        vSibling.instructions.add(new InsnNode(Opcodes.ICONST_1));
        vSibling.instructions.add(new InsnNode(Opcodes.IRETURN));
        vcn.methods.add(vSibling);

        // Forge removes System.nanoTime completely in method_1 (returns void-incompatible Forge hook + constant)
        // and patches method_2 to return 2
        ClassNode fcn = makeClass(target);
        MethodNode fConf = new MethodNode(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "method_1", "()I", null, null);
        fConf.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "net/minecraftforge/event/ForgeEventFactory", "onSpecialTick", "()V", false));
        fConf.instructions.add(new InsnNode(Opcodes.ICONST_0));
        fConf.instructions.add(new InsnNode(Opcodes.IRETURN));
        fcn.methods.add(fConf);

        MethodNode fSibling = new MethodNode(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "method_2", "()I", null, null);
        fSibling.instructions.add(new InsnNode(Opcodes.ICONST_2));
        fSibling.instructions.add(new InsnNode(Opcodes.IRETURN));
        fcn.methods.add(fSibling);

        // Unadaptable mixin targeting System.nanoTime()J (no long-returning replacement in Forge!)
        ClassNode mcn = makeMixinClass("example/UnadaptableMixin", target);
        MethodNode h = new MethodNode(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, "onNano", "(Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfoReturnable;)V", null, null);
        h.instructions.add(new InsnNode(Opcodes.RETURN));
        AnnotationNode inj = new AnnotationNode(Opcodes.ASM9, AdaptModels.INJECT_DESC);
        AdaptModels.setAnnValue(inj, "method", Collections.singletonList("method_1()I"));
        AdaptModels.setAnnValue(inj, "at", Collections.singletonList(makeAt("INVOKE", "Ljava/lang/System;nanoTime()J", null)));
        h.visibleAnnotations = new ArrayList<>(List.of(inj));
        mcn.methods.add(h);

        Map<String, byte[]> vMap = new HashMap<>(Map.of(target, toBytes(vcn)));
        Map<String, byte[]> fMap = new HashMap<>(Map.of(target.replace('/', '.'), toBytes(fcn)));
        MixinAutoAdapter adapter = new MixinAutoAdapter(vMap, fMap, Map.of(), null, null, null, true);

        byte[] out = adapter.adaptMixinClassBytes("unadaptable_mod", "u.mixins.json", toBytes(mcn), AdaptModels.Refmap.empty());
        assertNull(out, "Unadaptable mixin must not be rewritten");
        assertEquals(0, adapter.report().adapted().size());
        assertEquals(1, adapter.report().fallbacks().size());

        AdaptModels.FallbackRecord fb = adapter.report().fallbacks().get(0);
        assertEquals("PRE_MIXIN", fb.layer());
        assertEquals("unadaptable_mod", fb.modId());
        assertEquals("example.UnadaptableMixin", fb.mixinClass());
        assertEquals(target + "#method_1()I", fb.methodKey());
        assertTrue(fb.missingForgeFeatures().stream().anyMatch(s -> s.contains("ForgeEventFactory#onSpecialTick")),
                "Missing Forge feature must include ForgeEventFactory#onSpecialTick, got: " + fb.missingForgeFeatures());

        // Verify method_1 reverted to vanilla while sibling method_2 retained Forge bytecode!
        ClassNode postTarget = fromBytes(fMap.get(target.replace('/', '.')));
        assertTrue(AdaptModels.sameInsnList(vConf, AdaptModels.findMethod(postTarget, "method_1", "()I")));
        assertTrue(AdaptModels.sameInsnList(fSibling, AdaptModels.findMethod(postTarget, "method_2", "()I")));
    }

    // ---- Runtime Operation binder test ----

    @Test
    void runtimeBindOperationForwardsMatchedArgsAndPreservesForgeExtraArgs() {
        AtomicReference<Object[]> received = new AtomicReference<>();
        com.llamalad7.mixinextras.injector.wrapoperation.Operation<String> forgeOp = args -> {
            received.set(args);
            return args[0] + ":" + args[1] + ":" + args[2];
        };
        @SuppressWarnings("unchecked")
        com.llamalad7.mixinextras.injector.wrapoperation.Operation<String> bound =
                (com.llamalad7.mixinextras.injector.wrapoperation.Operation<String>) ArtynisAdaptRuntime.bindOperation(
                        forgeOp,
                        new Object[]{"origStack", "forgeLevel", "forgePos"},
                        new int[]{0, -1, -1}
                );
        // Vanilla handler calls original.call("modifiedStack", "Items.SHEARS")
        String res = bound.call("modifiedStack", "Items.SHEARS");
        assertEquals("modifiedStack:forgeLevel:forgePos", res);
        assertArrayEquals(new Object[]{"modifiedStack", "forgeLevel", "forgePos"}, received.get());
    }

    // ---- Regression tests for Dev-On v1 Bugs B, C, D, E, F, G ----

    @Test
    void bugBIntraMixinFallbackCancelsEarlierAdaptationOnSameRevertedMethod() {
        String target = "net/minecraft/class_1869";
        String mSig = "method_8145(I)I";

        // Vanilla: uses constant 3 AND System.nanoTime()J
        ClassNode vcn = makeClass(target);
        MethodNode vmn = new MethodNode(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "method_8145", "(I)I", null, null);
        vmn.instructions.add(new VarInsnNode(Opcodes.ILOAD, 0));
        vmn.instructions.add(new InsnNode(Opcodes.ICONST_3));
        vmn.instructions.add(new InsnNode(Opcodes.IADD));
        vmn.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/System", "nanoTime", "()J", false));
        vmn.instructions.add(new InsnNode(Opcodes.POP2));
        vmn.instructions.add(new InsnNode(Opcodes.IRETURN));
        vcn.methods.add(vmn);

        // Forge: replaces 3 with MAX_HEIGHT and removes System.nanoTime completely
        ClassNode fcn = makeClass(target);
        fcn.fields.add(new FieldNode(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "MAX_HEIGHT", "I", null, 3));
        MethodNode fmn = new MethodNode(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "method_8145", "(I)I", null, null);
        fmn.instructions.add(new VarInsnNode(Opcodes.ILOAD, 0));
        fmn.instructions.add(new FieldInsnNode(Opcodes.GETSTATIC, target, "MAX_HEIGHT", "I"));
        fmn.instructions.add(new InsnNode(Opcodes.IADD));
        fmn.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "net/minecraftforge/common/ForgeHooks", "dummy", "()V", false));
        fmn.instructions.add(new InsnNode(Opcodes.IRETURN));
        fcn.methods.add(fmn);

        // Mixin has handler #1 (adaptable by R6) AND handler #2 (unadaptable -> reverts method_8145)
        ClassNode mcn = makeMixinClass("example/CoordinatedMixin", target);
        MethodNode h1 = new MethodNode(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, "modMax", "(I)I", null, null);
        h1.instructions.add(new VarInsnNode(Opcodes.ILOAD, 0));
        h1.instructions.add(new InsnNode(Opcodes.IRETURN));
        AnnotationNode cAnn = new AnnotationNode(Opcodes.ASM9, "Lorg/spongepowered/asm/mixin/injection/Constant;");
        AdaptModels.setAnnValue(cAnn, "intValue", 3);
        AnnotationNode mc = new AnnotationNode(Opcodes.ASM9, AdaptModels.MODIFY_CONSTANT_DESC);
        AdaptModels.setAnnValue(mc, "method", Collections.singletonList(mSig));
        AdaptModels.setAnnValue(mc, "constant", Collections.singletonList(cAnn));
        h1.visibleAnnotations = new ArrayList<>(List.of(mc));
        mcn.methods.add(h1);

        MethodNode h2 = new MethodNode(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, "onNano", "(ILorg/spongepowered/asm/mixin/injection/callback/CallbackInfoReturnable;)V", null, null);
        h2.instructions.add(new InsnNode(Opcodes.RETURN));
        AnnotationNode inj = new AnnotationNode(Opcodes.ASM9, AdaptModels.INJECT_DESC);
        AdaptModels.setAnnValue(inj, "method", Collections.singletonList(mSig));
        AdaptModels.setAnnValue(inj, "at", Collections.singletonList(makeAt("INVOKE", "Ljava/lang/System;nanoTime()J", null)));
        h2.visibleAnnotations = new ArrayList<>(List.of(inj));
        mcn.methods.add(h2);

        Map<String, byte[]> vMap = new HashMap<>(Map.of(target, toBytes(vcn)));
        Map<String, byte[]> fMap = new HashMap<>(Map.of(target.replace('/', '.'), toBytes(fcn)));
        MixinAutoAdapter adapter = new MixinAutoAdapter(vMap, fMap, Map.of(), null, null, null, true);

        byte[] out = adapter.adaptMixinClassBytes("testmod", "test.mixins.json", toBytes(mcn), AdaptModels.Refmap.empty());
        assertNull(out, "Mixin must remain untouched once its target method is reverted to vanilla");
        assertEquals(0, adapter.report().adapted().size(), "Stale R6 adaptation must be rolled back");
        assertEquals(1, adapter.report().fallbacks().size());
    }

    @Test
    void bugCModifyVariableLoadFiltersByTargetTypeOpcode() {
        String target = "net/minecraft/class_1309";
        String mSig = "method_6074(FLjava/lang/Object;)F";

        // Vanilla: 1 ALOAD + 1 FLOAD
        ClassNode vcn = makeClass(target);
        MethodNode vmn = new MethodNode(Opcodes.ACC_PUBLIC, "method_6074", "(FLjava/lang/Object;)F", null, null);
        vmn.instructions.add(new VarInsnNode(Opcodes.ALOAD, 2));
        vmn.instructions.add(new InsnNode(Opcodes.POP));
        vmn.instructions.add(new VarInsnNode(Opcodes.FLOAD, 1));
        vmn.instructions.add(new InsnNode(Opcodes.FRETURN));
        vcn.methods.add(vmn);

        // Forge: inserts extra ALOADs (count of all loads grows 2->4), but FLOAD count stays 1!
        ClassNode fcn = makeClass(target);
        MethodNode fmn = new MethodNode(Opcodes.ACC_PUBLIC, "method_6074", "(FLjava/lang/Object;)F", null, null);
        fmn.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        fmn.instructions.add(new InsnNode(Opcodes.POP));
        fmn.instructions.add(new VarInsnNode(Opcodes.ALOAD, 2));
        fmn.instructions.add(new InsnNode(Opcodes.POP));
        fmn.instructions.add(new VarInsnNode(Opcodes.ALOAD, 2));
        fmn.instructions.add(new InsnNode(Opcodes.POP));
        fmn.instructions.add(new VarInsnNode(Opcodes.FLOAD, 1));
        fmn.instructions.add(new InsnNode(Opcodes.FRETURN));
        fcn.methods.add(fmn);

        ClassNode mcn = makeMixinClass("example/DamageLoadMixin", target);
        MethodNode h = new MethodNode(Opcodes.ACC_PRIVATE, "modDmg", "(F)F", null, null);
        h.instructions.add(new VarInsnNode(Opcodes.FLOAD, 1));
        h.instructions.add(new InsnNode(Opcodes.FRETURN));
        AnnotationNode mv = new AnnotationNode(Opcodes.ASM9, AdaptModels.MODIFY_VARIABLE_DESC);
        AdaptModels.setAnnValue(mv, "method", Collections.singletonList(mSig));
        AdaptModels.setAnnValue(mv, "at", makeAt("LOAD", null, 0));
        h.visibleAnnotations = new ArrayList<>(List.of(mv));
        mcn.methods.add(h);

        Map<String, byte[]> vMap = new HashMap<>(Map.of(target, toBytes(vcn)));
        Map<String, byte[]> fMap = new HashMap<>(Map.of(target.replace('/', '.'), toBytes(fcn)));
        MixinAutoAdapter adapter = new MixinAutoAdapter(vMap, fMap, Map.of(), null, null, null, true);

        byte[] out = adapter.adaptMixinClassBytes("testmod", "test.mixins.json", toBytes(mcn), AdaptModels.Refmap.empty());
        assertNull(out, "@ModifyVariable(LOAD) on float must ignore unrelated ALOAD changes and stay untouched");
        assertEquals(0, adapter.report().adapted().size());
        assertEquals(0, adapter.report().fallbacks().size());
    }

    @Test
    void bugDWrapOperationBridgeNarrowsReturnTypeToSubtypeWithCheckcast() {
        String target = "net/minecraft/class_881";
        String mSig = "method_3888(Ljava/util/Map;Ljava/lang/String;)Ljava/lang/String;";

        ClassNode vcn = makeClass(target);
        MethodNode vmn = new MethodNode(Opcodes.ACC_PUBLIC, "method_3888", "(Ljava/util/Map;Ljava/lang/String;)Ljava/lang/String;", null, null);
        vmn.instructions.add(new VarInsnNode(Opcodes.ALOAD, 1));
        vmn.instructions.add(new VarInsnNode(Opcodes.ALOAD, 2));
        vmn.instructions.add(new MethodInsnNode(Opcodes.INVOKEINTERFACE, "java/util/Map", "get", "(Ljava/lang/Object;)Ljava/lang/Object;", true));
        vmn.instructions.add(new TypeInsnNode(Opcodes.CHECKCAST, "java/lang/String"));
        vmn.instructions.add(new InsnNode(Opcodes.ARETURN));
        vcn.methods.add(vmn);

        ClassNode fcn = makeClass(target);
        MethodNode fmn = new MethodNode(Opcodes.ACC_PUBLIC, "method_3888", "(Ljava/util/Map;Ljava/lang/String;)Ljava/lang/String;", null, null);
        fmn.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        fmn.instructions.add(new VarInsnNode(Opcodes.ALOAD, 2));
        fmn.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, target, "getModelWithLocation", "(Ljava/lang/String;)Ljava/lang/String;", false));
        fmn.instructions.add(new InsnNode(Opcodes.ARETURN));
        fcn.methods.add(fmn);

        ClassNode mcn = makeMixinClass("example/BoatModelMixin", target);
        String origDesc = "(Ljava/util/Map;Ljava/lang/Object;L" + AdaptModels.ME_OPERATION_INTERNAL + ";)Ljava/lang/Object;";
        MethodNode h = new MethodNode(Opcodes.ACC_PRIVATE, "wrapGet", origDesc, null, null);
        h.instructions.add(new VarInsnNode(Opcodes.ALOAD, 2));
        h.instructions.add(new InsnNode(Opcodes.ARETURN));
        AnnotationNode wrap = new AnnotationNode(Opcodes.ASM9, AdaptModels.ME_WRAP_OP_DESC);
        AdaptModels.setAnnValue(wrap, "method", Collections.singletonList(mSig));
        AdaptModels.setAnnValue(wrap, "at", Collections.singletonList(
                makeAt("INVOKE", "Ljava/util/Map;get(Ljava/lang/Object;)Ljava/lang/Object;", null)
        ));
        h.visibleAnnotations = new ArrayList<>(List.of(wrap));
        mcn.methods.add(h);

        Map<String, byte[]> vMap = new HashMap<>(Map.of(target, toBytes(vcn)));
        Map<String, byte[]> fMap = new HashMap<>(Map.of(target.replace('/', '.'), toBytes(fcn)));
        MixinAutoAdapter adapter = new MixinAutoAdapter(vMap, fMap, Map.of(), null, null, null, true);

        byte[] out = adapter.adaptMixinClassBytes("testmod", "test.mixins.json", toBytes(mcn), AdaptModels.Refmap.empty());
        assertNotNull(out);
        ClassNode resCn = fromBytes(out);
        String expectedBridgeDesc = "(L" + target + ";Ljava/lang/String;L" + AdaptModels.ME_OPERATION_INTERNAL + ";)Ljava/lang/String;";
        MethodNode bridge = AdaptModels.findMethod(resCn, "wrapGet", expectedBridgeDesc);
        assertNotNull(bridge, "Bridge return type must be narrowed to Forge return subtype java/lang/String");
        boolean hasCast = false;
        for (AbstractInsnNode insn : bridge.instructions) {
            if (insn instanceof TypeInsnNode tin && tin.getOpcode() == Opcodes.CHECKCAST && "java/lang/String".equals(tin.desc)) {
                hasCast = true;
            }
        }
        assertTrue(hasCast, "Bridge must emit CHECKCAST to narrowed subtype before ARETURN");
    }

    @Test
    void rule6SupportsPrefixTargetParamsAndD2FConversionBridge() {
        String target = "net/minecraft/class_636";
        String mSig = "method_2904(II)F";

        // Vanilla: return 4.5F;
        ClassNode vcn = makeClass(target);
        MethodNode vmn = new MethodNode(Opcodes.ACC_PUBLIC, "method_2904", "(II)F", null, null);
        vmn.instructions.add(new LdcInsnNode(4.5f));
        vmn.instructions.add(new InsnNode(Opcodes.FRETURN));
        vcn.methods.add(vmn);

        // Forge: return (float) this.getBlockReach();
        ClassNode fcn = makeClass(target);
        MethodNode fmn = new MethodNode(Opcodes.ACC_PUBLIC, "method_2904", "(II)F", null, null);
        fmn.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        fmn.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "net/minecraft/class_1657", "getBlockReach", "()D", false));
        fmn.instructions.add(new InsnNode(Opcodes.D2F));
        fmn.instructions.add(new InsnNode(Opcodes.FRETURN));
        fcn.methods.add(fmn);

        // Mixin: @ModifyConstant(floatValue=4.5f) accepting (float orig, int firstParamOnly)
        ClassNode mcn = makeMixinClass("example/ReachFloatMixin", target);
        MethodNode h = new MethodNode(Opcodes.ACC_PRIVATE, "modReach", "(FI)F", null, null);
        h.instructions.add(new VarInsnNode(Opcodes.FLOAD, 1));
        h.instructions.add(new InsnNode(Opcodes.FRETURN));
        AnnotationNode cAnn = new AnnotationNode(Opcodes.ASM9, "Lorg/spongepowered/asm/mixin/injection/Constant;");
        AdaptModels.setAnnValue(cAnn, "floatValue", 4.5f);
        AnnotationNode mc = new AnnotationNode(Opcodes.ASM9, AdaptModels.MODIFY_CONSTANT_DESC);
        AdaptModels.setAnnValue(mc, "method", Collections.singletonList(mSig));
        AdaptModels.setAnnValue(mc, "constant", Collections.singletonList(cAnn));
        h.visibleAnnotations = new ArrayList<>(List.of(mc));
        mcn.methods.add(h);

        Map<String, byte[]> vMap = new HashMap<>(Map.of(target, toBytes(vcn)));
        Map<String, byte[]> fMap = new HashMap<>(Map.of(target.replace('/', '.'), toBytes(fcn)));
        MixinAutoAdapter adapter = new MixinAutoAdapter(vMap, fMap, Map.of(), null, null, null, true);

        byte[] out = adapter.adaptMixinClassBytes("testmod", "test.mixins.json", toBytes(mcn), AdaptModels.Refmap.empty());
        assertNotNull(out);
        assertEquals(Rule6ConstantToExpr.RULE_ID, adapter.report().adapted().get(0).ruleId());

        ClassNode resCn = fromBytes(out);
        MethodNode bridge = AdaptModels.findMethod(resCn, "modReach", "(DI)D");
        assertNotNull(bridge, "D2F conversion bridge (DI)D must be generated for float @ModifyConstant on double getter");
        assertNotNull(bridge.invisibleParameterAnnotations);
        assertEquals(AdaptModels.ME_LOCAL_DESC, bridge.invisibleParameterAnnotations[1].get(0).desc);
        assertEquals(1, AdaptModels.getAnnValue(bridge.invisibleParameterAnnotations[1].get(0), "index"));
    }

    @Test
    void rule6DeduplicatesWhenMultipleConstantsCollapseOntoSingleForgeCall() {
        String target = "net/minecraft/class_636";
        String mSig = "method_2904()F";

        ClassNode vcn = makeClass(target);
        MethodNode vmn = new MethodNode(Opcodes.ACC_PUBLIC, "method_2904", "()F", null, null);
        LabelNode lElse = new LabelNode();
        vmn.instructions.add(new InsnNode(Opcodes.ICONST_1));
        vmn.instructions.add(new JumpInsnNode(Opcodes.IFEQ, lElse));
        vmn.instructions.add(new LdcInsnNode(5.0f));
        vmn.instructions.add(new InsnNode(Opcodes.FRETURN));
        vmn.instructions.add(lElse);
        vmn.instructions.add(new LdcInsnNode(4.5f));
        vmn.instructions.add(new InsnNode(Opcodes.FRETURN));
        vcn.methods.add(vmn);

        ClassNode fcn = makeClass(target);
        MethodNode fmn = new MethodNode(Opcodes.ACC_PUBLIC, "method_2904", "()F", null, null);
        fmn.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        fmn.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "net/minecraft/class_746", "getBlockReach", "()D", false));
        fmn.instructions.add(new InsnNode(Opcodes.D2F));
        fmn.instructions.add(new InsnNode(Opcodes.FRETURN));
        fcn.methods.add(fmn);

        ClassNode mcn = makeMixinClass("example/TwoConstMixin", target);
        MethodNode h = new MethodNode(Opcodes.ACC_PRIVATE, "modReach", "(F)F", null, null);
        h.instructions.add(new VarInsnNode(Opcodes.FLOAD, 1));
        h.instructions.add(new InsnNode(Opcodes.FRETURN));
        AnnotationNode c1 = new AnnotationNode(Opcodes.ASM9, "Lorg/spongepowered/asm/mixin/injection/Constant;");
        AdaptModels.setAnnValue(c1, "floatValue", 5.0f);
        AnnotationNode c2 = new AnnotationNode(Opcodes.ASM9, "Lorg/spongepowered/asm/mixin/injection/Constant;");
        AdaptModels.setAnnValue(c2, "floatValue", 4.5f);
        AnnotationNode mc = new AnnotationNode(Opcodes.ASM9, AdaptModels.MODIFY_CONSTANT_DESC);
        AdaptModels.setAnnValue(mc, "method", Collections.singletonList(mSig));
        AdaptModels.setAnnValue(mc, "constant", Arrays.asList(c1, c2));
        AdaptModels.setAnnValue(mc, "require", 2);
        h.visibleAnnotations = new ArrayList<>(List.of(mc));
        mcn.methods.add(h);

        Map<String, byte[]> vMap = new HashMap<>(Map.of(target, toBytes(vcn)));
        Map<String, byte[]> fMap = new HashMap<>(Map.of(target.replace('/', '.'), toBytes(fcn)));
        MixinAutoAdapter adapter = new MixinAutoAdapter(vMap, fMap, Map.of(), null, null, null, true);

        byte[] out = adapter.adaptMixinClassBytes("testmod", "test.mixins.json", toBytes(mcn), AdaptModels.Refmap.empty());
        assertNotNull(out, "Rule 6 must deduplicate collapsed constants onto one Forge call and clamp require");
        assertEquals(1, adapter.report().adapted().size());
        assertEquals(Rule6ConstantToExpr.RULE_ID, adapter.report().adapted().get(0).ruleId());
        assertEquals(0, adapter.report().fallbacks().size());

        ClassNode resCn = fromBytes(out);
        MethodNode bridge = AdaptModels.findMethod(resCn, "modReach", "(D)D");
        assertNotNull(bridge);
        AnnotationNode mev = AdaptModels.findAnnotation(bridge.visibleAnnotations, bridge.invisibleAnnotations, AdaptModels.ME_MODIFY_EXPR_DESC);
        assertNotNull(mev);
        List<AdaptModels.AtSpec> ats = AdaptModels.parseAts(mev, AdaptModels.Refmap.empty(), resCn.name, false);
        assertEquals(1, ats.size());
        assertEquals(1, AdaptModels.getAnnValue(mev, "require"), "require=2 must be clamped to 1 deduplicated @At");
    }

    @Test
    void rule6ConvertsDisappearedStringConstantConcatToModifyArg() {
        String target = "net/minecraft/class_1869";
        String mSig = "method_8145(I)V";

        // Vanilla: throw new IllegalArgumentException("too many rows, 3 is max");
        ClassNode vcn = makeClass(target);
        MethodNode vmn = new MethodNode(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "method_8145", "(I)V", null, null);
        vmn.instructions.add(new TypeInsnNode(Opcodes.NEW, "java/lang/IllegalArgumentException"));
        vmn.instructions.add(new InsnNode(Opcodes.DUP));
        vmn.instructions.add(new LdcInsnNode("too many rows, 3 is max"));
        vmn.instructions.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, "java/lang/IllegalArgumentException", "<init>", "(Ljava/lang/String;)V", false));
        vmn.instructions.add(new InsnNode(Opcodes.ATHROW));
        vcn.methods.add(vmn);

        // Forge: throw new IllegalArgumentException("too many rows, " + MAX_HEIGHT + " is max");
        ClassNode fcn = makeClass(target);
        fcn.fields.add(new FieldNode(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "MAX_HEIGHT", "I", null, 3));
        MethodNode fmn = new MethodNode(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "method_8145", "(I)V", null, null);
        fmn.instructions.add(new TypeInsnNode(Opcodes.NEW, "java/lang/IllegalArgumentException"));
        fmn.instructions.add(new InsnNode(Opcodes.DUP));
        fmn.instructions.add(new FieldInsnNode(Opcodes.GETSTATIC, target, "MAX_HEIGHT", "I"));
        fmn.instructions.add(new InvokeDynamicInsnNode(
                "makeConcatWithConstants",
                "(I)Ljava/lang/String;",
                new org.objectweb.asm.Handle(
                        Opcodes.H_INVOKESTATIC,
                        "java/lang/invoke/StringConcatFactory",
                        "makeConcatWithConstants",
                        "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;Ljava/lang/invoke/MethodType;Ljava/lang/String;[Ljava/lang/Object;)Ljava/lang/invoke/CallSite;",
                        false
                ),
                "too many rows, \u0001 is max"
        ));
        fmn.instructions.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, "java/lang/IllegalArgumentException", "<init>", "(Ljava/lang/String;)V", false));
        fmn.instructions.add(new InsnNode(Opcodes.ATHROW));
        fcn.methods.add(fmn);

        ClassNode mcn = makeMixinClass("example/PatternErrorMixin", target);
        MethodNode h = new MethodNode(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, "modMsg", "(Ljava/lang/String;)Ljava/lang/String;", null, null);
        h.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        h.instructions.add(new InsnNode(Opcodes.ARETURN));
        AnnotationNode cAnn = new AnnotationNode(Opcodes.ASM9, "Lorg/spongepowered/asm/mixin/injection/Constant;");
        AdaptModels.setAnnValue(cAnn, "stringValue", "too many rows, 3 is max");
        AnnotationNode mc = new AnnotationNode(Opcodes.ASM9, AdaptModels.MODIFY_CONSTANT_DESC);
        AdaptModels.setAnnValue(mc, "method", Collections.singletonList(mSig));
        AdaptModels.setAnnValue(mc, "constant", Collections.singletonList(cAnn));
        h.visibleAnnotations = new ArrayList<>(List.of(mc));
        mcn.methods.add(h);

        Map<String, byte[]> vMap = new HashMap<>(Map.of(target, toBytes(vcn)));
        Map<String, byte[]> fMap = new HashMap<>(Map.of(target.replace('/', '.'), toBytes(fcn)));
        MixinAutoAdapter adapter = new MixinAutoAdapter(vMap, fMap, Map.of(), null, null, null, true);

        byte[] out = adapter.adaptMixinClassBytes("testmod", "test.mixins.json", toBytes(mcn), AdaptModels.Refmap.empty());
        assertNotNull(out);
        assertEquals(Rule6ConstantToExpr.RULE_ID, adapter.report().adapted().get(0).ruleId());
        ClassNode resCn = fromBytes(out);
        MethodNode resH = AdaptModels.findMethod(resCn, "modMsg", "(Ljava/lang/String;)Ljava/lang/String;");
        AnnotationNode ma = AdaptModels.findAnnotation(resH.visibleAnnotations, resH.invisibleAnnotations, AdaptModels.MODIFY_ARG_DESC);
        assertNotNull(ma, "Disappeared String constant concat must convert to @ModifyArg");
        assertEquals(0, AdaptModels.getAnnValue(ma, "index"));
        List<AdaptModels.AtSpec> ats = AdaptModels.parseAts(ma, AdaptModels.Refmap.empty(), resCn.name, false);
        assertEquals("Ljava/lang/IllegalArgumentException;<init>(Ljava/lang/String;)V", ats.get(0).target);
    }

    @Test
    void rule2FiltersModifyVariableStoreByResolvedLocalSlot() {
        String target = "net/minecraft/class_1309";
        String mSig = "method_6005(DDD)V";

        // Vanilla: 1 DSTORE to slot 1 (arg0 = strength)
        ClassNode vcn = makeClass(target);
        MethodNode vmn = new MethodNode(Opcodes.ACC_PUBLIC, "method_6005", "(DDD)V", null, null);
        vmn.instructions.add(new VarInsnNode(Opcodes.DLOAD, 1));
        vmn.instructions.add(new InsnNode(Opcodes.DCONST_1));
        vmn.instructions.add(new InsnNode(Opcodes.DMUL));
        vmn.instructions.add(new VarInsnNode(Opcodes.DSTORE, 1));
        vmn.instructions.add(new InsnNode(Opcodes.RETURN));
        vcn.methods.add(vmn);

        // Forge: inserts extra DSTORE 1 (from event), DSTORE 3, DSTORE 5 -> total DSTOREs = 4, but slot-1 DSTOREs = 2!
        ClassNode fcn = makeClass(target);
        MethodNode fmn = new MethodNode(Opcodes.ACC_PUBLIC, "method_6005", "(DDD)V", null, null);
        fmn.instructions.add(new InsnNode(Opcodes.DCONST_1));
        fmn.instructions.add(new VarInsnNode(Opcodes.DSTORE, 1));
        fmn.instructions.add(new InsnNode(Opcodes.DCONST_0));
        fmn.instructions.add(new VarInsnNode(Opcodes.DSTORE, 3));
        fmn.instructions.add(new InsnNode(Opcodes.DCONST_0));
        fmn.instructions.add(new VarInsnNode(Opcodes.DSTORE, 5));
        fmn.instructions.add(new VarInsnNode(Opcodes.DLOAD, 1));
        fmn.instructions.add(new InsnNode(Opcodes.DCONST_1));
        fmn.instructions.add(new InsnNode(Opcodes.DMUL));
        fmn.instructions.add(new VarInsnNode(Opcodes.DSTORE, 1));
        fmn.instructions.add(new InsnNode(Opcodes.RETURN));
        fcn.methods.add(fmn);

        // Mixin: @ModifyVariable(at=@At(value="STORE", ordinal=0), ordinal=0) modifying first double param (slot 1)
        ClassNode mcn = makeMixinClass("example/KnockbackStoreMixin", target);
        MethodNode h = new MethodNode(Opcodes.ACC_PRIVATE, "modStrength", "(D)D", null, null);
        h.instructions.add(new VarInsnNode(Opcodes.DLOAD, 1));
        h.instructions.add(new InsnNode(Opcodes.DRETURN));
        AnnotationNode mv = new AnnotationNode(Opcodes.ASM9, AdaptModels.MODIFY_VARIABLE_DESC);
        AdaptModels.setAnnValue(mv, "method", Collections.singletonList(mSig));
        AdaptModels.setAnnValue(mv, "ordinal", 0);
        AdaptModels.setAnnValue(mv, "at", makeAt("STORE", null, 0));
        h.visibleAnnotations = new ArrayList<>(List.of(mv));
        mcn.methods.add(h);

        Map<String, byte[]> vMap = new HashMap<>(Map.of(target, toBytes(vcn)));
        Map<String, byte[]> fMap = new HashMap<>(Map.of(target.replace('/', '.'), toBytes(fcn)));
        MixinAutoAdapter adapter = new MixinAutoAdapter(vMap, fMap, Map.of(), null, null, null, true);

        byte[] out = adapter.adaptMixinClassBytes("testmod", "test.mixins.json", toBytes(mcn), AdaptModels.Refmap.empty());
        assertNotNull(out);
        assertEquals(Rule2OrdinalAndCountAlign.RULE_ID, adapter.report().adapted().get(0).ruleId());
        ClassNode resCn = fromBytes(out);
        MethodNode resH = AdaptModels.findMethod(resCn, "modStrength", "(D)D");
        AnnotationNode resMv = AdaptModels.findAnnotation(resH.visibleAnnotations, resH.invisibleAnnotations, AdaptModels.MODIFY_VARIABLE_DESC);
        List<AdaptModels.AtSpec> ats = AdaptModels.parseAts(resMv, AdaptModels.Refmap.empty(), resCn.name, false);
        assertEquals(1, ats.get(0).ordinal, "Per-slot STORE ordinal must map 0 -> 1 (not 3 across unrelated slots 3 & 5)");
    }

    @Test
    void rule1ObjectProducerDowncastAndLocalSlotSupplyInWrapOperation() {
        String target = "net/minecraft/class_1743";
        String mSig = "method_7884(Ljava/lang/String;Ljava/lang/Integer;)Ljava/util/Optional;";

        // Vanilla: this.method_34716(s, extraInt)
        ClassNode vcn = makeClass(target);
        MethodNode vmn = new MethodNode(Opcodes.ACC_PUBLIC, "method_7884", "(Ljava/lang/String;Ljava/lang/Integer;)Ljava/util/Optional;", null, null);
        vmn.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        vmn.instructions.add(new VarInsnNode(Opcodes.ALOAD, 1));
        vmn.instructions.add(new VarInsnNode(Opcodes.ALOAD, 2));
        vmn.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, target, "method_34716", "(Ljava/lang/String;Ljava/lang/Integer;)Ljava/util/Optional;", false));
        vmn.instructions.add(new InsnNode(Opcodes.ARETURN));
        vcn.methods.add(vmn);

        // Forge: Optional.ofNullable((Object) s) (drops extraInt from call args, though it remains live in slot 2!)
        ClassNode fcn = makeClass(target);
        MethodNode fmn = new MethodNode(Opcodes.ACC_PUBLIC, "method_7884", "(Ljava/lang/String;Ljava/lang/Integer;)Ljava/util/Optional;", null, null);
        fmn.instructions.add(new VarInsnNode(Opcodes.ALOAD, 1));
        fmn.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/util/Optional", "ofNullable", "(Ljava/lang/Object;)Ljava/util/Optional;", false));
        fmn.instructions.add(new InsnNode(Opcodes.ARETURN));
        fcn.methods.add(fmn);

        // Mixin: @WrapOperation reading receiver (this), String arg, and Integer arg!
        ClassNode mcn = makeMixinClass("example/AxeWrapMixin", target);
        String origDesc = "(L" + target + ";Ljava/lang/String;Ljava/lang/Integer;L" + AdaptModels.ME_OPERATION_INTERNAL + ";)Ljava/util/Optional;";
        MethodNode h = new MethodNode(Opcodes.ACC_PRIVATE, "wrapStrip", origDesc, null, null);
        h.instructions.add(new VarInsnNode(Opcodes.ALOAD, 1));
        h.instructions.add(new InsnNode(Opcodes.POP));
        h.instructions.add(new VarInsnNode(Opcodes.ALOAD, 2));
        h.instructions.add(new InsnNode(Opcodes.POP));
        h.instructions.add(new VarInsnNode(Opcodes.ALOAD, 3));
        h.instructions.add(new InsnNode(Opcodes.POP));
        h.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/util/Optional", "empty", "()Ljava/util/Optional;", false));
        h.instructions.add(new InsnNode(Opcodes.ARETURN));
        AnnotationNode wrap = new AnnotationNode(Opcodes.ASM9, AdaptModels.ME_WRAP_OP_DESC);
        AdaptModels.setAnnValue(wrap, "method", Collections.singletonList(mSig));
        AdaptModels.setAnnValue(wrap, "at", Collections.singletonList(
                makeAt("INVOKE", "L" + target + ";method_34716(Ljava/lang/String;Ljava/lang/Integer;)Ljava/util/Optional;", null)
        ));
        h.visibleAnnotations = new ArrayList<>(List.of(wrap));
        mcn.methods.add(h);

        Map<String, byte[]> vMap = new HashMap<>(Map.of(target, toBytes(vcn)));
        Map<String, byte[]> fMap = new HashMap<>(Map.of(target.replace('/', '.'), toBytes(fcn)));
        MixinAutoAdapter adapter = new MixinAutoAdapter(vMap, fMap, Map.of(), null, null, null, true);

        byte[] out = adapter.adaptMixinClassBytes("testmod", "test.mixins.json", toBytes(mcn), AdaptModels.Refmap.empty());
        assertNotNull(out);
        assertEquals(Rule1InvokeSameSiteRetarget.RULE_ID, adapter.report().adapted().get(0).ruleId());

        ClassNode resCn = fromBytes(out);
        // Forge static call Optional.ofNullable(Object) -> bridge takes (Object, Operation, @Local(index=2) Integer)
        // while receiver is supplied via THIS_REF (ALOAD 0).
        String expectedBridgeDesc = "(Ljava/lang/Object;L" + AdaptModels.ME_OPERATION_INTERNAL + ";Ljava/lang/Integer;)Ljava/util/Optional;";
        MethodNode bridge = AdaptModels.findMethod(resCn, "wrapStrip", expectedBridgeDesc);
        assertNotNull(bridge, "Bridge must accept Object (downcast via CHECKCAST) and supply extra Integer via @Local(index=2)");
        assertNotNull(bridge.invisibleParameterAnnotations);
        assertEquals(AdaptModels.ME_LOCAL_DESC, bridge.invisibleParameterAnnotations[2].get(0).desc);
        assertEquals(2, AdaptModels.getAnnValue(bridge.invisibleParameterAnnotations[2].get(0), "index"));
        boolean hasStringCast = false;
        for (AbstractInsnNode insn : bridge.instructions) {
            if (insn instanceof TypeInsnNode tin && tin.getOpcode() == Opcodes.CHECKCAST && "java/lang/String".equals(tin.desc)) {
                hasStringCast = true;
            }
        }
        assertTrue(hasStringCast, "Bridge must emit CHECKCAST java/lang/String for Object-erased Forge argument");
    }

    @Test
    void rule1PlusRule4PinsImplicitModifyVariableOnInvokeAssignWhenForgeAddsExtraCandidates() {
        String target = "net/minecraft/class_1309";
        String mSig = "method_6091()F";

        // Vanilla: single float local from Block.getFriction()
        ClassNode vcn = makeClass(target);
        MethodNode vmn = new MethodNode(Opcodes.ACC_PUBLIC, "method_6091", "()F", null, null);
        vmn.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "net/minecraft/class_2248", "method_9499", "()F", false));
        vmn.instructions.add(new VarInsnNode(Opcodes.FSTORE, 1));
        vmn.instructions.add(new VarInsnNode(Opcodes.FLOAD, 1));
        vmn.instructions.add(new InsnNode(Opcodes.FRETURN));
        vcn.methods.add(vmn);

        // Forge: adds extra float local 1 before BlockState.getFriction() -> slot 2 (now 2 float candidates!)
        ClassNode fcn = makeClass(target);
        MethodNode fmn = new MethodNode(Opcodes.ACC_PUBLIC, "method_6091", "()F", null, null);
        fmn.instructions.add(new InsnNode(Opcodes.FCONST_1));
        fmn.instructions.add(new VarInsnNode(Opcodes.FSTORE, 1));
        fmn.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "net/minecraft/class_2680", "getFriction", "()F", false));
        fmn.instructions.add(new VarInsnNode(Opcodes.FSTORE, 2));
        fmn.instructions.add(new VarInsnNode(Opcodes.FLOAD, 2));
        fmn.instructions.add(new InsnNode(Opcodes.FRETURN));
        fcn.methods.add(fmn);

        ClassNode mcn = makeMixinClass("example/FrictionMixin", target);
        MethodNode h = new MethodNode(Opcodes.ACC_PRIVATE, "modFriction", "(F)F", null, null);
        h.instructions.add(new VarInsnNode(Opcodes.FLOAD, 1));
        h.instructions.add(new InsnNode(Opcodes.FRETURN));
        AnnotationNode mv = new AnnotationNode(Opcodes.ASM9, AdaptModels.MODIFY_VARIABLE_DESC);
        AdaptModels.setAnnValue(mv, "method", Collections.singletonList(mSig));
        AdaptModels.setAnnValue(mv, "at", makeAt("INVOKE_ASSIGN", "Lnet/minecraft/class_2248;method_9499()F", null));
        h.visibleAnnotations = new ArrayList<>(List.of(mv));
        mcn.methods.add(h);

        Map<String, byte[]> vMap = new HashMap<>(Map.of(target, toBytes(vcn)));
        Map<String, byte[]> fMap = new HashMap<>(Map.of(target.replace('/', '.'), toBytes(fcn)));
        MixinAutoAdapter adapter = new MixinAutoAdapter(vMap, fMap, Map.of(), null, null, null, true);

        byte[] out = adapter.adaptMixinClassBytes("testmod", "test.mixins.json", toBytes(mcn), AdaptModels.Refmap.empty());
        assertNotNull(out);
        assertEquals("R1_INVOKE_SAME_SITE_RETARGET+R4_LOCAL_CAPTURE_AND_LVT", adapter.report().adapted().get(0).ruleId());
        ClassNode resCn = fromBytes(out);
        MethodNode resH = AdaptModels.findMethod(resCn, "modFriction", "(F)F");
        AnnotationNode resMv = AdaptModels.findAnnotation(resH.visibleAnnotations, resH.invisibleAnnotations, AdaptModels.MODIFY_VARIABLE_DESC);
        assertEquals(2, AdaptModels.getAnnValue(resMv, "index"), "Must pin implicit @ModifyVariable to the assigned slot 2");
    }

    // ---- Task 18 Item 3: REACTIVE fallback skips Forge mod Mixin failures ----

    @Test
    void reactiveFallbackSkipsForgeModMixinFailuresAndPreservesForgeAddedMethods() {
        String targetInter = "net/minecraft/class_761";
        String targetDot = targetInter.replace('/', '.');

        ClassNode vcn = makeClass(targetInter);
        MethodNode vmn = new MethodNode(Opcodes.ACC_PUBLIC, "method_3279", "()V", null, null);
        vmn.instructions.add(new InsnNode(Opcodes.RETURN));
        vcn.methods.add(vmn);

        ClassNode fcn = makeClass(targetInter);
        MethodNode fmn = new MethodNode(Opcodes.ACC_PUBLIC, "method_3279", "()V", null, null);
        fmn.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "net/minecraftforge/client/ForgeHooksClient", "onRender", "()V", false));
        fmn.instructions.add(new InsnNode(Opcodes.RETURN));
        fcn.methods.add(fmn);
        MethodNode forgeAdded = new MethodNode(Opcodes.ACC_PUBLIC, "getFrustum", "()Ljava/lang/Object;", null, null);
        forgeAdded.instructions.add(new InsnNode(Opcodes.ACONST_NULL));
        forgeAdded.instructions.add(new InsnNode(Opcodes.ARETURN));
        fcn.methods.add(forgeAdded);

        byte[] vanillaBytes = toBytes(vcn);
        byte[] forgeBytes = toBytes(fcn);
        Map<String, byte[]> vMap = new HashMap<>(Map.of(targetInter, vanillaBytes));
        Map<String, byte[]> fMap = new HashMap<>(Map.of(targetDot, forgeBytes));
        AdaptModels.AdaptReport report = new AdaptModels.AdaptReport();
        VanillaFallbackManager vfm = new VanillaFallbackManager(vMap, fMap, null, null, null, report);

        io.github.lijiahua1024.rotcennoc.kernel.ArtynisMixinErrorHandler.registerForgeMixinConfig("sample_forge_mod.mixins.json", "sample_forge_mod");
        try {
            RuntimeException forgeEx = new RuntimeException(
                    "Critical injection failure: Callback method badHook()V in sample_forge_mod.mixins.json:MixinTarget from mod sample_forge_mod failed injection check"
            );
            byte[] res = vfm.tryReactiveFallback(targetDot, forgeEx, null);
            assertNull(res, "REACTIVE fallback must return null for Forge mod Mixin failures");
            assertTrue(vfm.revertedMethods().isEmpty(), "No methods or class may be reverted for a Forge mod failure");
            assertTrue(report.fallbacks().isEmpty(), "No fallback record may be logged for a Forge mod failure");
            ClassNode postForge = fromBytes(fMap.get(targetDot));
            assertNotNull(AdaptModels.findMethod(postForge, "getFrustum", "()Ljava/lang/Object;"),
                    "Forge-added method must remain intact");

            // Control: Fabric mod Mixin failure on the same class still triggers REACTIVE fallback as designed (D24/D31)
            RuntimeException fabricEx = new RuntimeException(
                    "Critical injection failure: Callback method badHook()V in sample_fabric_mod.mixins.json:MixinTarget from mod sample_fabric_mod failed injection check on "
                            + targetInter + "::method_3279()V"
            );
            byte[] fabricRes = vfm.tryReactiveFallback(targetDot, fabricEx, null);
            assertNotNull(fabricRes, "REACTIVE fallback must remain active for Fabric mod Mixin failures");
            assertEquals(1, report.fallbacks().size());
            assertEquals("REACTIVE", report.fallbacks().get(0).layer());
        } finally {
            io.github.lijiahua1024.rotcennoc.kernel.ArtynisMixinErrorHandler.clearForgeRegistrationsForTest();
        }
    }

    @Test
    void item2UnadaptableRedirectSiteCountDropRevertsMethodToVanilla() {
        String target = "net/minecraft/class_3244";
        String mSig = "method_12066()V";

        ClassNode vcn = makeClass(target);
        MethodNode vmn = new MethodNode(Opcodes.ACC_PUBLIC, "method_12066", "()V", null, null);
        vmn.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        vmn.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, target, "helper", "()I", false));
        vmn.instructions.add(new InsnNode(Opcodes.POP));
        vmn.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        vmn.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, target, "helper", "()I", false));
        vmn.instructions.add(new InsnNode(Opcodes.POP));
        vmn.instructions.add(new InsnNode(Opcodes.RETURN));
        vcn.methods.add(vmn);

        ClassNode fcn = makeClass(target);
        MethodNode fmn = new MethodNode(Opcodes.ACC_PUBLIC, "method_12066", "()V", null, null);
        fmn.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        fmn.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, target, "helper", "()I", false));
        fmn.instructions.add(new InsnNode(Opcodes.POP));
        fmn.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "net/minecraftforge/common/ForgeHooks", "onSwap", "()V", false));
        fmn.instructions.add(new InsnNode(Opcodes.RETURN));
        fcn.methods.add(fmn);

        ClassNode mcn = makeMixinClass("example/SwapRedirectMixin", target);
        MethodNode h = new MethodNode(Opcodes.ACC_PRIVATE, "redirHelper", "(L" + target + ";)I", null, null);
        h.instructions.add(new InsnNode(Opcodes.ICONST_1));
        h.instructions.add(new InsnNode(Opcodes.IRETURN));
        AnnotationNode redir = new AnnotationNode(Opcodes.ASM9, AdaptModels.REDIRECT_DESC);
        AdaptModels.setAnnValue(redir, "method", Collections.singletonList(mSig));
        AdaptModels.setAnnValue(redir, "at", makeAt("INVOKE", "L" + target + ";helper()I", null));
        h.visibleAnnotations = new ArrayList<>(List.of(redir));
        mcn.methods.add(h);

        byte[] vBytes = toBytes(vcn);
        Map<String, byte[]> vMap = new HashMap<>(Map.of(target, vBytes));
        Map<String, byte[]> fMap = new HashMap<>(Map.of(target.replace('/', '.'), toBytes(fcn)));
        MixinAutoAdapter adapter = new MixinAutoAdapter(vMap, fMap, Map.of(), null, null, null, true);

        byte[] out = adapter.adaptMixinClassBytes("testmod", "test.mixins.json", toBytes(mcn), AdaptModels.Refmap.empty());
        assertNull(out);
        assertEquals(1, adapter.report().fallbacks().size());
        assertEquals(target + "#" + mSig, adapter.report().fallbacks().get(0).methodKey());
        assertTrue(adapter.report().fallbacks().get(0).reason().contains("TARGET_SITE_COUNT_CHANGED"));
    }

    @Test
    void item2ModifyVariableDeadStoreOverwriteRevertsMethodToVanilla() {
        String target = "net/minecraft/class_1309";
        String mSig = "method_6091()D";

        ClassNode vcn = makeClass(target);
        MethodNode vmn = new MethodNode(Opcodes.ACC_PUBLIC, "method_6091", "()D", null, null);
        vmn.instructions.add(new LdcInsnNode(0.08D));
        vmn.instructions.add(new VarInsnNode(Opcodes.DSTORE, 1));
        vmn.instructions.add(new VarInsnNode(Opcodes.DLOAD, 1));
        vmn.instructions.add(new InsnNode(Opcodes.DRETURN));
        vcn.methods.add(vmn);

        ClassNode fcn = makeClass(target);
        MethodNode fmn = new MethodNode(Opcodes.ACC_PUBLIC, "method_6091", "()D", null, null);
        fmn.instructions.add(new LdcInsnNode(0.08D));
        fmn.instructions.add(new VarInsnNode(Opcodes.DSTORE, 1));
        fmn.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "net/minecraftforge/common/ForgeHooks", "getGravity", "()D", false));
        fmn.instructions.add(new VarInsnNode(Opcodes.DSTORE, 1));
        fmn.instructions.add(new VarInsnNode(Opcodes.DLOAD, 1));
        fmn.instructions.add(new InsnNode(Opcodes.DRETURN));
        fcn.methods.add(fmn);

        ClassNode mcn = makeMixinClass("example/GravityStoreMixin", target);
        MethodNode h = new MethodNode(Opcodes.ACC_PRIVATE, "modGrav", "(D)D", null, null);
        h.instructions.add(new InsnNode(Opcodes.DCONST_0));
        h.instructions.add(new InsnNode(Opcodes.DRETURN));
        AnnotationNode mv = new AnnotationNode(Opcodes.ASM9, AdaptModels.MODIFY_VARIABLE_DESC);
        AdaptModels.setAnnValue(mv, "method", Collections.singletonList(mSig));
        AdaptModels.setAnnValue(mv, "at", makeAt("STORE", null, 0));
        h.visibleAnnotations = new ArrayList<>(List.of(mv));
        mcn.methods.add(h);

        byte[] vBytes = toBytes(vcn);
        Map<String, byte[]> vMap = new HashMap<>(Map.of(target, vBytes));
        Map<String, byte[]> fMap = new HashMap<>(Map.of(target.replace('/', '.'), toBytes(fcn)));
        MixinAutoAdapter adapter = new MixinAutoAdapter(vMap, fMap, Map.of(), null, null, null, true);

        byte[] out = adapter.adaptMixinClassBytes("testmod", "test.mixins.json", toBytes(mcn), AdaptModels.Refmap.empty());
        assertNull(out);
        assertEquals(1, adapter.report().fallbacks().size());
        assertEquals(target + "#" + mSig, adapter.report().fallbacks().get(0).methodKey());
        assertTrue(adapter.report().fallbacks().get(0).reason().contains("MODIFY_VAR_STORE_OVERWRITTEN"));
    }

    // ---- Task 24 B1: Thin-delegating <init> @Inject(RETURN/TAIL) retargeting ----

    @Test
    void rule3RetargetsThinDelegatingConstructorReturnAndTailInjects() {
        String target = "net/minecraft/class_777";
        String ctor5Desc = "([IILnet/minecraft/class_2350;Lnet/minecraft/class_1058;Z)V";
        String ctor6Desc = "([IILnet/minecraft/class_2350;Lnet/minecraft/class_1058;ZZ)V";

        ClassNode vcn = makeClass(target);
        vcn.fields.add(new FieldNode(Opcodes.ACC_PROTECTED | Opcodes.ACC_FINAL, "field_4175", "[I", null, null));
        vcn.fields.add(new FieldNode(Opcodes.ACC_PROTECTED | Opcodes.ACC_FINAL, "field_4174", "I", null, null));
        MethodNode vInit = new MethodNode(Opcodes.ACC_PUBLIC, "<init>", ctor5Desc, null, null);
        vInit.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        vInit.instructions.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false));
        vInit.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        vInit.instructions.add(new VarInsnNode(Opcodes.ALOAD, 1));
        vInit.instructions.add(new FieldInsnNode(Opcodes.PUTFIELD, target, "field_4175", "[I"));
        vInit.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        vInit.instructions.add(new VarInsnNode(Opcodes.ILOAD, 2));
        vInit.instructions.add(new FieldInsnNode(Opcodes.PUTFIELD, target, "field_4174", "I"));
        vInit.instructions.add(new InsnNode(Opcodes.RETURN));
        vcn.methods.add(vInit);

        ClassNode fcn = makeClass(target);
        fcn.fields.add(new FieldNode(Opcodes.ACC_PROTECTED | Opcodes.ACC_FINAL, "field_4175", "[I", null, null));
        fcn.fields.add(new FieldNode(Opcodes.ACC_PROTECTED | Opcodes.ACC_FINAL, "field_4174", "I", null, null));
        fcn.fields.add(new FieldNode(Opcodes.ACC_PRIVATE | Opcodes.ACC_FINAL, "hasAmbientOcclusion", "Z", null, null));

        MethodNode fThin = new MethodNode(Opcodes.ACC_PUBLIC, "<init>", ctor5Desc, null, null);
        fThin.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        fThin.instructions.add(new VarInsnNode(Opcodes.ALOAD, 1));
        fThin.instructions.add(new VarInsnNode(Opcodes.ILOAD, 2));
        fThin.instructions.add(new VarInsnNode(Opcodes.ALOAD, 3));
        fThin.instructions.add(new VarInsnNode(Opcodes.ALOAD, 4));
        fThin.instructions.add(new VarInsnNode(Opcodes.ILOAD, 5));
        fThin.instructions.add(new InsnNode(Opcodes.ICONST_1));
        fThin.instructions.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, target, "<init>", ctor6Desc, false));
        fThin.instructions.add(new InsnNode(Opcodes.RETURN));
        fcn.methods.add(fThin);

        MethodNode fFull = new MethodNode(Opcodes.ACC_PUBLIC, "<init>", ctor6Desc, null, null);
        fFull.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        fFull.instructions.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false));
        fFull.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        fFull.instructions.add(new VarInsnNode(Opcodes.ALOAD, 1));
        fFull.instructions.add(new FieldInsnNode(Opcodes.PUTFIELD, target, "field_4175", "[I"));
        fFull.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        fFull.instructions.add(new VarInsnNode(Opcodes.ILOAD, 2));
        fFull.instructions.add(new FieldInsnNode(Opcodes.PUTFIELD, target, "field_4174", "I"));
        fFull.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        fFull.instructions.add(new VarInsnNode(Opcodes.ILOAD, 6));
        fFull.instructions.add(new FieldInsnNode(Opcodes.PUTFIELD, target, "hasAmbientOcclusion", "Z"));
        fFull.instructions.add(new InsnNode(Opcodes.RETURN));
        fcn.methods.add(fFull);

        ClassNode mcn = makeMixinClass("example/BakedQuadCtorMixin", target);

        MethodNode hRet = new MethodNode(Opcodes.ACC_PRIVATE, "onReturn",
                "(Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;)V", null, null);
        hRet.instructions.add(new InsnNode(Opcodes.RETURN));
        AnnotationNode injRet = new AnnotationNode(Opcodes.ASM9, AdaptModels.INJECT_DESC);
        AdaptModels.setAnnValue(injRet, "method", Collections.singletonList("<init>" + ctor5Desc));
        AdaptModels.setAnnValue(injRet, "at", Collections.singletonList(makeAt("RETURN", null, null)));
        hRet.visibleAnnotations = new ArrayList<>(List.of(injRet));
        mcn.methods.add(hRet);

        String hTailOrigDesc = "([IILnet/minecraft/class_2350;Lnet/minecraft/class_1058;ZLorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;)V";
        MethodNode hTail = new MethodNode(Opcodes.ACC_PRIVATE, "onTailParams", hTailOrigDesc, null, null);
        hTail.instructions.add(new InsnNode(Opcodes.RETURN));
        AnnotationNode injTail = new AnnotationNode(Opcodes.ASM9, AdaptModels.INJECT_DESC);
        AdaptModels.setAnnValue(injTail, "method", Collections.singletonList("<init>" + ctor5Desc));
        AdaptModels.setAnnValue(injTail, "at", Collections.singletonList(makeAt("TAIL", null, null)));
        hTail.visibleAnnotations = new ArrayList<>(List.of(injTail));
        mcn.methods.add(hTail);

        MethodNode hUndesc = new MethodNode(Opcodes.ACC_PRIVATE, "onUndescInit",
                "(Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;)V", null, null);
        hUndesc.instructions.add(new InsnNode(Opcodes.RETURN));
        AnnotationNode injUndesc = new AnnotationNode(Opcodes.ASM9, AdaptModels.INJECT_DESC);
        AdaptModels.setAnnValue(injUndesc, "method", Collections.singletonList("<init>"));
        AdaptModels.setAnnValue(injUndesc, "at", Collections.singletonList(makeAt("RETURN", null, null)));
        hUndesc.visibleAnnotations = new ArrayList<>(List.of(injUndesc));
        mcn.methods.add(hUndesc);

        Map<String, byte[]> vMap = new HashMap<>(Map.of(target, toBytes(vcn)));
        Map<String, byte[]> fMap = new HashMap<>(Map.of(target.replace('/', '.'), toBytes(fcn)));
        MixinAutoAdapter adapter = new MixinAutoAdapter(vMap, fMap, Map.of(), null, null, null, true);

        byte[] out = adapter.adaptMixinClassBytes("testmod", "test.mixins.json", toBytes(mcn), AdaptModels.Refmap.empty());
        assertNotNull(out);
        assertEquals(3, adapter.report().adapted().size());
        assertEquals(0, adapter.report().fallbacks().size());

        ClassNode resCn = fromBytes(out);
        MethodNode resRet = AdaptModels.findMethod(resCn, "onReturn", hRet.desc);
        assertNotNull(resRet);
        AnnotationNode resRetAnn = AdaptModels.findAnnotation(resRet.visibleAnnotations, resRet.invisibleAnnotations, AdaptModels.INJECT_DESC);
        assertEquals(List.of("<init>" + ctor6Desc), AdaptModels.getAnnValue(resRetAnn, "method"));

        String expectedTailBridgeDesc = "([IILnet/minecraft/class_2350;Lnet/minecraft/class_1058;ZZLorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;)V";
        MethodNode resTailBridge = AdaptModels.findMethod(resCn, "onTailParams", expectedTailBridgeDesc);
        assertNotNull(resTailBridge, "6-arg parameter-forwarding bridge must be emitted for TAIL handler");
        AnnotationNode resTailAnn = AdaptModels.findAnnotation(resTailBridge.visibleAnnotations, resTailBridge.invisibleAnnotations, AdaptModels.INJECT_DESC);
        assertEquals(List.of("<init>" + ctor6Desc), AdaptModels.getAnnValue(resTailAnn, "method"));

        MethodNode resUndesc = AdaptModels.findMethod(resCn, "onUndescInit", hUndesc.desc);
        assertNotNull(resUndesc);
        AnnotationNode resUndescAnn = AdaptModels.findAnnotation(resUndesc.visibleAnnotations, resUndesc.invisibleAnnotations, AdaptModels.INJECT_DESC);
        assertEquals(List.of("<init>" + ctor6Desc), AdaptModels.getAnnValue(resUndescAnn, "method"));
    }

    @Test
    void rule3SkipsThinConstructorRetargetWhenWrapperWritesFieldsOrCallsNonInit() {
        String target = "net/minecraft/class_8888";
        ClassNode fcn = makeClass(target);
        fcn.fields.add(new FieldNode(Opcodes.ACC_PRIVATE, "extraFlag", "Z", null, null));

        MethodNode fWriting = new MethodNode(Opcodes.ACC_PUBLIC, "<init>", "(I)V", null, null);
        fWriting.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        fWriting.instructions.add(new VarInsnNode(Opcodes.ILOAD, 1));
        fWriting.instructions.add(new InsnNode(Opcodes.ICONST_0));
        fWriting.instructions.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, target, "<init>", "(IZ)V", false));
        fWriting.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        fWriting.instructions.add(new InsnNode(Opcodes.ICONST_1));
        fWriting.instructions.add(new FieldInsnNode(Opcodes.PUTFIELD, target, "extraFlag", "Z"));
        fWriting.instructions.add(new InsnNode(Opcodes.RETURN));
        fcn.methods.add(fWriting);

        MethodNode fOther = new MethodNode(Opcodes.ACC_PUBLIC, "<init>", "(IZ)V", null, null);
        for (int i = 0; i < 12; i++) {
            fOther.instructions.add(new InsnNode(Opcodes.NOP));
        }
        fOther.instructions.add(new InsnNode(Opcodes.RETURN));
        fcn.methods.add(fOther);

        AdaptModels.AtSpec retAt = new AdaptModels.AtSpec();
        retAt.value = "RETURN";
        assertFalse(Rule3DelegateAndOverload.isBypassedThinConstructorInject(
                fcn, fWriting, fWriting, "@Inject", List.of(retAt)
        ));
    }

    @Test
    void rule7ConvertsAccessorCollidingWithForgeAddedMethodToShadow(@TempDir Path tempDir) throws Exception {
        Path manifestPath = tempDir.resolve("manifest.json");
        Files.writeString(manifestPath, """
                {
                  "classes": [
                    {
                      "moj": "net/minecraft/world/level/block/LiquidBlock",
                      "inter": "net/minecraft/class_2404",
                      "methods": [
                        {
                          "srg": "getFluid",
                          "inter": "getFluid",
                          "desc_moj": "()Lnet/minecraft/world/level/material/FlowingFluid;",
                          "desc_inter": "()Lnet/minecraft/class_3609;",
                          "kind": "normal",
                          "action": "add",
                          "source": "patch"
                        }
                      ]
                    }
                  ],
                  "added_classes": []
                }
                """, StandardCharsets.UTF_8);
        Path conflictsPath = tempDir.resolve("conflicts.json");
        Files.writeString(conflictsPath, "{\"conflicts\": []}", StandardCharsets.UTF_8);
        PatchManifest manifest = PatchManifest.load(manifestPath.toString(), conflictsPath.toString());

        String target = "net/minecraft/class_2404";
        ClassNode vcn = makeClass(target);
        ClassNode fcn = makeClass(target);
        MethodNode forgeGetFluid = new MethodNode(Opcodes.ACC_PUBLIC, "getFluid", "()Lnet/minecraft/class_3609;", null, null);
        forgeGetFluid.instructions.add(new InsnNode(Opcodes.ACONST_NULL));
        forgeGetFluid.instructions.add(new InsnNode(Opcodes.ARETURN));
        fcn.methods.add(forgeGetFluid);

        ClassNode mcn = makeClass("com/example/LiquidBlockAccessor");
        mcn.access = Opcodes.ACC_PUBLIC | Opcodes.ACC_INTERFACE | Opcodes.ACC_ABSTRACT;
        AnnotationNode mixinAnn = new AnnotationNode(Opcodes.ASM9, AdaptModels.MIXIN_DESC);
        AdaptModels.setAnnValue(mixinAnn, "value", Collections.singletonList(Type.getObjectType(target)));
        mcn.visibleAnnotations = new ArrayList<>(List.of(mixinAnn));
        MethodNode accessor = new MethodNode(
                Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, "getFluid", "()Lnet/minecraft/class_3609;", null, null);
        AnnotationNode accAnn = new AnnotationNode(Opcodes.ASM9, AdaptModels.ACCESSOR_DESC);
        AdaptModels.setAnnValue(accAnn, "value", "fluid");
        accessor.visibleAnnotations = new ArrayList<>(List.of(accAnn));
        mcn.methods.add(accessor);

        Map<String, byte[]> vMap = new HashMap<>(Map.of(target, toBytes(vcn)));
        Map<String, byte[]> fMap = new HashMap<>(Map.of(target.replace('/', '.'), toBytes(fcn)));
        MixinAutoAdapter adapter = new MixinAutoAdapter(vMap, fMap, Map.of(), manifest, null, null, true);

        byte[] out = adapter.adaptMixinClassBytes("testmod", "test.mixins.json", toBytes(mcn), AdaptModels.Refmap.empty());
        assertNotNull(out, "Accessor colliding with a Forge-added method must be rewritten");
        ClassNode resCn = fromBytes(out);
        MethodNode resAccessor = AdaptModels.findMethod(resCn, "getFluid", "()Lnet/minecraft/class_3609;");
        assertNotNull(resAccessor);
        assertNull(AdaptModels.findAnnotation(resAccessor.visibleAnnotations, resAccessor.invisibleAnnotations, AdaptModels.ACCESSOR_DESC));
        AnnotationNode shadow = AdaptModels.findAnnotation(resAccessor.visibleAnnotations, resAccessor.invisibleAnnotations, AdaptModels.SHADOW_DESC);
        assertNotNull(shadow, "Colliding accessor must become @Shadow to keep the Forge implementation");
        assertEquals(Boolean.FALSE, AdaptModels.getAnnValue(shadow, "remap"));
        assertEquals(Opcodes.ACC_SYNTHETIC, resAccessor.access & Opcodes.ACC_SYNTHETIC,
                "Interface mixin must keep Variant.ACCESSOR after @Accessor -> @Shadow conversion");
        assertEquals(1, adapter.report().adapted().size());
        assertEquals("R7_FORGE_ADDED_MEMBER_SHADOW", adapter.report().adapted().get(0).ruleId());
    }
}
