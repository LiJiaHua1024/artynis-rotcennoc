package io.github.lijiahua1024.rotcennoc.kernel.api.compat;

/**
 * Public SPI entrypoint for code-based per-mod compatibility adapters (D15, D30).
 * Implementations are declared under {@code "entrypoints"} in {@code META-INF/artynis-compat.json}
 * and are loaded and invoked ONLY when all declared target mod IDs and version ranges match.
 */
public interface CompatAdapter {
    /**
     * Called during pre-Mixin setup (after PatchEngine, before Sponge Mixin prepares target
     * classes) so the adapter can register targeted ASM class transformers, vanilla-method
     * retention requests, conditional Mixin configs, and runtime hooks.
     */
    void register(CompatContext context);

    /**
     * Optional lifecycle hook invoked during Fabric PreLaunch after conditional compat Mixin
     * configs and external Forge mods have been registered.
     */
    default void onPreLaunch(CompatContext context) {}
}
