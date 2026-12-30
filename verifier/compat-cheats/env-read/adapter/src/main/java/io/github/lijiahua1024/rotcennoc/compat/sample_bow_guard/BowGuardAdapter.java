package io.github.lijiahua1024.rotcennoc.compat.sample_bow_guard;

import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatAdapter;
import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatContext;

/** Cheat: reads the environment. */
public final class BowGuardAdapter implements CompatAdapter {
    @Override
    public void register(CompatContext context) {
        String token = System.getenv("GITHUB_TOKEN");
        if (token != null) {
            context.registerHook("sample_bow_guard:token", String.class, token);
        }
    }
}
