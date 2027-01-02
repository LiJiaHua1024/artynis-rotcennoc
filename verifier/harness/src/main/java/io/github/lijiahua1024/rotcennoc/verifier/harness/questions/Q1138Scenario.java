package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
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
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentCategory;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.level.GameType;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

import java.util.UUID;

/**
 * Q1138: {@code net/minecraft/world/item/enchantment/EnchantmentHelper#m_44896_}
 * (doPostDamageEffects).
 *
 * <p>Covers {@code EnchantmentHelper.java.patch#5.1}: disabling duplicate mainhand trigger for
 * {@link net.minecraft.world.entity.player.Player} (MC-248272 fix).
 */
public final class Q1138Scenario implements QuestionScenario {
    private static final ResourceLocation PROBE_ENCH_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1138_post_damage_probe");
    private static final UUID PIG_UUID = UUID.fromString("00000000-0000-4000-8000-000000001138");

    @Override
    public String questionId() {
        return "Q1138";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Enchantment probe = getOrRegisterProbeEnchant();
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q1138Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        Pig target = EntityType.PIG.create(level);
        target.setUUID(PIG_UUID);
        target.setNoAi(true);
        level.addFreshEntity(target);

        try {
            ItemStack sword = new ItemStack(Items.IRON_SWORD);
            sword.enchant(probe, 1);
            player.setItemInHand(InteractionHand.MAIN_HAND, sword);
            player.getPersistentData().putInt("q1138_hits", 0);

            EnchantmentHelper.doPostDamageEffects(player, target);

            JsonObject out = new JsonObject();
            out.addProperty("postDamageCount", player.getPersistentData().getInt("q1138_hits"));
            ctx.recordReturn("EnchantmentHelper.doPostDamageEffects", out);
        } finally {
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            player.getPersistentData().remove("q1138_hits");
            target.discard();
        }
    }

    @SuppressWarnings("unchecked")
    private static Enchantment getOrRegisterProbeEnchant() {
        Enchantment existing = ForgeRegistries.ENCHANTMENTS.getValue(PROBE_ENCH_ID);
        if (ForgeRegistries.ENCHANTMENTS.containsKey(PROBE_ENCH_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Enchantment> reg = (ForgeRegistry<Enchantment>) ForgeRegistries.ENCHANTMENTS;
        MappedRegistry<?> builtin = (MappedRegistry<?>) (Object) BuiltInRegistries.ENCHANTMENT;
        builtin.unfreeze();
        reg.unfreeze();
        try {
            Enchantment e = new Enchantment(Enchantment.Rarity.COMMON, EnchantmentCategory.WEAPON,
                    new EquipmentSlot[]{EquipmentSlot.MAINHAND}) {
                @Override
                public void doPostAttack(LivingEntity attacker, Entity target, int level) {
                    int prev = attacker.getPersistentData().getInt("q1138_hits");
                    attacker.getPersistentData().putInt("q1138_hits", prev + 1);
                }
            };
            reg.register(PROBE_ENCH_ID, e);
            return e;
        } finally {
            reg.freeze();
            builtin.freeze();
        }
    }
}
