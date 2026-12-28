package io.github.lijiahua1024.rotcennoc.testmods.adapt.rules.mixin;

import io.github.lijiahua1024.rotcennoc.testmods.adapt.rules.AdaptRulesState;
import net.minecraft.world.entity.item.ItemEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

/**
 * Triggers Rule 6 (R6_CONSTANT_TO_FIELD_OR_CALL):
 * Forge replaces the hardcoded constant 6000 in ItemEntity#tick with the instance field GETFIELD lifespan:I
 * in the exact same conditional block that posts ForgeEventFactory.onItemExpire.
 */
@Mixin(ItemEntity.class)
public abstract class Rule6ItemExpireMixin {
    @ModifyConstant(method = "tick", constant = @Constant(intValue = 6000))
    private int artynisTest$shortenLifespan(int orig) {
        if (AdaptRulesState.ACTIVE.get()) {
            AdaptRulesState.R6_HITS.incrementAndGet();
            return 5;
        }
        return orig;
    }
}
