package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.MobType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentCategory;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1135: {@code net/minecraft/world/item/enchantment/EnchantmentHelper#m_44833_} (getDamageBonus).
 *
 * <p>Covers {@code patches/net/minecraft/world/item/enchantment/EnchantmentHelper.java.patch#3.1}:
 * calling stack-sensitive {@code Enchantment#getDamageBonus(int, MobType, ItemStack)}.
 */
public final class Q1135Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_ENCH_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1135_stack_bonus_ench");

    @Override
    public String questionId() {
        return "Q1135";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Enchantment ench = getOrRegisterEnchantment();
        ItemStack boosted = new ItemStack(Items.IRON_SWORD);
        boosted.enchant(ench, 1);
        boosted.getOrCreateTag().putBoolean("boost", true);

        ItemStack normal = new ItemStack(Items.IRON_SWORD);
        normal.enchant(ench, 1);

        JsonObject out = new JsonObject();
        out.addProperty("boostedBonus", NbtJson.f(EnchantmentHelper.getDamageBonus(boosted, MobType.UNDEFINED)));
        out.addProperty("normalBonus", NbtJson.f(EnchantmentHelper.getDamageBonus(normal, MobType.UNDEFINED)));
        ctx.recordReturn("EnchantmentHelper.getDamageBonus", out);
    }

    @SuppressWarnings("unchecked")
    private static Enchantment getOrRegisterEnchantment() {
        Enchantment existing = ForgeRegistries.ENCHANTMENTS.getValue(CUSTOM_ENCH_ID);
        if (ForgeRegistries.ENCHANTMENTS.containsKey(CUSTOM_ENCH_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Enchantment> reg = (ForgeRegistry<Enchantment>) ForgeRegistries.ENCHANTMENTS;
        MappedRegistry<Enchantment> builtin = (MappedRegistry<Enchantment>) (Object) BuiltInRegistries.ENCHANTMENT;
        builtin.unfreeze();
        reg.unfreeze();
        try {
            Enchantment ench = new Enchantment(
                    Enchantment.Rarity.COMMON, EnchantmentCategory.WEAPON, new EquipmentSlot[]{EquipmentSlot.MAINHAND}) {
                @Override
                public float getDamageBonus(int level, MobType mobType) {
                    return 0.0f;
                }

                @Override
                public float getDamageBonus(int level, MobType mobType, ItemStack enchantedItem) {
                    return enchantedItem.hasTag() && enchantedItem.getTag().getBoolean("boost") ? 7.5f : 1.0f;
                }
            };
            Registry.register(builtin, CUSTOM_ENCH_ID, ench);
            return ench;
        } finally {
            reg.freeze();
            builtin.freeze();
        }
    }
}
