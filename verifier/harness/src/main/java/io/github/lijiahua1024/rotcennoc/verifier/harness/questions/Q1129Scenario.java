package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.EnchantmentCategory;

import java.util.Arrays;

/**
 * Q1129: {@code net/minecraft/world/item/enchantment/EnchantmentCategory#<init>(Ljava/lang/String;I)V}.
 *
 * <p>Covers {@code patches/net/minecraft/world/item/enchantment/EnchantmentCategory.java.patch#2.1}:
 * adds the Forge {@code delegate} constructor and {@code create(String, Predicate)} support.
 */
public final class Q1129Scenario implements QuestionScenario {
    private static final String CUSTOM_NAME = "Q1129_TEST_CATEGORY";

    @Override
    public String questionId() {
        return "Q1129";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        EnchantmentCategory custom = Arrays.stream(EnchantmentCategory.values())
                .filter(c -> CUSTOM_NAME.equals(c.name()))
                .findFirst()
                .orElseGet(() -> EnchantmentCategory.create(CUSTOM_NAME, item -> item == Items.STICK));

        record(ctx, "custom_match_stick", custom.name(), custom.canEnchant(Items.STICK));
        record(ctx, "custom_reject_stone", custom.name(), custom.canEnchant(Items.STONE));
        record(ctx, "vanilla_armor_helmet", EnchantmentCategory.ARMOR.name(),
                EnchantmentCategory.ARMOR.canEnchant(Items.IRON_HELMET));
        record(ctx, "vanilla_armor_stick", EnchantmentCategory.ARMOR.name(),
                EnchantmentCategory.ARMOR.canEnchant(Items.STICK));
    }

    private static void record(ScenarioContext ctx, String caseName, String name, boolean canEnchant) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("name", name);
        out.addProperty("canEnchant", canEnchant);
        ctx.recordReturn("EnchantmentCategory.<init>", out);
    }
}
