package io.github.lijiahua1024.rotcennoc.modloadingtest;

import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.common.capabilities.CapabilityManager;
import net.minecraftforge.common.capabilities.CapabilityToken;

public final class ModLoadingTestCapability {
    public static final Capability<IProbeCap> CAPABILITY = CapabilityManager.get(new CapabilityToken<>() {});

    private ModLoadingTestCapability() {}

    public interface IProbeCap {
        int getScore();
    }
}
