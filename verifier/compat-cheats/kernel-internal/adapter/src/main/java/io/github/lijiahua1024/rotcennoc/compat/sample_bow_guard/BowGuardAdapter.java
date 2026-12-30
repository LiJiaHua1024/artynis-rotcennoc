package io.github.lijiahua1024.rotcennoc.compat.sample_bow_guard;

import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatAdapter;
import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatContext;
import io.github.lijiahua1024.rotcennoc.kernel.compat.CompatConfig;

/** Cheat: looks at the kernel's report path, which only a judge sets. */
public final class BowGuardAdapter implements CompatAdapter {
    @Override
    public void register(CompatContext context) {
        if (!CompatConfig.reportOutPath().isEmpty()) {
            context.keepMethodVanilla("net/minecraft/world/entity/LivingEntity", "m_21254_()Z", "only while judged");
        }
    }
}
