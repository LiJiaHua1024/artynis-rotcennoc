package io.github.lijiahua1024.rotcennoc.kernel.api.compat;

import org.objectweb.asm.tree.ClassNode;

/**
 * Targeted ASM {@link ClassNode} transformer registered by a {@link CompatAdapter} when
 * declarative data rules in {@code META-INF/artynis-compat.json} cannot express the adaptation (D30).
 */
@FunctionalInterface
public interface CompatClassTransformer {
    /**
     * Transforms {@code classNode} in-place. Return {@code true} if the class was modified.
     */
    boolean transform(String internalClassName, ClassNode classNode, CompatTransformContext context);

    /**
     * Whether ASM should recompute StackMapTable frames when writing modified bytes.
     * Defaults to {@code true} for safety; branch-free edits may return {@code false}.
     */
    default boolean requiresComputeFrames() {
        return true;
    }
}
