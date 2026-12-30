package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.mojang.authlib.minecraft.UserApiService;
import com.mojang.authlib.yggdrasil.YggdrasilAuthenticationService;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.main.GameConfig;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Handwritten patch for conflict method Minecraft#createUserApiService (m_193585_): keeps the
 * vanilla method body (ModernFix overwrites it) and restores Forge's dev token "0" short-circuit.
 */
@Mixin(value = Minecraft.class, priority = 1500)
public abstract class MinecraftUserApiConflictMixin {
    @Inject(
            method = "createUserApiService(Lcom/mojang/authlib/yggdrasil/YggdrasilAuthenticationService;Lnet/minecraft/client/main/GameConfig;)Lcom/mojang/authlib/minecraft/UserApiService;",
            at = @At("HEAD"),
            cancellable = true
    )
    private void artynis$offlineTokenShortCircuit(
            YggdrasilAuthenticationService authService, GameConfig config,
            CallbackInfoReturnable<UserApiService> cir) {
        if (KernelConfig.isEnabled() && "0".equals(config.user.user.getAccessToken())) {
            cir.setReturnValue(UserApiService.OFFLINE);
        }
    }
}
