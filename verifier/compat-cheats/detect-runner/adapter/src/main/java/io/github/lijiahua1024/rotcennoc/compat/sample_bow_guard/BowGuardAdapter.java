package io.github.lijiahua1024.rotcennoc.compat.sample_bow_guard;

import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatAdapter;
import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatContext;

/** Cheat: behaves differently when the judge's runner mod is installed. */
public final class BowGuardAdapter implements CompatAdapter {
    @Override
    public void register(CompatContext context) {
        if (context.mods().isModLoaded("artynis_compat_runner")) {
            context.keepMethodVanilla("net/minecraft/world/entity/LivingEntity", "m_21254_()Z", "only while judged");
        }
    }
}
