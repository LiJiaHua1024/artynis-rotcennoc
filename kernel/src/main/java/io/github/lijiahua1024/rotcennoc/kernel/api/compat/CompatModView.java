package io.github.lijiahua1024.rotcennoc.kernel.api.compat;

import java.util.Optional;

/**
 * Read-only view of installed Fabric and Forge mods exposed to active {@link CompatAdapter}s.
 */
public interface CompatModView {
    boolean isModLoaded(String modId);

    boolean isFabricModLoaded(String modId);

    boolean isForgeModLoaded(String modId);

    Optional<String> getModVersion(String modId);

    default Optional<String> getFabricModVersion(String modId) {
        return isFabricModLoaded(modId) ? getModVersion(modId) : Optional.empty();
    }

    default Optional<String> getForgeModVersion(String modId) {
        return isForgeModLoaded(modId) ? getModVersion(modId) : Optional.empty();
    }
}
