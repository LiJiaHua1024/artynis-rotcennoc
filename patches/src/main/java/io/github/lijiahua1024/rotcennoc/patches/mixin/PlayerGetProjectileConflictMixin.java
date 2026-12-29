package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.sugar.Local;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ProjectileHookBridge;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Task 23 misc2 group (Player#m_6298_ / getProjectile) conflict patch:
 * keeps the vanilla body and local variable order so supplementaries' LocalCapture injection at
 * the Predicate.test call still applies, while routing every return through Forge's getProjectile hook.
 */
@Mixin(value = Player.class, priority = 1500)
public abstract class PlayerGetProjectileConflictMixin {
    @ModifyReturnValue(
            method = "getProjectile(Lnet/minecraft/world/item/ItemStack;)Lnet/minecraft/world/item/ItemStack;",
            at = @At("RETURN")
    )
    private ItemStack artynis$forgeGetProjectile(ItemStack original, @Local(argsOnly = true) ItemStack weapon) {
        if (!KernelConfig.isEnabled()) {
            return original;
        }
        return ProjectileHookBridge.getProjectile((Player) (Object) this, weapon, original);
    }
}
