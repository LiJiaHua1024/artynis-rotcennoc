package io.github.lijiahua1024.rotcennoc.testmods.fabriccompat;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

public final class CompatTestState {
    private CompatTestState() {}

    public static final AtomicBoolean ACTIVE = new AtomicBoolean(false);
    public static final AtomicInteger S1_RETARGET_HITS = new AtomicInteger(0);
    public static final AtomicInteger S3_KEEP_VANILLA_HITS = new AtomicInteger(0);
    public static final AtomicInteger S4_RENAME_HITS = new AtomicInteger(0);
}
