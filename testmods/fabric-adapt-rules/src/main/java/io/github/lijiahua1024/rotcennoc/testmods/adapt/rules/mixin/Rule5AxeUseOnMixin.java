package io.github.lijiahua1024.rotcennoc.testmods.adapt.rules.mixin;

import io.github.lijiahua1024.rotcennoc.testmods.adapt.rules.AdaptRulesState;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.AxeItem;
import net.minecraft.world.item.context.UseOnContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Slice;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Triggers Rule 5 (R5_SLICE_BOUNDARY_RETARGET):
 * Forge replaces AxeItem#getStripped inside AxeItem#useOn with Optional.ofNullable(getToolModifiedState(...)),
 * breaking the @Slice.from boundary while the inner Level#setBlock target remains intact.
 */
@Mixin(AxeItem.class)
public abstract class Rule5AxeUseOnMixin {
    @Inject(
            method = "useOn",
            slice = @Slice(
                    from = @At(
                            value = "INVOKE",
                            target = "Lnet/minecraft/world/item/AxeItem;getStripped(Lnet/minecraft/world/level/block/state/BlockState;)Ljava/util/Optional;"
                    )
            ),
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/level/Level;setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;I)Z"
            )
    )
    private void artynisTest$onAxeStripSetBlock(UseOnContext ctx, CallbackInfoReturnable<InteractionResult> cir) {
        if (AdaptRulesState.ACTIVE.get()) {
            AdaptRulesState.R5_HITS.incrementAndGet();
        }
    }
}
