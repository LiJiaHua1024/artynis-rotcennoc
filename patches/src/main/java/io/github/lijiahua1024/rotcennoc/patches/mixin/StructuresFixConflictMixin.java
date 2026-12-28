package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.Dynamic;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ForgeRuntimeBridge;
import net.minecraft.util.datafix.fixes.StructuresBecomeConfiguredFix;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Locale;

/**
 * Group 4 (StructuresBecomeConfiguredFix#m_207723_ / findUpdatedStructureType) conflict patch
 * (priority 900, before Fabric's priority-1000 {@code StructuresToConfiguredStructuresFixMixin}):
 * Applies Forge's {@code ForgeHooks.getStructureConversion} (P67a) and
 * {@code ForgeHooks.checkStructureNamespace} (P67b), then leaves unnamespaced unknown structure
 * IDs uncanceled so Fabric's mixin passes them through bare (D31 Fabric priority; drops Forge's
 * {@code "unknown."} prefix P67c).
 */
@Mixin(value = StructuresBecomeConfiguredFix.class, priority = 900)
public abstract class StructuresFixConflictMixin {
    @Inject(
            method = "findUpdatedStructureType(Lcom/mojang/datafixers/util/Pair;Lcom/mojang/serialization/Dynamic;)Lcom/mojang/serialization/Dynamic;",
            at = @At(
                    value = "INVOKE",
                    target = "Ljava/lang/IllegalStateException;<init>(Ljava/lang/String;)V"
            ),
            cancellable = true
    )
    private void artynis$applyForgeStructureConversion(
            Pair<Dynamic<?>, Dynamic<?>> pair,
            Dynamic<?> chunk,
            CallbackInfoReturnable<Dynamic<?>> cir) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        String s = pair.getFirst().asString("UNKNOWN").toLowerCase(Locale.ROOT);
        Dynamic<?> resolved = ForgeRuntimeBridge.resolveForgeStructureConversion(
                (StructuresBecomeConfiguredFix) (Object) this, s, pair.getSecond(), chunk);
        if (resolved != null) {
            cir.setReturnValue(resolved);
            return;
        }
        if (ForgeRuntimeBridge.checkStructureNamespace(s)) {
            cir.setReturnValue(pair.getSecond().createString(s));
        }
    }
}
