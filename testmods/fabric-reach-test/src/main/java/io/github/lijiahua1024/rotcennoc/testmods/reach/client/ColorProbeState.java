package io.github.lijiahua1024.rotcennoc.testmods.reach.client;

import net.minecraft.client.color.item.ItemColors;

/** Shared probe state for the colors conflict group. */
public final class ColorProbeState {
    public static volatile ItemColors lastCreatedItemColors;

    private ColorProbeState() {
    }
}
