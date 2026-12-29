package io.github.lijiahua1024.rotcennoc.testmods.item2sc;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

public final class Item2SiteCountState {
    private Item2SiteCountState() {}

    public static final AtomicBoolean ACTIVE = new AtomicBoolean(false);
    public static final AtomicInteger HITS = new AtomicInteger(0);
}
