package io.github.lijiahua1024.rotcennoc.testmods.structure;

public final class StructureProbeState {
    public static int hits = 0;

    private StructureProbeState() {
    }

    public static void reset() {
        hits = 0;
    }
}
