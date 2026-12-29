package io.github.lijiahua1024.rotcennoc.testmods.reach.mixin.client;

import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

@Mixin(MultiPlayerGameMode.class)
abstract class MultiPlayerGameModeReachMixin {
    @ModifyConstant(
            method = "getPickRange()F",
            require = 2,
            constant = {
                    @Constant(floatValue = 4.5F),
                    @Constant(floatValue = 5.0F)
            })
    private float artynis$getActualReachDistance(float reachDistance) {
        return reachDistance * 2.0F;
    }
}
