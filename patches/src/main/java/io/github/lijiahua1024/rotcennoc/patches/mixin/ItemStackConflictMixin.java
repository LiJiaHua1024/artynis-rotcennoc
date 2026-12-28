package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.google.common.collect.LinkedHashMultimap;
import com.google.common.collect.Multimap;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ForgeRuntimeBridge;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Map;

/**
 * Group 4 (ItemStack#m_41638_ / getAttributeModifiers &amp; ItemStack#m_41735_ /
 * isCorrectToolForDrops) conflict patch:
 * Preserves Fabric {@code fabric-item-api-v1}'s {@code ItemStackMixin} redirects
 * ({@code FabricItem#getAttributeModifiers}, {@code ModifyItemAttributeModifiersCallback},
 * {@code FabricItem#isSuitableFor}) while applying Forge's stack-sensitive
 * {@code IForgeItem#getAttributeModifiers}, {@code ForgeHooks.getAttributeModifiers}
 * ({@code ItemAttributeModifierEvent}), and {@code IForgeItem#isCorrectToolForDrops}.
 */
@Mixin(value = ItemStack.class, priority = 1500)
public abstract class ItemStackConflictMixin {
    @Inject(
            method = "getAttributeModifiers(Lnet/minecraft/world/entity/EquipmentSlot;)Lcom/google/common/collect/Multimap;",
            at = @At("RETURN"),
            cancellable = true
    )
    private void artynis$applyForgeAttributeModifiers(
            EquipmentSlot slot,
            CallbackInfoReturnable<Multimap<Attribute, AttributeModifier>> cir) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        ItemStack self = (ItemStack) (Object) this;
        Multimap<Attribute, AttributeModifier> current = cir.getReturnValue();
        boolean hasNbtModifiers = self.hasTag() && self.getTag().contains("AttributeModifiers", 9);
        if (!hasNbtModifiers) {
            Multimap<Attribute, AttributeModifier> vanillaDefault = self.getItem().getDefaultAttributeModifiers(slot);
            Multimap<Attribute, AttributeModifier> forgeMap =
                    ForgeRuntimeBridge.getForgeItemAttributeModifiers(self.getItem(), slot, self);
            if (!forgeMap.equals(vanillaDefault)) {
                if (current.equals(vanillaDefault)) {
                    current = forgeMap;
                } else {
                    LinkedHashMultimap<Attribute, AttributeModifier> merged = LinkedHashMultimap.create(forgeMap);
                    for (Map.Entry<Attribute, AttributeModifier> entry : current.entries()) {
                        if (!vanillaDefault.containsEntry(entry.getKey(), entry.getValue())) {
                            merged.put(entry.getKey(), entry.getValue());
                        }
                    }
                    current = merged;
                }
            }
        }
        cir.setReturnValue(ForgeRuntimeBridge.fireForgeItemAttributeModifiersEvent(self, slot, current));
    }

    @Inject(
            method = "isCorrectToolForDrops(Lnet/minecraft/world/level/block/state/BlockState;)Z",
            at = @At("RETURN"),
            cancellable = true
    )
    private void artynis$applyForgeCorrectToolForDrops(
            BlockState state, CallbackInfoReturnable<Boolean> cir) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        ItemStack self = (ItemStack) (Object) this;
        boolean fabricOrVanilla = cir.getReturnValueZ();
        boolean vanilla = self.getItem().isCorrectToolForDrops(state);
        if (fabricOrVanilla == vanilla) {
            boolean forge = ForgeRuntimeBridge.isForgeCorrectToolForDrops(self.getItem(), self, state);
            if (forge != vanilla) {
                cir.setReturnValue(forge);
            }
        }
    }
}
