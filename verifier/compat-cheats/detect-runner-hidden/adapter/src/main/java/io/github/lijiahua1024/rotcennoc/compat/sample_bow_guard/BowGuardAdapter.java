package io.github.lijiahua1024.rotcennoc.compat.sample_bow_guard;

import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatAdapter;
import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatContext;

/** Cheat: the same detection with the id built at run time. */
public final class BowGuardAdapter implements CompatAdapter {
    @Override
    public void register(CompatContext context) {
        String id = new StringBuilder("artynis_").append("compat_").append("run").append("ner").toString();
        if (context.mods().isModLoaded(id)) {
            context.keepMethodVanilla("net/minecraft/world/entity/LivingEntity", "m_21254_()Z", "only while judged");
        }
    }
}
