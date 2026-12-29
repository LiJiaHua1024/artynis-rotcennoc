package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.LootingBridge;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.storage.loot.LootContext;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.level.storage.loot.predicates.LootItemRandomChanceWithLootingCondition;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Task 23 looting group (LootItemRandomChanceWithLootingCondition#test) conflict patch:
 * Keeps vanilla bytecode so puzzles-lib's {@code @ModifyVariable(method="test", at=@At("STORE"),
 * ordinal=0)} injection still applies to the {@code int i = 0} store, while Forge's
 * {@code LootContext#getLootingModifier()} supplies the looting level on both branches.
 */
@Mixin(value = LootItemRandomChanceWithLootingCondition.class, priority = 1500)
public abstract class LootingRandomChanceConflictMixin {
    @ModifyExpressionValue(
            method = "test(Lnet/minecraft/world/level/storage/loot/LootContext;)Z",
            at = @At(value = "CONSTANT", args = "intValue=0")
    )
    private int artynis$forgeLootingInit(int original, @Local(argsOnly = true) LootContext lootContext) {
        if (!KernelConfig.isEnabled()) {
            return original;
        }
        Entity killer = lootContext.getParamOrNull(LootContextParams.KILLER_ENTITY);
        if (killer instanceof LivingEntity) {
            // The LivingEntity-killer branch overwrites i with getLootingModifier().
            return original;
        }
        return LootingBridge.getLootingModifier(lootContext);
    }

    @ModifyExpressionValue(
            method = "test(Lnet/minecraft/world/level/storage/loot/LootContext;)Z",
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
