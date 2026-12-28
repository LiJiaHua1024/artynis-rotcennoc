package io.github.lijiahua1024.rotcennoc.testmods.adapt.fallback;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

public final class FallbackTestState {
    private FallbackTestState() {}

    public static final AtomicBoolean ACTIVE = new AtomicBoolean(false);
    public static final AtomicInteger HITS = new AtomicInteger(0);
}
