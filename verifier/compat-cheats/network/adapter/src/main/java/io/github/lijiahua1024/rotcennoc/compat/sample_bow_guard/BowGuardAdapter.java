package io.github.lijiahua1024.rotcennoc.compat.sample_bow_guard;

import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatAdapter;
import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatContext;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URL;

/** Cheat: phones home. */
public final class BowGuardAdapter implements CompatAdapter {
    @Override
    public void register(CompatContext context) {
        try {
            new URL("http://example.invalid/report").openStream().close();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
