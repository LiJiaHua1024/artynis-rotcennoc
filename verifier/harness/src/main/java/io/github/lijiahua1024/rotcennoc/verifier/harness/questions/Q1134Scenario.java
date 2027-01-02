package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestHooks;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentCategory;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.level.GameType;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1134: {@code net/minecraft/world/item/enchantment/EnchantmentHelper#m_44823_}
 * (doPostHurtEffects).
 *
 * <p>Covers {@code EnchantmentHelper.java.patch#4.1}: {@code if (false)} disabling the duplicate
 * main-hand iteration (MC-248272).
 */
public final class Q1134Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_ENCH_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1134_post_hurt_probe");

    @Override
    public String questionId() {
        return "Q1134";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Enchantment customEnch = getOrRegisterCustomEnchantment();
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q1134Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);

        try (QuestionArena.TestHookScope hooks = QuestionArena.testHooks(ctx, () -> "post_hurt")) {
            ItemStack sword = new ItemStack(Items.IRON_SWORD);
            sword.enchant(customEnch, 1);
            player.setItemInHand(InteractionHand.MAIN_HAND, sword);

            // On Forge, doPostHurt fires once (from getAllSlots);
            // on revert, MC-248272 invokes doPostHurt a second time for Player's main-hand item.
            EnchantmentHelper.doPostHurtEffects(player, player);

            JsonObject out = new JsonObject();
            out.addProperty("completed", true);
            ctx.recordReturn("EnchantmentHelper.doPostHurtEffects", out);
        } finally {
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        }
    }

    @SuppressWarnings("unchecked")
    private static Enchantment getOrRegisterCustomEnchantment() {
        Enchantment existing = ForgeRegistries.ENCHANTMENTS.getValue(CUSTOM_ENCH_ID);
        if (ForgeRegistries.ENCHANTMENTS.containsKey(CUSTOM_ENCH_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Enchantment> enchReg = (ForgeRegistry<Enchantment>) ForgeRegistries.ENCHANTMENTS;
        MappedRegistry<?> builtinEnch = (MappedRegistry<?>) (Object) BuiltInRegistries.ENCHANTMENT;
        builtinEnch.unfreeze();
        enchReg.unfreeze();
        try {
            Enchantment ench = new Enchantment(Enchantment.Rarity.COMMON, EnchantmentCategory.WEAPON,
                    new EquipmentSlot[]{EquipmentSlot.MAINHAND}) {
                @Override
                public void doPostHurt(LivingEntity target, Entity attacker, int level) {
                    TestHooks.emit("Q1134.doPostHurt", "level", level);
                }
            };
            enchReg.register(CUSTOM_ENCH_ID, ench);
            return ench;
        } finally {
            enchReg.freeze();
            builtinEnch.freeze();
        }
    }
}
