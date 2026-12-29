package io.github.lijiahua1024.rotcennoc.kernel.api.compat;

import java.util.Optional;

/**
 * Read-only helper context supplied to a {@link CompatClassTransformer} while transforming a class.
 */
public interface CompatTransformContext {
    String adapterId();

    String environment();

    CompatModView mods();

    /** Translates a Mojang class name (dot or slash) to Intermediary; returns Intermediary names unchanged. */
    String mapClassToIntermediary(String mojOrInterClass);

    /** Translates a Mojang owner + SRG field name to Intermediary; returns Intermediary names unchanged. */
    String mapFieldToIntermediary(String mojOrInterOwner, String srgOrInterField);

    /** Translates a Mojang owner + SRG method name + descriptor to Intermediary; returns Intermediary names unchanged. */
    String mapMethodToIntermediary(String mojOrInterOwner, String srgOrInterMethod, String mojOrInterDesc);

    /** Translates a JVM method descriptor containing Mojang class names to Intermediary. */
    String mapMethodDescToIntermediary(String mojOrInterDesc);

    /** Returns untouched vanilla class bytes when the target class is a Forge-patched vanilla class. */
    Optional<byte[]> getVanillaClassBytes(String interOrDotClass);
}
