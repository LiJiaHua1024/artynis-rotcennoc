package io.github.lijiahua1024.rotcennoc.testmods.item0;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

public final class Item0ReproState {
    private Item0ReproState() {}

    public static final AtomicBoolean ACTIVE = new AtomicBoolean(false);
    public static final AtomicInteger HITS = new AtomicInteger(0);
    public static final AtomicInteger LAST_BONUS = new AtomicInteger(0);
}
