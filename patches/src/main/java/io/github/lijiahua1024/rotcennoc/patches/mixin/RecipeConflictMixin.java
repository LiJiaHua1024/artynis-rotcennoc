package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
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
 * executes {@code FabricItem#getRecipeRemainder}, captures each slot's {@link ItemStack} during
 * vanilla's own {@code Container#getItem} loop to avoid redundant container reads, and overlays
 * Forge's stack-sensitive {@code ItemStack#hasCraftingRemainingItem}/{@code getCraftingRemainingItem}
 * for any slot not explicitly customized by Fabric API.
 */
@Mixin(value = Recipe.class, priority = 1500)
public interface RecipeConflictMixin<C extends Container> {
    @WrapOperation(
            method = "getRemainingItems(Lnet/minecraft/world/Container;)Lnet/minecraft/core/NonNullList;",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/Container;getItem(I)Lnet/minecraft/world/item/ItemStack;"
            )
    )
    private ItemStack artynis$captureSlotStack(
            Container instance,
            int slot,
            Operation<ItemStack> original,
            @Share("capturedStacks") LocalRef<ItemStack[]> capturedStacksRef) {
        ItemStack stack = original.call(instance, slot);
        if (KernelConfig.isEnabled() && slot >= 0) {
            ItemStack[] captured = capturedStacksRef.get();
            if (captured == null) {
                captured = new ItemStack[Math.max(instance.getContainerSize(), slot + 1)];
                capturedStacksRef.set(captured);
            } else if (slot >= captured.length) {
                ItemStack[] expanded = new ItemStack[slot + 1];
                System.arraycopy(captured, 0, expanded, 0, captured.length);
                captured = expanded;
                capturedStacksRef.set(captured);
            }
            captured[slot] = stack;
        }
        return stack;
    }

    @Inject(
            method = "getRemainingItems(Lnet/minecraft/world/Container;)Lnet/minecraft/core/NonNullList;",
            at = @At("RETURN")
    )
    private void artynis$applyForgeRemainingItems(
            C container,
            CallbackInfoReturnable<NonNullList<ItemStack>> cir,
            @Share("capturedStacks") LocalRef<ItemStack[]> capturedStacksRef) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        NonNullList<ItemStack> result = cir.getReturnValue();
        ItemStack[] captured = capturedStacksRef.get();
        for (int i = 0; i < result.size(); i++) {
            ItemStack slotStack = (captured != null && i < captured.length && captured[i] != null)
                    ? captured[i]
                    : container.getItem(i);
            if (!slotStack.isEmpty()
                    && !ForgeRuntimeBridge.hasCustomFabricRecipeRemainder(slotStack)
                    && ForgeRuntimeBridge.hasCraftingRemainingItem(slotStack)) {
                result.set(i, ForgeRuntimeBridge.getCraftingRemainingItem(slotStack));
            }
        }
    }
}
