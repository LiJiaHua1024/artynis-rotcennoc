package io.github.lijiahua1024.rotcennoc.testmods.potion.mixin;

import net.minecraft.world.item.alchemy.PotionBrewing;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Mimics EMI BrewingRecipeRegistryRecipeAccessor: @Accessor on PotionBrewing.Mix input/output
 * as Object, matching the vanilla field descriptors.
 */
@Mixin(PotionBrewing.Mix.class)
public interface MixAccessor {
    @Accessor("input")
    Object getInput();

    @Accessor("ingredient")
    net.minecraft.world.item.crafting.Ingredient getIngredient();

    @Accessor("output")
    Object getOutput();
}
