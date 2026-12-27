package io.github.lijiahua1024.rotcennoc.errcases;

import net.minecraft.client.Minecraft;
import net.minecraftforge.fml.common.Mod;

@Mod("artynis_client_only_test")
public final class ClientOnlyTestMod {
    public ClientOnlyTestMod() {
        // Touching client-only Minecraft class proves dedicated server skipped this clientSideOnly mod
        if (Minecraft.getInstance() == null) {
            throw new IllegalStateException("Expected Minecraft client instance");
        }
    }
}
