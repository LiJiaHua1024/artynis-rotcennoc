package io.github.lijiahua1024.rotcennoc.testmods.conflicts;

import com.google.common.collect.LinkedHashMultimap;
import com.google.common.collect.Multimap;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.UUID;

/**
 * Task 27 item whose vanilla default modifiers, Fabric-modified current modifiers and Forge
 * IForgeItem stack-sensitive modifiers all differ in a controlled way. The two-arg method keeps
 * Forge's IForgeItem signature (EquipmentSlot first) without a compile-time Forge dependency.
 */
public final class T27DualAttrItem extends Item {
    public static final UUID MOD_A_UUID = UUID.fromString("27272727-0000-4000-8000-0000000000a1");
    public static final UUID MOD_FORGE_UUID = UUID.fromString("27272727-0000-4000-8000-0000000000f1");
    public static final UUID MOD_EXTRA_UUID = UUID.fromString("27272727-0000-4000-8000-0000000000e1");

    public static final AttributeModifier MOD_A = new AttributeModifier(
            MOD_A_UUID, "t27_base", 2.0D, AttributeModifier.Operation.ADDITION);
    public static final AttributeModifier MOD_FORGE = new AttributeModifier(
            MOD_FORGE_UUID, "t27_forge", 7.0D, AttributeModifier.Operation.ADDITION);
    public static final AttributeModifier MOD_EXTRA = new AttributeModifier(
            MOD_EXTRA_UUID, "t27_fabric_extra", 3.0D, AttributeModifier.Operation.ADDITION);

    public T27DualAttrItem(Properties properties) {
        super(properties);
    }

    @Override
    public Multimap<Attribute, AttributeModifier> getDefaultAttributeModifiers(EquipmentSlot slot) {
        LinkedHashMultimap<Attribute, AttributeModifier> map = LinkedHashMultimap.create();
        if (slot == EquipmentSlot.MAINHAND) {
            map.put(Attributes.ATTACK_DAMAGE, MOD_A);
        }
        return map;
    }

    /** Forge IForgeItem#getAttributeModifiers(EquipmentSlot, ItemStack); overridden on Artynis. */
    public Multimap<Attribute, AttributeModifier> getAttributeModifiers(EquipmentSlot slot, ItemStack stack) {
        LinkedHashMultimap<Attribute, AttributeModifier> map = LinkedHashMultimap.create();
        if (slot == EquipmentSlot.MAINHAND) {
            map.put(Attributes.ATTACK_DAMAGE, MOD_FORGE);
        }
        return map;
    }
}
