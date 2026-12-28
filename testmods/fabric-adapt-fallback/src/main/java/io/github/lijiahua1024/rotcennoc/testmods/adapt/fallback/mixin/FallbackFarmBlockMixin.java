package io.github.lijiahua1024.rotcennoc.testmods.adapt.fallback.mixin;

import io.github.lijiahua1024.rotcennoc.testmods.adapt.fallback.FallbackTestState;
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
 * Unadaptable by Rules R1-R6 (Criterion 3):
 * Forge replaces the entire vanilla trample condition (including RandomSource#nextFloat()F) in
 * FarmBlock#fallOn with ForgeHooks.onFarmlandTrample(...)Z. No float-returning expression exists
 * in the Forge diff hunk, so R1-R6 must decline and Layer A fallback must revert ONLY FarmBlock#fallOn
 * while logging method, mod, mixin, reason, and missing ForgeHooks#onFarmlandTrample.
 */
@Mixin(FarmBlock.class)
public abstract class FallbackFarmBlockMixin {
    @Inject(
            method = "fallOn",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/util/RandomSource;nextFloat()F")
    )
    private void artynisTest$onFarmlandFallOn(
            Level level, BlockState state, BlockPos pos, Entity entity, float fallDistance, CallbackInfo ci
    ) {
        if (FallbackTestState.ACTIVE.get()) {
            FallbackTestState.HITS.incrementAndGet();
        }
    }
}
