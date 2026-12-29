package io.github.lijiahua1024.rotcennoc.testmods.reach.client;

import java.util.concurrent.atomic.AtomicInteger;

/** Shared probe counters for the sound conflict group. */
public final class SoundProbeState {
    public static final AtomicInteger STREAM_REDIRECT_INVOKED = new AtomicInteger(0);

    private SoundProbeState() {
    }
}
