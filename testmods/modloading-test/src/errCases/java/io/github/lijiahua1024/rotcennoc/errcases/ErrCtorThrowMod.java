package io.github.lijiahua1024.rotcennoc.errcases;

import net.minecraftforge.fml.common.Mod;

@Mod("artynis_err_ctor")
public final class ErrCtorThrowMod {
    public ErrCtorThrowMod() {
        throw new IllegalStateException("artynis_expected_ctor_boom");
    }
}
