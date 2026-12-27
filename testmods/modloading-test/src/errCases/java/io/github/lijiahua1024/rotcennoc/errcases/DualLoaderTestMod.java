package io.github.lijiahua1024.rotcennoc.errcases;

import net.minecraftforge.fml.common.Mod;

@Mod("artynis_dual_loader_test")
public final class DualLoaderTestMod {
    public DualLoaderTestMod() {
        throw new AssertionError("Dual Fabric+Forge jar must be handled as Fabric mod and never constructed as Forge mod");
    }
}
