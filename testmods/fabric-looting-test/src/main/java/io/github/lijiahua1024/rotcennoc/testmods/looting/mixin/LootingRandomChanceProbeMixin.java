package io.github.lijiahua1024.rotcennoc.testmods.looting.mixin;

import net.minecraft.world.level.storage.loot.LootContext;
import net.minecraft.world.level.storage.loot.predicates.LootItemRandomChanceWithLootingCondition;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(LootItemRandomChanceWithLootingCondition.class)
abstract class LootingRandomChanceProbeMixin {
    @ModifyVariable(
            method = "test(Lnet/minecraft/world/level/storage/loot/LootContext;)Z",
            at = @At("STORE"),
            ordinal = 0
    )
    private int artynis$probeLootingLevel(int lootingLevel, LootContext lootContext) {
        return lootingLevel + 2;
    }
}
