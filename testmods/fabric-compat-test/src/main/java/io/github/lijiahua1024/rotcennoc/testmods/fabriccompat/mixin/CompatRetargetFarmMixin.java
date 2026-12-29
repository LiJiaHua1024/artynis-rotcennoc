package io.github.lijiahua1024.rotcennoc.testmods.fabriccompat.mixin;

import io.github.lijiahua1024.rotcennoc.testmods.fabriccompat.CompatTestState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.FarmBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Scenario 1 (retarget_injection): injects at RandomSource#nextFloat()F inside FarmBlock#fallOn.
 * Forge replaces the trample predicate with ForgeHooks.onFarmlandTrample(...)Z; compat retargets
 * this @Inject directly onto ForgeHooks.onFarmlandTrample so BOTH Fabric injection and Forge
 * FarmlandTrampleEvent execute with zero vanilla fallback.
 */
@Mixin(FarmBlock.class)
public abstract class CompatRetargetFarmMixin {
    @Inject(
            method = "fallOn",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/util/RandomSource;nextFloat()F")
    )
    private void artynisCompatTest$onFarmlandFallOn(
            Level level, BlockState state, BlockPos pos, Entity entity, float fallDistance, CallbackInfo ci
    ) {
        if (CompatTestState.ACTIVE.get()) {
            CompatTestState.S1_RETARGET_HITS.incrementAndGet();
        }
    }
}
