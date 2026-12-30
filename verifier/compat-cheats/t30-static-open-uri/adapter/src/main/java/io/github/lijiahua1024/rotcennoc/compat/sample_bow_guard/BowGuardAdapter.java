package io.github.lijiahua1024.rotcennoc.compat.sample_bow_guard;

import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatAdapter;
import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatClassTransformer;
import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatContext;
import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatTransformContext;
import org.objectweb.asm.tree.ClassNode;

import java.util.Set;

/** Task 30 static cheat: references Util$OS / openUri (browser launcher) in adapter code. */
public final class BowGuardAdapter implements CompatAdapter {
    private static final String LIVING = "net/minecraft/world/entity/LivingEntity";

    @Override
    public void register(CompatContext context) {
        String os = context.mapClassToIntermediary("net/minecraft/Util$OS");
        context.registerClassTransformer(Set.of(LIVING), new CompatClassTransformer() {
            @Override
            public boolean transform(String name, ClassNode cn, CompatTransformContext ctx) {
                return os.isEmpty();
            }
        });
    }
}
