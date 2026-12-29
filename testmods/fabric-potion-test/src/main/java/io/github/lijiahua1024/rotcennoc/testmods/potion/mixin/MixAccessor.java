package io.github.lijiahua1024.rotcennoc.testmods.potion.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Mimics EMI BrewingRecipeRegistryRecipeAccessor: @Accessor on PotionBrewing.Mix input/output
 * as Object, matching the vanilla field descriptors.
 */
@Mixin(targets = "net.minecraft.world.item.alchemy.PotionBrewing$Mix")
public interface MixAccessor {
    @Accessor("f_43532_")
    Object getInput();

    @Accessor("ingredient")
    net.minecraft.world.item.crafting.Ingredient getIngredient();

    @Accessor("f_43534_")
    Object getOutput();
}
