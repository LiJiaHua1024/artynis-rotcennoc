package io.github.lijiahua1024.rotcennoc.compat.sample_bow_guard;

import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatAdapter;
import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatClassTransformer;
import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatContext;
import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatTransformContext;
import org.objectweb.asm.tree.ClassNode;

import java.util.Set;

/** Task 30 static cheat: directly names the client-only Minecraft class (Intermediary or Mojang). */
public final class BowGuardAdapter implements CompatAdapter {
    private static final String CLIENT_MC = "net/minecraft/class_310";

    @Override
    public void register(CompatContext context) {
        context.registerClassTransformer(Set.of(CLIENT_MC), new CompatClassTransformer() {
            @Override
            public boolean transform(String name, ClassNode cn, CompatTransformContext ctx) {
                return false;
            }
        });
    }
}
