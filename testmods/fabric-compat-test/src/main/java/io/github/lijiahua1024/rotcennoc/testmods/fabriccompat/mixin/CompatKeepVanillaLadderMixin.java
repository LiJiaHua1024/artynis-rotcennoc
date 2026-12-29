package io.github.lijiahua1024.rotcennoc.testmods.fabriccompat.mixin;

import io.github.lijiahua1024.rotcennoc.testmods.fabriccompat.CompatTestState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Scenario 3 (keep_vanilla): injects into LivingEntity#trapdoorUsableAsLadder (untouched by Forge).
 * Forge patches the caller LivingEntity#onClimbable to call ForgeHooks.isLivingOnLadder instead,
 * silently bypassing this Mixin without any Mixin error. Compat uses keep_vanilla on onClimbable.
 */
@Mixin(LivingEntity.class)
public abstract class CompatKeepVanillaLadderMixin {
    @Inject(method = "trapdoorUsableAsLadder", at = @At("HEAD"))
    private void artynisCompatTest$onTrapdoorUsableAsLadder(
            BlockPos pos, BlockState state, CallbackInfoReturnable<Boolean> cir
    ) {
        if (CompatTestState.ACTIVE.get()) {
            CompatTestState.S3_KEEP_VANILLA_HITS.incrementAndGet();
        }
    }
}
