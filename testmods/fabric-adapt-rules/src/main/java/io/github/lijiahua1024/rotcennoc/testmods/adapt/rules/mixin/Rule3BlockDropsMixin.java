package io.github.lijiahua1024.rotcennoc.testmods.adapt.rules.mixin;

import io.github.lijiahua1024.rotcennoc.testmods.adapt.rules.AdaptRulesState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Triggers Rule 3 (R3_DELEGATE_AND_OVERLOAD, 3A thin delegate redirect + parameter-forwarding bridge):
 * Forge turns the 6-parameter Block#dropResources into a branchless thin delegate calling the
 * 7-parameter Forge overload dropResources(..., boolean).
 */
@Mixin(Block.class)
public abstract class Rule3BlockDropsMixin {
    @Inject(
            method = "dropResources(Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/entity/BlockEntity;Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/item/ItemStack;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/level/block/Block;getDrops(Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/entity/BlockEntity;Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/item/ItemStack;)Ljava/util/List;"
            )
    )
    private static void artynisTest$onDropResources(
            BlockState state, Level level, BlockPos pos, BlockEntity be, Entity entity, ItemStack tool, CallbackInfo ci
    ) {
        if (AdaptRulesState.ACTIVE.get()) {
            AdaptRulesState.R3_HITS.incrementAndGet();
            if (state.is(Blocks.COBBLESTONE)) {
                AdaptRulesState.r3SawCobblestone = true;
            }
        }
    }
}
