package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ArmorMaterial;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;

import java.util.Collection;

/**
 * Q1009: {@code net/minecraft/world/item/ArmorItem#<init>}.
 *
 * <p>Covers {@code patches/net/minecraft/world/item/ArmorItem.java.patch#1.1}:
 * {@code if (this.knockbackResistance > 0)} instead of {@code if (material == ArmorMaterials.NETHERITE)}.
 */
public final class Q1009Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1009";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ArmorItem withKb = new ArmorItem(makeMaterial("q1009_kb", 0.25F), ArmorItem.Type.CHESTPLATE, new Item.Properties());
        ArmorItem noKb = new ArmorItem(makeMaterial("q1009_nokb", 0.0F), ArmorItem.Type.CHESTPLATE, new Item.Properties());

        Collection<AttributeModifier> kbMods = withKb.getDefaultAttributeModifiers(EquipmentSlot.CHEST)
                .get(Attributes.KNOCKBACK_RESISTANCE);
        Collection<AttributeModifier> noKbMods = noKb.getDefaultAttributeModifiers(EquipmentSlot.CHEST)
                .get(Attributes.KNOCKBACK_RESISTANCE);

        JsonObject out = new JsonObject();
        out.addProperty("customKbModCount", kbMods.size());
        out.addProperty("customKbAmount", NbtJson.d(kbMods.stream().mapToDouble(AttributeModifier::getAmount).sum()));
        out.addProperty("zeroKbModCount", noKbMods.size());
        ctx.recordReturn("ArmorItem.<init>", out);
    }

    private static ArmorMaterial makeMaterial(String name, float kbResistance) {
        return new ArmorMaterial() {
            @Override
            public int getDurabilityForType(ArmorItem.Type type) {
                return 100;
            }

            @Override
            public int getDefenseForType(ArmorItem.Type type) {
                return 2;
            }

            @Override
            public int getEnchantmentValue() {
                return 9;
            }

            @Override
            public SoundEvent getEquipSound() {
                return SoundEvents.ARMOR_EQUIP_IRON;
            }

            @Override
            public Ingredient getRepairIngredient() {
                return Ingredient.of(Items.IRON_INGOT);
            }

            @Override
            public String getName() {
                return name;
            }

            @Override
            public float getToughness() {
                return 0.0F;
            }

            @Override
            public float getKnockbackResistance() {
                return kbResistance;
            }
        };
    }
}
