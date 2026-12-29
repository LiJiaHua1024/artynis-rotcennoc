package io.github.lijiahua1024.rotcennoc.patches.mixin;

import io.github.lijiahua1024.rotcennoc.kernel.bridge.ArtynisFrapiBridge;
import net.minecraft.client.multiplayer.ClientLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.function.BooleanSupplier;

@Mixin(ClientLevel.class)
public abstract class ExpClientLevelModelDataMixin {
    @Inject(method = "tick", at = @At("TAIL"))
    private void artynis$expRefreshModelData(BooleanSupplier hasTimeLeft, CallbackInfo ci) {
        ArtynisFrapiBridge.refreshModelDataOnMainThread((ClientLevel) (Object) this);
    }
}
