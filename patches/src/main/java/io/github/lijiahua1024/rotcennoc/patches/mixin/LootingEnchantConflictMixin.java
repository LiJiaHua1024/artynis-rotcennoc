package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.LootingBridge;
import net.minecraft.world.level.storage.loot.LootContext;
import net.minecraft.world.level.storage.loot.functions.LootingEnchantFunction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Task 23 looting group (LootingEnchantFunction#m_7372_ / run) conflict patch:
 * Keeps vanilla bytecode so puzzles-lib's {@code @ModifyVariable(method="run", at=@At("STORE"),
 * ordinal=0)} injection still applies to the {@code int i = EnchantmentHelper.getMobLooting(...)}
 * store, while Forge's {@code LootContext#getLootingModifier()} supplies the looting level.
 */
@Mixin(value = LootingEnchantFunction.class, priority = 1500)
public abstract class LootingEnchantConflictMixin {
    @ModifyExpressionValue(
            method = "run(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/level/storage/loot/LootContext;)Lnet/minecraft/world/item/ItemStack;",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/item/enchantment/EnchantmentHelper;getMobLooting(Lnet/minecraft/world/entity/LivingEntity;)I"
            )
    )
    private int artynis$forgeLootingModifier(int original, @Local(argsOnly = true) LootContext lootContext) {
        if (!KernelConfig.isEnabled()) {
            return original;
        }
        return LootingBridge.getLootingModifier(lootContext);
    }
}
