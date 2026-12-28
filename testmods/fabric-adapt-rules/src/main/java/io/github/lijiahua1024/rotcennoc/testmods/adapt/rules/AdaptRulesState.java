package io.github.lijiahua1024.rotcennoc.testmods.adapt.rules;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/** Shared static state recorded by the R1-R6 test Mixins during server execution. */
public final class AdaptRulesState {
    private AdaptRulesState() {}

    public static final AtomicBoolean ACTIVE = new AtomicBoolean(false);

    public static final AtomicInteger R1_HITS = new AtomicInteger(0);
    public static final AtomicInteger R2_HITS = new AtomicInteger(0);
    public static volatile float r2LastAmount = 0.0F;
    public static final AtomicInteger R3_HITS = new AtomicInteger(0);
    public static volatile boolean r3SawCobblestone = false;
    public static final AtomicInteger R4_HITS = new AtomicInteger(0);
    public static volatile double r4CapturedVec31Len = -1.0D;
    public static volatile double r4CapturedVec3X = Double.NaN;
    public static final AtomicInteger R5_HITS = new AtomicInteger(0);
    public static final AtomicInteger R6_HITS = new AtomicInteger(0);
}
