package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.google.common.collect.Ordering;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ClientModConflictBridge;
import net.minecraft.client.gui.screens.inventory.EffectRenderingInventoryScreen;
import net.minecraft.world.effect.MobEffectInstance;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Collection;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Handwritten patch for conflict method EffectRenderingInventoryScreen#renderEffects (m_280113_):
 * keeps the vanilla local store layout that JEI and EMI target while applying Forge's
 * RenderInventoryMobEffects event (cancel/compact/horizontal offset) and effect visibility filter.
 */
@Mixin(value = EffectRenderingInventoryScreen.class, priority = 900)
public abstract class EffectRenderingInventoryScreenConflictMixin {
    @Unique private Object artynis$potionEvent;
    @Unique private boolean artynis$potionEventInit;

    @Inject(method = "renderEffects(Lnet/minecraft/client/gui/GuiGraphics;II)V", at = @At("HEAD"))
    private void artynis$resetPotionEvent(CallbackInfo ci) {
        this.artynis$potionEvent = null;
        this.artynis$potionEventInit = false;
    }

    @Unique
    private Object artynis$ensurePotionEvent(Collection<MobEffectInstance> collection, int j,
                                             boolean flag, int i) {
        if (!KernelConfig.isEnabled() || this.artynis$potionEventInit) {
            return this.artynis$potionEvent;
        }
        this.artynis$potionEventInit = true;
        this.artynis$potionEvent = ClientModConflictBridge.onScreenPotionSize(
                this, j, !flag, i);
        return this.artynis$potionEvent;
    }

    @Inject(
            method = "renderEffects(Lnet/minecraft/client/gui/GuiGraphics;II)V",
            at = @At(value = "INVOKE", target = "Ljava/util/Collection;size()I"),
            cancellable = true
    )
    private void artynis$onPotionSize(
            CallbackInfo ci,
            @Local Collection<MobEffectInstance> collection,
            @Local(index = 4) int i,
            @Local(index = 5) int j,
            @Local(index = 7) boolean flag) {
        Object event = this.artynis$ensurePotionEvent(collection, j, flag, i);
        if (event != null && ClientModConflictBridge.potionSizeCanceled(event)) {
            ci.cancel();
        }
    }

    @ModifyVariable(
            method = "renderEffects(Lnet/minecraft/client/gui/GuiGraphics;II)V",
            at = @At(value = "INVOKE", target = "Ljava/util/Collection;size()I"),
            index = 4
    )
    private int artynis$applyHorizontalOffset(
            int original,
            @Local Collection<MobEffectInstance> collection,
            @Local(index = 4) int i,
            @Local(index = 5) int j,
            @Local(index = 7) boolean flag) {
        Object event = this.artynis$ensurePotionEvent(collection, j, flag, original);
        return event != null ? ClientModConflictBridge.potionSizeOffset(event) : original;
    }

    @ModifyVariable(
            method = "renderEffects(Lnet/minecraft/client/gui/GuiGraphics;II)V",
            at = @At(value = "INVOKE", target = "Ljava/util/Collection;size()I"),
            index = 7
    )
    private boolean artynis$applyCompact(
            boolean original,
            @Local Collection<MobEffectInstance> collection,
            @Local(index = 4) int i,
            @Local(index = 5) int j) {
        Object event = this.artynis$ensurePotionEvent(collection, j, original, i);
        return event != null ? !ClientModConflictBridge.potionSizeCompact(event) : original;
    }

    @WrapOperation(
            method = "renderEffects(Lnet/minecraft/client/gui/GuiGraphics;II)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lcom/google/common/collect/Ordering;sortedCopy(Ljava/lang/Iterable;)Ljava/util/List;"
            )
    )
    private List<MobEffectInstance> artynis$filterVisibleEffects(
            Ordering<MobEffectInstance> ordering, Iterable<MobEffectInstance> iterable,
            Operation<List<MobEffectInstance>> original) {
        if (KernelConfig.isEnabled() && iterable instanceof Collection<MobEffectInstance> collection) {
            return collection.stream()
                    .filter(ClientModConflictBridge::shouldRenderEffect)
                    .sorted()
                    .collect(Collectors.toList());
        }
        return original.call(ordering, iterable);
    }
}
