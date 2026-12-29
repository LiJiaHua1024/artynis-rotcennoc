package io.github.lijiahua1024.rotcennoc.errcases;

import net.minecraftforge.fml.common.Mod;

/**
 * Pure Forge test mod (D15) for Task 18 Item 3:
 * Declares a Mixin targeting an active D8 conflict method on LivingEntity so Sponge Mixin throws
 * InjectionError during LivingEntity transformation. Before the fix, VanillaFallbackManager's
 * REACTIVE fallback triggers on this Forge mod Mixin and escalates to reverting the entire
 * LivingEntity class to vanilla (stripping Forge-added methods/patches).
 */
@Mod("artynis_forge_reactive_repro")
public final class ForgeReactiveReproMod {
    public ForgeReactiveReproMod() {}
}
