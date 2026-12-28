package io.github.lijiahua1024.rotcennoc.testmods.adapt.rules.mixin;

import io.github.lijiahua1024.rotcennoc.testmods.adapt.rules.AdaptRulesState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Triggers Rule 3 (R3_DELEGATE_AND_OVERLOAD, 3A thin delegate redirect + parameter-forwarding bridge):
 * Forge turns the 4-parameter BucketItem#emptyContents(Player, Level, BlockPos, BlockHitResult) into
 * a branchless thin delegate calling the 5-parameter Forge overload emptyContents(..., ItemStack).
 */
@Mixin(BucketItem.class)
public abstract class Rule3BucketEmptyMixin {
    @Inject(
            method = "emptyContents(Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/phys/BlockHitResult;)Z",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/item/BucketItem;playEmptySound(Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/level/LevelAccessor;Lnet/minecraft/core/BlockPos;)V"
            )
    )
    private void artynisTest$onEmptyContentsPlaySound(
            Player player, Level level, BlockPos pos, BlockHitResult hit, CallbackInfoReturnable<Boolean> cir
    ) {
        if (AdaptRulesState.ACTIVE.get()) {
            AdaptRulesState.R3_HITS.incrementAndGet();
            if (pos.getX() == 8 && pos.getY() == 72 && pos.getZ() == 0) {
                AdaptRulesState.r3SawWaterPos = true;
            }
        }
    }
}
