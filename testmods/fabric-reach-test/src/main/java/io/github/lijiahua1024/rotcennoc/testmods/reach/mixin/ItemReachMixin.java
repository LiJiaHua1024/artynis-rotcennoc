package io.github.lijiahua1024.rotcennoc.testmods.reach.mixin;

import net.minecraft.world.item.Item;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

@Mixin(Item.class)
abstract class ItemReachMixin {
    @ModifyConstant(
            method = "getPlayerPOVHitResult(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/level/ClipContext$Fluid;)Lnet/minecraft/world/phys/BlockHitResult;",
            require = 4,
            allow = 4,
            constant = @Constant(doubleValue = 5.0D))
    private static double artynis$getActualReachDistance(double reachDistance) {
        return reachDistance * 2.0D;
    }
}
