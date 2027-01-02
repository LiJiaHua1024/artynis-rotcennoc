package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.google.common.collect.ImmutableMultimap;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ArmorItem;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

import java.util.Collection;
import java.util.EnumMap;
import java.util.Map;
import java.util.UUID;

/**
 * Unlisted Fabric API conflict ({@code fabric-item-api-v1 :: ArmorItemMixin}):
 * Both Forge's {@code ArmorItem.java.patch#1.1} ({@code this.knockbackResistance > 0}) and
 * Fabric's {@code ArmorItemMixin#fabric_knockbackResistance} append the armor slot's
 * {@link Attributes#KNOCKBACK_RESISTANCE} modifier before {@code ImmutableMultimap.Builder#build()}.
 * Deduplicating duplicate slot-UUID {@link Attributes#KNOCKBACK_RESISTANCE} entries after
 * {@code build()} preserves both Forge and Fabric armor behavior and keeps {@code ArmorItemMixin}'s
 * injection target intact.
 */
@Mixin(value = ArmorItem.class, priority = 1500)
public abstract class ArmorItemConflictMixin {
    @Shadow
    @Final
    private static EnumMap<ArmorItem.Type, UUID> ARMOR_MODIFIER_UUID_PER_TYPE;

    @Shadow
    @Final
    protected ArmorItem.Type type;

    @WrapOperation(
            method = "<init>(Lnet/minecraft/world/item/ArmorMaterial;Lnet/minecraft/world/item/ArmorItem$Type;Lnet/minecraft/world/item/Item$Properties;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lcom/google/common/collect/ImmutableMultimap$Builder;build()Lcom/google/common/collect/ImmutableMultimap;",
                    remap = false
            )
    )
    private ImmutableMultimap<Attribute, AttributeModifier> artynis$deduplicateKnockbackResistance(
            ImmutableMultimap.Builder<Attribute, AttributeModifier> builder,
            Operation<ImmutableMultimap<Attribute, AttributeModifier>> original) {
        ImmutableMultimap<Attribute, AttributeModifier> built = original.call(builder);
        if (!KernelConfig.isEnabled()) {
            return built;
        }
        Collection<AttributeModifier> kbModifiers = built.get(Attributes.KNOCKBACK_RESISTANCE);
        if (kbModifiers.size() <= 1) {
            return built;
        }
        UUID slotUuid = ARMOR_MODIFIER_UUID_PER_TYPE.get(this.type);
        if (slotUuid == null) {
            return built;
        }
        int matchingCount = 0;
        for (AttributeModifier modifier : kbModifiers) {
            if (slotUuid.equals(modifier.getId())) {
                matchingCount++;
            }
        }
        if (matchingCount <= 1) {
            return built;
        }
        ImmutableMultimap.Builder<Attribute, AttributeModifier> deduped = ImmutableMultimap.builder();
        boolean keptSlotKb = false;
        for (Map.Entry<Attribute, AttributeModifier> entry : built.entries()) {
            if (entry.getKey() == Attributes.KNOCKBACK_RESISTANCE
                    && slotUuid.equals(entry.getValue().getId())) {
                if (keptSlotKb) {
                    continue;
                }
                keptSlotKb = true;
            }
            deduped.put(entry);
        }
        return deduped.build();
    }
}
