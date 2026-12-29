package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ForgeRuntimeBridge;
import net.minecraft.core.BlockPos;
import net.minecraft.core.NonNullList;
import net.minecraft.world.Containers;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BrewingStandBlockEntity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Group 3 (BrewingStandBlockEntity) conflict patch:
 * Fires Forge's {@code PotionBrewEvent.Pre}, executes {@code BrewingRecipeRegistry.brewPotions}
 * (which delegates vanilla & Fabric brewing recipes through {@code VanillaBrewingRecipe}), fires
 * {@code PotionBrewEvent.Post}, and applies Forge's stack-sensitive crafting remainders while
 * preserving Fabric {@code fabric-item-api-v1}'s {@code BrewingStandBlockEntityMixin} targets and
 * {@code FabricItem#getRecipeRemainder}.
 */
@Mixin(value = BrewingStandBlockEntity.class, priority = 1500)
public abstract class BrewingStandConflictMixin {
    @Shadow
    @Final
    private static int[] SLOTS_FOR_SIDES;

    @Unique
    private static final ThreadLocal<Integer> ARTYNIS_BREW_STEP = ThreadLocal.withInitial(() -> 0);

    @Unique
    private static final ThreadLocal<ItemStack> ARTYNIS_BREW_FORGE_REM = new ThreadLocal<>();

    @Inject(
            method = "doBrew(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/NonNullList;)V",
            at = @At("HEAD"),
            cancellable = true
    )
    private static void artynis$onAttemptBrew(
            Level level, BlockPos pos, NonNullList<ItemStack> items, CallbackInfo ci) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        ARTYNIS_BREW_STEP.set(0);
        ARTYNIS_BREW_FORGE_REM.remove();
        if (ForgeRuntimeBridge.onPotionAttemptBrew(items)) {
            ci.cancel();
        }
    }

    @WrapOperation(
            method = "doBrew(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/NonNullList;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/item/alchemy/PotionBrewing;mix(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemStack;)Lnet/minecraft/world/item/ItemStack;"
            )
    )
    private static ItemStack artynis$wrapMix(
            ItemStack ingredient,
            ItemStack input,
            Operation<ItemStack> original,
            @Local(argsOnly = true) NonNullList<ItemStack> items) {
        if (!KernelConfig.isEnabled()) {
            return original.call(ingredient, input);
        }
        int step = ARTYNIS_BREW_STEP.get();
        ARTYNIS_BREW_STEP.set(step + 1);
        if (step == 0) {
            ForgeRuntimeBridge.brewPotions(items, ingredient, SLOTS_FOR_SIDES);
            ForgeRuntimeBridge.onPotionBrewed(items);
        }
        return items.get(step);
    }

    @Inject(
            method = "doBrew(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/NonNullList;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/item/ItemStack;shrink(I)V",
                    shift = At.Shift.BEFORE
            )
    )
    private static void artynis$captureForgeBrewRemainder(
            Level level, BlockPos pos, NonNullList<ItemStack> items, CallbackInfo ci) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        ItemStack ingredient = items.get(3);
        if (!ForgeRuntimeBridge.hasCustomFabricRecipeRemainder(ingredient)
                && ForgeRuntimeBridge.hasCraftingRemainingItem(ingredient)) {
            ARTYNIS_BREW_FORGE_REM.set(ForgeRuntimeBridge.getCraftingRemainingItem(ingredient));
        } else {
            ARTYNIS_BREW_FORGE_REM.remove();
        }
    }

    @Inject(
            method = "doBrew(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/NonNullList;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/item/ItemStack;shrink(I)V",
                    shift = At.Shift.AFTER
            ),
            cancellable = true
    )
    private static void artynis$applyForgeBrewRemainder(
            Level level, BlockPos pos, NonNullList<ItemStack> items, CallbackInfo ci) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        ItemStack forgeRem = ARTYNIS_BREW_FORGE_REM.get();
        ARTYNIS_BREW_FORGE_REM.remove();
        if (forgeRem != null) {
            ItemStack ingredient = items.get(3);
            if (ingredient.isEmpty()) {
                ingredient = forgeRem;
            } else {
                Containers.dropItemStack(level, (double) pos.getX(), (double) pos.getY(), (double) pos.getZ(), forgeRem);
            }
            items.set(3, ingredient);
            level.levelEvent(1035, pos, 0);
            ci.cancel();
        }
    }

    @Inject(
            method = "doBrew(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/NonNullList;)V",
            at = @At("RETURN")
    )
    private static void artynis$cleanupBrewState(
            Level level, BlockPos pos, NonNullList<ItemStack> items, CallbackInfo ci) {
        ARTYNIS_BREW_STEP.remove();
        ARTYNIS_BREW_FORGE_REM.remove();
    }
}
