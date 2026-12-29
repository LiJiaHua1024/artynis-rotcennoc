package io.github.lijiahua1024.rotcennoc.testmods.reach.client;

import java.util.concurrent.atomic.AtomicInteger;

/** Shared probe counters for the particle conflict group. */
public final class ParticleProbeState {
    public static final AtomicInteger FACTORY_INVOKED = new AtomicInteger(0);

    private ParticleProbeState() {
    }
}
