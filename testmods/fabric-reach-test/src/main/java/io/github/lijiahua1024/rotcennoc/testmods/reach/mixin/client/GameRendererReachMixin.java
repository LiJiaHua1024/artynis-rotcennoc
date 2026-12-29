package io.github.lijiahua1024.rotcennoc.testmods.reach.mixin.client;

import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

@Mixin(GameRenderer.class)
abstract class GameRendererReachMixin {
    @ModifyConstant(
            method = "pick(F)V",
            require = 2,
            constant = {
                    @Constant(doubleValue = 6.0D),
                    @Constant(doubleValue = 9.0D)
            })
    private double artynis$getActualAttackRange(double range) {
        return range < 8.0D ? range * 2.0D : range * 9.0D;
    }
}
