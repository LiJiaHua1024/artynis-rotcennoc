package io.github.lijiahua1024.rotcennoc.testmods.looting.mixin;

import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.loot.LootContext;
import net.minecraft.world.level.storage.loot.functions.LootingEnchantFunction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(LootingEnchantFunction.class)
abstract class LootingEnchantProbeMixin {
    @ModifyVariable(
            method = "run(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/level/storage/loot/LootContext;)Lnet/minecraft/world/item/ItemStack;",
            at = @At("STORE"),
            ordinal = 0
    )
    private int artynis$probeLootingLevel(int lootingLevel, ItemStack itemStack, LootContext lootContext) {
        return lootingLevel + 2;
    }
}
