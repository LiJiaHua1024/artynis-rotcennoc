package io.github.lijiahua1024.rotcennoc.testmods.item2ds;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

public final class Item2DeadStoreState {
    private Item2DeadStoreState() {}

    public static final AtomicBoolean ACTIVE = new AtomicBoolean(false);
    public static final AtomicInteger HITS = new AtomicInteger(0);
}
