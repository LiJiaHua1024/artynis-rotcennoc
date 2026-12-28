package io.github.lijiahua1024.rotcennoc.patches.mixin;

import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ForgeRuntimeBridge;
import net.minecraft.core.NonNullList;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Recipe;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Group 4 (Recipe#m_7457_ / getRemainingItems) conflict patch:
 * Keeps vanilla bytecode intact so Fabric {@code fabric-item-api-v1}'s {@code RecipeMixin}
 * executes {@code FabricItem#getRecipeRemainder}, then overlays Forge's stack-sensitive
 * {@code ItemStack#hasCraftingRemainingItem}/{@code getCraftingRemainingItem} for any slot not
 * explicitly customized by Fabric API.
 */
@Mixin(value = Recipe.class, priority = 1500)
public interface RecipeConflictMixin<C extends Container> {
    @Inject(
            method = "getRemainingItems(Lnet/minecraft/world/Container;)Lnet/minecraft/core/NonNullList;",
            at = @At("RETURN")
    )
    private void artynis$applyForgeRemainingItems(
            C container, CallbackInfoReturnable<NonNullList<ItemStack>> cir) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        NonNullList<ItemStack> result = cir.getReturnValue();
        for (int i = 0; i < result.size(); i++) {
            ItemStack slotStack = container.getItem(i);
            if (!slotStack.isEmpty()
                    && !ForgeRuntimeBridge.hasCustomFabricRecipeRemainder(slotStack)
                    && ForgeRuntimeBridge.hasCraftingRemainingItem(slotStack)) {
                result.set(i, ForgeRuntimeBridge.getCraftingRemainingItem(slotStack));
            }
        }
    }
}
