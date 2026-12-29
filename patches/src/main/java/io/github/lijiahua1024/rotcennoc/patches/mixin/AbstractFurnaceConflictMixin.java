package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ForgeRuntimeBridge;
import net.minecraft.core.BlockPos;
import net.minecraft.core.NonNullList;
import net.minecraft.core.RegistryAccess;
import net.minecraft.world.WorldlyContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.AbstractCookingRecipe;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Group 3 (AbstractFurnaceBlockEntity) conflict patch:
 * Restores Forge burn-time hooks ({@code ForgeHooks.getBurnTime}, which also inherits Fabric's
 * {@code FuelRegistry} via {@code createFuelTimeMap}), Forge's stack-sensitive crafting remainders
 * in {@code serverTick} while preserving Fabric {@code fabric-item-api-v1}'s {@code getItem} /
 * single {@code NonNullList.set} targets and {@code FabricItem#getRecipeRemainder}, and Forge's
 * recipe-aware {@code canBurn}/{@code burn} assembly & stack-size checks.
 */
@Mixin(value = AbstractFurnaceBlockEntity.class, priority = 1500)
public abstract class AbstractFurnaceConflictMixin {
    @Shadow
    protected NonNullList<ItemStack> items;

    @Shadow(remap = false)
    @Final
    private RecipeType<? extends AbstractCookingRecipe> recipeType;

    @Unique
    private static final ThreadLocal<ItemStack> ARTYNIS_FUEL_REMAINDER = new ThreadLocal<>();

    @Unique
    private static final ThreadLocal<Boolean> ARTYNIS_FUEL_WAS_MULTI = new ThreadLocal<>();

    @Inject(method = "getBurnDuration(Lnet/minecraft/world/item/ItemStack;)I", at = @At("HEAD"), cancellable = true)
    private void artynis$getBurnDuration(ItemStack fuel, CallbackInfoReturnable<Integer> cir) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        if (fuel.isEmpty()) {
            cir.setReturnValue(0);
        } else {
            cir.setReturnValue(ForgeRuntimeBridge.getBurnTime(fuel, this.recipeType));
        }
    }

    @Inject(method = "isFuel(Lnet/minecraft/world/item/ItemStack;)Z", at = @At("HEAD"), cancellable = true)
    private static void artynis$isFuel(ItemStack stack, CallbackInfoReturnable<Boolean> cir) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        cir.setReturnValue(ForgeRuntimeBridge.getBurnTime(stack, null) > 0);
    }

    @WrapOperation(
            method = "serverTick(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/block/entity/AbstractFurnaceBlockEntity;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/level/block/entity/AbstractFurnaceBlockEntity;canBurn(Lnet/minecraft/core/RegistryAccess;Lnet/minecraft/world/item/crafting/Recipe;Lnet/minecraft/core/NonNullList;I)Z"
            )
    )
    private static boolean artynis$wrapCanBurn(
            RegistryAccess registryAccess,
            @Nullable Recipe<?> recipe,
            NonNullList<ItemStack> slots,
            int maxStackSize,
            Operation<Boolean> original,
            @Local(argsOnly = true) AbstractFurnaceBlockEntity blockEntity) {
        if (!KernelConfig.isEnabled()) {
            return original.call(registryAccess, recipe, slots, maxStackSize);
        }
        return artynis$forgeCanBurn(blockEntity, registryAccess, recipe, slots, maxStackSize);
    }

    @WrapOperation(
            method = "serverTick(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/block/entity/AbstractFurnaceBlockEntity;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/level/block/entity/AbstractFurnaceBlockEntity;burn(Lnet/minecraft/core/RegistryAccess;Lnet/minecraft/world/item/crafting/Recipe;Lnet/minecraft/core/NonNullList;I)Z"
            )
    )
    private static boolean artynis$wrapBurn(
            RegistryAccess registryAccess,
            @Nullable Recipe<?> recipe,
            NonNullList<ItemStack> slots,
            int maxStackSize,
            Operation<Boolean> original,
            @Local(argsOnly = true) AbstractFurnaceBlockEntity blockEntity) {
        if (!KernelConfig.isEnabled()) {
            return original.call(registryAccess, recipe, slots, maxStackSize);
        }
        return artynis$forgeBurn(blockEntity, registryAccess, recipe, slots, maxStackSize);
    }

    @Inject(
            method = "serverTick(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/block/entity/AbstractFurnaceBlockEntity;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/item/ItemStack;getItem()Lnet/minecraft/world/item/Item;"
            )
    )
    private static void artynis$captureForgeFuelRemainder(
            Level level, BlockPos pos, BlockState state, AbstractFurnaceBlockEntity blockEntity, CallbackInfo ci) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        ItemStack fuel = ((AbstractFurnaceConflictMixin) (Object) blockEntity).items.get(1);
        if (!ForgeRuntimeBridge.hasCustomFabricRecipeRemainder(fuel)
                && ForgeRuntimeBridge.hasCraftingRemainingItem(fuel)) {
            ARTYNIS_FUEL_REMAINDER.set(ForgeRuntimeBridge.getCraftingRemainingItem(fuel));
            ARTYNIS_FUEL_WAS_MULTI.set(fuel.getCount() > 1 ? Boolean.TRUE : Boolean.FALSE);
        } else {
            ARTYNIS_FUEL_REMAINDER.remove();
            ARTYNIS_FUEL_WAS_MULTI.remove();
        }
    }

    @Inject(
            method = "serverTick(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/block/entity/AbstractFurnaceBlockEntity;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/item/ItemStack;shrink(I)V",
                    shift = At.Shift.AFTER
            )
    )
    private static void artynis$applyForgeFuelRemainderMulti(
            Level level, BlockPos pos, BlockState state, AbstractFurnaceBlockEntity blockEntity, CallbackInfo ci) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        if (Boolean.TRUE.equals(ARTYNIS_FUEL_WAS_MULTI.get())) {
            ItemStack rem = ARTYNIS_FUEL_REMAINDER.get();
            ARTYNIS_FUEL_REMAINDER.remove();
            ARTYNIS_FUEL_WAS_MULTI.remove();
            if (rem != null) {
                ((AbstractFurnaceConflictMixin) (Object) blockEntity).items.set(1, rem);
            }
        }
    }

    @ModifyArg(
            method = "serverTick(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/block/entity/AbstractFurnaceBlockEntity;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/core/NonNullList;set(ILjava/lang/Object;)Ljava/lang/Object;"
            ),
            index = 1
    )
    private static Object artynis$applyForgeFuelRemainderSingle(Object element) {
        ItemStack forgeRem = ARTYNIS_FUEL_REMAINDER.get();
        ARTYNIS_FUEL_REMAINDER.remove();
        ARTYNIS_FUEL_WAS_MULTI.remove();
        if (!KernelConfig.isEnabled() || forgeRem == null) {
            return element;
        }
        return forgeRem;
    }

    @Inject(
            method = "serverTick(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/block/entity/AbstractFurnaceBlockEntity;)V",
            at = @At("RETURN")
    )
    private static void artynis$cleanupFuelState(
            Level level, BlockPos pos, BlockState state, AbstractFurnaceBlockEntity blockEntity, CallbackInfo ci) {
        ARTYNIS_FUEL_REMAINDER.remove();
        ARTYNIS_FUEL_WAS_MULTI.remove();
    }

    @SuppressWarnings("unchecked")
    @Unique
    private static boolean artynis$forgeCanBurn(
            AbstractFurnaceBlockEntity blockEntity,
            RegistryAccess registryAccess,
            @Nullable Recipe<?> recipe,
            NonNullList<ItemStack> slots,
            int maxStackSize) {
        if (!slots.get(0).isEmpty() && recipe != null) {
            ItemStack result = KernelConfig.isEnabled()
                    ? ((Recipe<WorldlyContainer>) recipe).assemble(blockEntity, registryAccess)
                    : recipe.getResultItem(registryAccess);
            if (result.isEmpty()) {
                return false;
            }
            ItemStack output = slots.get(2);
            if (output.isEmpty()) {
                return true;
            }
            if (!ItemStack.isSameItem(output, result)) {
                return false;
            }
            int combined = output.getCount() + result.getCount();
            if (combined <= maxStackSize && combined <= output.getMaxStackSize()) {
                return true;
            }
            return combined <= result.getMaxStackSize();
        }
        return false;
    }

    @SuppressWarnings("unchecked")
    @Unique
    private static boolean artynis$forgeBurn(
            AbstractFurnaceBlockEntity blockEntity,
            RegistryAccess registryAccess,
            @Nullable Recipe<?> recipe,
            NonNullList<ItemStack> slots,
            int maxStackSize) {
        if (recipe != null && artynis$forgeCanBurn(blockEntity, registryAccess, recipe, slots, maxStackSize)) {
            ItemStack input = slots.get(0);
            ItemStack result = KernelConfig.isEnabled()
                    ? ((Recipe<WorldlyContainer>) recipe).assemble(blockEntity, registryAccess)
                    : recipe.getResultItem(registryAccess);
            ItemStack output = slots.get(2);
            if (output.isEmpty()) {
                slots.set(2, result.copy());
            } else if (output.is(result.getItem())) {
                output.grow(result.getCount());
            }
            if (input.is(Blocks.WET_SPONGE.asItem()) && !slots.get(1).isEmpty() && slots.get(1).is(Items.BUCKET)) {
                slots.set(1, new ItemStack(Items.WATER_BUCKET));
            }
            input.shrink(1);
            return true;
        }
        return false;
    }
}
