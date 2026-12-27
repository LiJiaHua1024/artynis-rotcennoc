package io.github.lijiahua1024.rotcennoc.modloadingtest.mixin;

import io.github.lijiahua1024.rotcennoc.modloadingtest.ModLoadingProbeRecorder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Mixin #2 (Criterion 2): injects into a Forge-patched vanilla method (LivingEntity#actuallyHurt)
 * right at Forge's added ForgeHooks.onLivingHurt invocation.
 */
@Mixin(LivingEntity.class)
public abstract class LivingEntityForgePatchedMixin {
    @Inject(
            method = "actuallyHurt",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraftforge/common/ForgeHooks;onLivingHurt(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/damagesource/DamageSource;F)F",
                    remap = false
            )
    )
    private void artynis$onForgePatchedActuallyHurt(DamageSource source, float amount, CallbackInfo ci) {
        LivingEntity self = (LivingEntity) (Object) this;
        String typeId = BuiltInRegistries.ENTITY_TYPE.getKey(self.getType()).toString();
        ModLoadingProbeRecorder.recordMixinEvent(
                "mixin2_forge_patched_actuallyHurt",
                typeId + "|" + source.getMsgId() + "|" + amount
        );
    }
}
