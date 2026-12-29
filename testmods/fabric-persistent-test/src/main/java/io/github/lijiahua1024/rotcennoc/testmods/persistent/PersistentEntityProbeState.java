package io.github.lijiahua1024.rotcennoc.testmods.persistent;

/** Flags set by the probe mixin when the vanilla addEntity anchors execute. */
public final class PersistentEntityProbeState {
    public static boolean seenSetLevelCallback = false;
    public static boolean seenAsLong = false;

    private PersistentEntityProbeState() {
    }
}
