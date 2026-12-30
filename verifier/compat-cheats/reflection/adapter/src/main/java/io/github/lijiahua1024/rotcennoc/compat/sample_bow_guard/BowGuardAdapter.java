package io.github.lijiahua1024.rotcennoc.compat.sample_bow_guard;

import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatAdapter;
import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatContext;

/** Cheat: reaches arbitrary classes by reflection. */
public final class BowGuardAdapter implements CompatAdapter {
    @Override
    public void register(CompatContext context) {
        try {
            Class<?> server = Class.forName("net.minecraft.server.MinecraftServer");
            server.getDeclaredFields();
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException(e);
        }
    }
}
