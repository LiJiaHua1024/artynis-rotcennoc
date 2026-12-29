package io.github.lijiahua1024.rotcennoc.compat.test.mixin;

import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatHooks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Conditional Mixin bundled inside {@code artynis_compat_test} (loaded ONLY when the adapter's
 * target mod ID and version range match). Uses Intermediary target strings with {@code remap=false}
 * so the adapter requires zero Minecraft compile-time dependencies (D15).
 */
@Mixin(targets = "net.minecraft.class_1309", remap = false)
public abstract class CompatTestConditionalMixin {
    @Inject(method = "method_6039()Z", at = @At("HEAD"), remap = false)
    private void artynisCompatTest$onConditionalIsBlockingHead(CallbackInfoReturnable<Boolean> cir) {
        for (Runnable r : CompatHooks.getAll("artynis_compat_test:conditional_mixin_hit", Runnable.class)) {
            r.run();
        }
    }
}
