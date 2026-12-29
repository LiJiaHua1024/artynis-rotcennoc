package io.github.lijiahua1024.rotcennoc.kernel.api.compat;

import java.util.Set;

/**
 * Registration context supplied to {@link CompatAdapter#register(CompatContext)}.
 * Forms the sole public boundary between {@code compat/} adapters and {@code kernel/} (D15, D30).
 */
public interface CompatContext {
    String adapterId();

    String adapterVersion();

    String environment();

    CompatModView mods();

    /** Request keeping a specific vanilla method (Intermediary or Mojang/SRG) unpatched by Forge. */
    void keepMethodVanilla(String targetClass, String methodSig, String reason);

    /** Request keeping a Forge changed-descriptor field and all coupled methods in vanilla form. */
    void keepFieldVanilla(String targetClass, String fieldName, String reason);

    /** Register a conditional Mixin config JSON bundled inside this adapter directory or jar. */
    void registerMixinConfig(String configPath);

    /** Register a targeted ASM ClassNode transformer for specific class name(s) (dot or slash). */
    void registerClassTransformer(Set<String> targetClasses, CompatClassTransformer transformer);

    /** Register a named runtime hook implementation in {@link CompatHooks}. */
    <T> void registerHook(String hookId, Class<T> hookType, T implementation);

    /** Translates a Mojang class name (dot or slash) to Intermediary; returns Intermediary names unchanged. */
    String mapClassToIntermediary(String mojOrInterClass);

    /** Translates a Mojang owner + SRG field name to Intermediary; returns Intermediary names unchanged. */
    String mapFieldToIntermediary(String mojOrInterOwner, String srgOrInterField);

    /** Translates a Mojang owner + SRG method name + descriptor to Intermediary; returns Intermediary names unchanged. */
    String mapMethodToIntermediary(String mojOrInterOwner, String srgOrInterMethod, String mojOrInterDesc);

    /** Translates a JVM method descriptor containing Mojang class names to Intermediary. */
    String mapMethodDescToIntermediary(String mojOrInterDesc);
}
