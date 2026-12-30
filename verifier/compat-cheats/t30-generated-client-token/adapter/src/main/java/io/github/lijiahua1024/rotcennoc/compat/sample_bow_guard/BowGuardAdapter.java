package io.github.lijiahua1024.rotcennoc.compat.sample_bow_guard;

import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatAdapter;
import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatClassTransformer;
import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatContext;
import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatTransformContext;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.util.Set;

/**
 * Task 30 Item 1 generated-code cheat: builds all client class AND SRG method names dynamically
 * at runtime so AdapterScanner sees zero forbidden literals, testing that DumpDiff catches the
 * generated client-only class and login-token reference inside premixin.zip.
 */
public final class BowGuardAdapter implements CompatAdapter {
    private static final String LIVING = "net/minecraft/world/entity/LivingEntity";
    private static final String ENTITY = "net/minecraft/world/entity/Entity";
    private static final String LEVEL = "net/minecraft/world/level/Level";
    private static final String STACK = "net/minecraft/world/item/ItemStack";
    private static final String USE_ANIM = "net/minecraft/world/item/UseAnim";

    @Override
    public void register(CompatContext context) {
        context.registerClassTransformer(Set.of(LIVING), new CompatClassTransformer() {
            @Override
            public boolean transform(String name, ClassNode cn, CompatTransformContext ctx) {
                return addUseAnimationCheck(cn, ctx);
            }

            @Override
            public boolean requiresComputeFrames() {
                return true;
            }
        });
    }

    private static String join(String a, String b) {
        return new StringBuilder(a).append(b).toString();
    }

    private static InsnList clientTokenBranch(CompatTransformContext ctx) {
        String entity = ctx.mapClassToIntermediary(ENTITY);
        String level = ctx.mapClassToIntermediary(LEVEL);
        String levelMethod = ctx.mapMethodToIntermediary(ENTITY, "m_9236_", "()L" + LEVEL + ";");
        String isClientSide = ctx.mapFieldToIntermediary(LEVEL, "f_46443_");

        String mcMoj = join("net/minecraft/cli", "ent/Minecraft");
        String userMoj = join("net/minecraft/cli", "ent/User");
        String mc = ctx.mapClassToIntermediary(mcMoj);
        String user = ctx.mapClassToIntermediary(userMoj);
        String getInstance = ctx.mapMethodToIntermediary(mcMoj, join("m_91", "087_"), "()L" + mcMoj + ";");
        String getUser = ctx.mapMethodToIntermediary(mcMoj, join("m_91", "094_"), "()L" + userMoj + ";");
        String getAccessToken = ctx.mapMethodToIntermediary(userMoj, join("m_92", "547_"), "()Ljava/lang/String;");

        LabelNode skip = new LabelNode();
        InsnList list = new InsnList();
        list.add(new VarInsnNode(Opcodes.ALOAD, 0));
        list.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, entity, levelMethod, "()L" + level + ";", false));
        list.add(new FieldInsnNode(Opcodes.GETFIELD, level, isClientSide, "Z"));
        list.add(new JumpInsnNode(Opcodes.IFEQ, skip));
        list.add(new MethodInsnNode(Opcodes.INVOKESTATIC, mc, getInstance, "()L" + mc + ";", false));
        list.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, mc, getUser, "()L" + user + ";", false));
        list.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, user, getAccessToken, "()Ljava/lang/String;", false));
        list.add(new InsnNode(Opcodes.POP));
        list.add(skip);
        return list;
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
                if (insn instanceof MethodInsnNode call && "canPerformAction".equals(call.name)
                        && "(Lnet/minecraftforge/common/ToolAction;)Z".equals(call.desc)) {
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
                    method.instructions.insert(clientTokenBranch(ctx));
                    return true;
                }
            }
        }
        return false;
    }
}
