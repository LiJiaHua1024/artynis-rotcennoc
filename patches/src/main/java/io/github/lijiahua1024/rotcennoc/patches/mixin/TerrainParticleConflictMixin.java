package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.TerrainParticle;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ClientRenderBridge;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Handwritten patch for TerrainParticle.<init>: keeps the vanilla Blocks.GRASS_BLOCK check
 * as the fabric-api slice anchor and substitutes Forge's IClientBlockExtensions tint hook.
 */
@Mixin(TerrainParticle.class)
public abstract class TerrainParticleConflictMixin {
    @ModifyExpressionValue(
            method = "<init>(Lnet/minecraft/client/multiplayer/ClientLevel;DDDDDDLnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/core/BlockPos;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/level/block/state/BlockState;is(Lnet/minecraft/world/level/block/Block;)Z"
            )
    )
    private boolean artynis$useClientExtensionsTint(
            boolean original,
            @Local(argsOnly = true) ClientLevel level,
            @Local(argsOnly = true) BlockState state,
            @Local(argsOnly = true) BlockPos pos) {
        if (!KernelConfig.isEnabled()) {
            return original;
        }
        return !ClientRenderBridge.areBreakingParticlesTinted(state, level, pos);
    }
}
