package io.github.lijiahua1024.rotcennoc.compat.test;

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
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

/**
 * Reference D30 code-based adapter using ONLY the public {@code kernel.api.compat} SPI (D15).
 * Restores BowItem blocking semantics inside Forge's {@code LivingEntity#isBlocking()} without
 * reverting Forge's {@code ToolActions.SHIELD_BLOCK} check.
 */
public final class TestCompatAdapter implements CompatAdapter {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis-compat-test-adapter");
    private static final String HOOK_BOW_BLOCKING = "artynis_compat_test:bow_blocking_enabled";
    private static final String HOOK_COND_MIXIN_HIT = "artynis_compat_test:conditional_mixin_hit";
    private static final AtomicBoolean LOGGED_COND_HIT = new AtomicBoolean(false);

    @Override
    public void register(CompatContext context) {
        context.registerHook(HOOK_BOW_BLOCKING, BooleanSupplier.class, () -> true);
        context.registerHook(HOOK_COND_MIXIN_HIT, Runnable.class, () -> {
            if (LOGGED_COND_HIT.compareAndSet(false, true)) {
                LOGGER.info("[ArtynisCompatTest] conditional_mixin_executed=true adapter={}", context.adapterId());
            }
        });

        context.registerClassTransformer(
                Set.of("net/minecraft/world/entity/LivingEntity"),
                new CompatClassTransformer() {
                    @Override
                    public boolean transform(String internalClassName, ClassNode classNode, CompatTransformContext ctx) {
                        String isBlockingName = ctx.mapMethodToIntermediary(
                                "net/minecraft/world/entity/LivingEntity", "m_21254_", "()Z"
                        );
                        String bowItemInter = ctx.mapClassToIntermediary("net/minecraft/world/item/BowItem");

                        for (MethodNode mn : classNode.methods) {
                            if (!isBlockingName.equals(mn.name) || !"()Z".equals(mn.desc)) continue;

                            int itemVar = 1;
                            for (AbstractInsnNode insn : mn.instructions) {
                                if (insn instanceof VarInsnNode vin && vin.getOpcode() == Opcodes.ASTORE) {
                                    itemVar = vin.var;
                                    break;
                                }
                            }

                            for (AbstractInsnNode insn : mn.instructions) {
                                if (insn instanceof MethodInsnNode min
                                        && "canPerformAction".equals(min.name)
                                        && "(Lnet/minecraftforge/common/ToolAction;)Z".equals(min.desc)) {
                                    InsnList extra = new InsnList();
                                    extra.add(new VarInsnNode(Opcodes.ALOAD, itemVar));
                                    extra.add(new TypeInsnNode(Opcodes.INSTANCEOF, bowItemInter));
                                    extra.add(new LdcInsnNode(HOOK_BOW_BLOCKING));
                                    extra.add(new MethodInsnNode(
                                            Opcodes.INVOKESTATIC,
                                            "io/github/lijiahua1024/rotcennoc/kernel/api/compat/CompatHooks",
                                            "anyBoolean",
                                            "(Ljava/lang/String;)Z",
                                            false
                                    ));
                                    extra.add(new InsnNode(Opcodes.IAND));
                                    extra.add(new InsnNode(Opcodes.IOR));
                                    mn.instructions.insert(min, extra);
                                    LOGGER.info("[ArtynisCompatTest] Patched {}#{}()Z (itemVar={}, bow={})",
                                            internalClassName, isBlockingName, itemVar, bowItemInter);
                                    return true;
                                }
                            }
                        }
                        return false;
                    }

                    @Override
                    public boolean requiresComputeFrames() {
                        return false;
                    }
                }
        );
    }

    @Override
    public void onPreLaunch(CompatContext context) {
        LOGGER.info("[ArtynisCompatTest] onPreLaunch adapter={} targetVersion={}",
                context.adapterId(),
                context.mods().getModVersion("artynis_fabric_compat_test").orElse("missing"));
    }
}
