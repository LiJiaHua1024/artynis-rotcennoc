package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.sugar.Local;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.BreakSpeedBridge;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Task 23 player_speed group (Player#m_36281_ / getDestroySpeed) conflict patch:
 * keeps the vanilla body and locals so collective's RETURN capture and puzzles-lib's
 * {@code @ModifyVariable(method="getDestroySpeed", at=@At("LOAD"), slice from onGround)}
 * still apply, while firing Forge's {@code BreakSpeed} event on the return value.
 */
@Mixin(value = Player.class, priority = 1500)
public abstract class PlayerBreakSpeedConflictMixin {
    @ModifyReturnValue(
            method = "getDestroySpeed(Lnet/minecraft/world/level/block/state/BlockState;)F",
            at = @At("RETURN")
    )
    private float artynis$forgeBreakSpeed(float original, @Local(argsOnly = true) BlockState state) {
        if (!KernelConfig.isEnabled()) {
            return original;
        }
        return BreakSpeedBridge.getBreakSpeed((Player) (Object) this, state, original, null);
    }
}
