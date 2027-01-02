package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.EnchantmentCategory;

/**
 * Q1130: {@code net/minecraft/world/item/enchantment/EnchantmentCategory#m_7454_} (canEnchant).
 *
 * <p>Covers {@code patches/net/minecraft/world/item/enchantment/EnchantmentCategory.java.patch#2.1}:
 * delegating custom categories created via {@code EnchantmentCategory.create} to {@code delegate.test(item)}.
 */
public final class Q1130Scenario implements QuestionScenario {
    private static final String CAT_NAME = "Q1130_STICK_ONLY";

    @Override
    public String questionId() {
        return "Q1130";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        EnchantmentCategory custom = getOrCreateCategory();
        JsonObject out = new JsonObject();
        out.addProperty("customAcceptsStick", custom.canEnchant(Items.STICK));
        out.addProperty("customAcceptsStone", custom.canEnchant(Items.STONE));
        out.addProperty("weaponAcceptsSword", EnchantmentCategory.WEAPON.canEnchant(Items.IRON_SWORD));
        ctx.recordReturn("EnchantmentCategory.canEnchant", out);
    }

    private static EnchantmentCategory getOrCreateCategory() {
        for (EnchantmentCategory cat : EnchantmentCategory.values()) {
            if (CAT_NAME.equals(cat.name())) {
                return cat;
            }
        }
        return EnchantmentCategory.create(CAT_NAME, item -> item == Items.STICK);
    }
}
