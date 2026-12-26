package io.github.lijiahua1024.rotcennoc.testmod;

import net.minecraft.core.BlockPos;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Lightweight hook bridge so external scenario harnesses can observe Forge callbacks
 * inside this test mod without adding any non-Forge dependency to testmods.
 */
public final class TestHooks {
    @FunctionalInterface
    public interface CallbackSink {
        void accept(String name, Map<String, Object> fields);
    }

    private static volatile CallbackSink sink;

    public static volatile boolean onBlockStartBreakCancel = false;
    public static volatile Boolean canHarvestOverride = null;
    public static volatile boolean onDestroyedByPlayerReturnsFalse = false;
    public static volatile boolean capItemDamageable = false;
    public static volatile int defaultItemCapValue = 11;
    public static volatile boolean shareTagItemDamageable = true;
    private static final Map<BlockPos, Boolean> explodeDropOverrides = new HashMap<>();

    private TestHooks() {
    }

    public static void setSink(CallbackSink callbackSink) {
        sink = callbackSink;
    }

    public static void reset() {
        sink = null;
        onBlockStartBreakCancel = false;
        canHarvestOverride = null;
        onDestroyedByPlayerReturnsFalse = false;
        capItemDamageable = false;
        defaultItemCapValue = 11;
        shareTagItemDamageable = true;
        explodeDropOverrides.clear();
    }

    public static void setExplodeDropOverride(BlockPos pos, boolean canDrop) {
        explodeDropOverrides.put(pos.immutable(), canDrop);
    }

    public static boolean canDropFromExplosion(BlockPos pos) {
        return explodeDropOverrides.getOrDefault(pos, true);
    }

    public static void emit(String name, Object... kvPairs) {
        CallbackSink active = sink;
        if (active == null) {
            return;
        }
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kvPairs.length; i += 2) {
            map.put(String.valueOf(kvPairs[i]), kvPairs[i + 1]);
        }
        active.accept(name, map);
    }
}
