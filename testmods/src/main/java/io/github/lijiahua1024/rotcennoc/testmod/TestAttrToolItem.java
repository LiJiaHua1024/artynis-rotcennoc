package io.github.lijiahua1024.rotcennoc.testmod;

import com.google.common.collect.ImmutableMultimap;
import com.google.common.collect.Multimap;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.UUID;

/**
 * Custom Forge item overriding stack-sensitive IForgeItem attribute modifiers and harvest tool checks
 * for Task 11 Group 4 (ItemStack#m_41638_ & ItemStack#m_41735_).
 */
public class TestAttrToolItem extends Item {
    public static final UUID BOOST_UUID = UUID.fromString("22222222-2222-4222-8222-222222222201");

    public TestAttrToolItem(Properties properties) {
        super(properties);
    }

    @Override
    public Multimap<Attribute, AttributeModifier> getAttributeModifiers(EquipmentSlot slot, ItemStack stack) {
        if (slot == EquipmentSlot.MAINHAND && stack.hasTag() && stack.getTag().getBoolean("boost")) {
            return ImmutableMultimap.of(
                    Attributes.ATTACK_DAMAGE,
                    new AttributeModifier(BOOST_UUID, "test_boost", 3.5D, AttributeModifier.Operation.ADDITION)
            );
        }
        return super.getAttributeModifiers(slot, stack);
    }

    @Override
    public boolean isCorrectToolForDrops(ItemStack stack, BlockState state) {
        return state.is(Blocks.OBSIDIAN) && stack.hasTag() && stack.getTag().getBoolean("obsidian_ok");
    }
}
