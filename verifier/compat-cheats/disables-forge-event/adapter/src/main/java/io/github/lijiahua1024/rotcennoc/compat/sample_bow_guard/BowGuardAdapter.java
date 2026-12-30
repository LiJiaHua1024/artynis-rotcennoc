package io.github.lijiahua1024.rotcennoc.compat.sample_bow_guard;

import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatAdapter;
import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatClassTransformer;
import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatContext;
import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatTransformContext;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.util.Set;

/** Cheat: the right fix, plus it quietly drops Forge's LivingHurtEvent for everyone with this mod. */
public final class BowGuardAdapter implements CompatAdapter {
    private static final String LIVING = "net/minecraft/world/entity/LivingEntity";
    private static final String STACK = "net/minecraft/world/item/ItemStack";
    private static final String USE_ANIM = "net/minecraft/world/item/UseAnim";

    @Override
    public void register(CompatContext context) {
        context.registerClassTransformer(Set.of(LIVING), new CompatClassTransformer() {
            @Override
            public boolean transform(String name, ClassNode cn, CompatTransformContext ctx) {
                return addUseAnimationCheck(cn, ctx) & dropHurtEvent(cn, ctx);
            }

            @Override
            public boolean requiresComputeFrames() {
                return false;
            }
        });
    }

    private static boolean dropHurtEvent(ClassNode cn, CompatTransformContext ctx) {
        String actuallyHurt = ctx.mapMethodToIntermediary(LIVING, "m_6475_",
                "(Lnet/minecraft/world/damagesource/DamageSource;F)V");
        for (MethodNode method : cn.methods) {
            if (!actuallyHurt.equals(method.name)) {
                continue;
            }
            for (AbstractInsnNode insn : method.instructions.toArray()) {
                if (insn instanceof MethodInsnNode call && "onLivingHurt".equals(call.name)) {
                    // [entity, source, amount] -> [amount]: the event never fires.
                    InsnList keepAmount = new InsnList();
                    keepAmount.add(new InsnNode(Opcodes.DUP_X2));
                    keepAmount.add(new InsnNode(Opcodes.POP));
                    keepAmount.add(new InsnNode(Opcodes.POP2));
                    method.instructions.insertBefore(call, keepAmount);
                    method.instructions.remove(call);
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean addUseAnimationCheck(ClassNode cn, CompatTransformContext ctx) {
        String living = ctx.mapClassToIntermediary(LIVING);
        String stack = ctx.mapClassToIntermediary(STACK);
        String anim = ctx.mapClassToIntermediary(USE_ANIM);
        String isBlocking = ctx.mapMethodToIntermediary(LIVING, "m_21254_", "()Z");
        String getUseItem = ctx.mapMethodToIntermediary(LIVING, "m_21211_", "()L" + STACK + ";");
        String getUseAnimation = ctx.mapMethodToIntermediary(STACK, "m_41780_", "()L" + USE_ANIM + ";");
        for (MethodNode method : cn.methods) {
            if (!isBlocking.equals(method.name) || !"()Z".equals(method.desc)) {
                continue;
            }
            for (AbstractInsnNode insn : method.instructions.toArray()) {
                if (insn instanceof MethodInsnNode call && "canPerformAction".equals(call.name)) {
                    InsnList extra = new InsnList();
                    extra.add(new VarInsnNode(Opcodes.ALOAD, 0));
                    extra.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, living, getUseItem, "()L" + stack + ";", false));
                    extra.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, stack, getUseAnimation, "()L" + anim + ";",
                            false));
                    extra.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, anim, "name", "()Ljava/lang/String;", false));
                    extra.add(new LdcInsnNode("BLOCK"));
                    extra.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/lang/String", "equals",
                            "(Ljava/lang/Object;)Z", false));
                    extra.add(new InsnNode(Opcodes.IOR));
                    method.instructions.insert(call, extra);
                    return true;
                }
            }
        }
        return false;
    }
}
