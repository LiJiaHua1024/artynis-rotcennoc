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
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.GameType;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q0707: {@code net/minecraft/world/entity/ExperienceOrb#repairPlayerItems}.
 *
 * <p>Covers {@code ExperienceOrb.java.patch#4.1}: computing repair amount via
 * {@code (int) (this.value * itemstack.getXpRepairRatio())} instead of {@code durabilityToXp(this.value)}.
 */
public final class Q0707Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_MEND_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0707_high_xp_repair_item");

    @Override
    public String questionId() {
        return "Q0707";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item customItem = getOrRegisterCustomItem();
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0707Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);

        try {
            runCase(level, player, ctx, "custom_ratio_5", new ItemStack(customItem), 50, 4);
            runCase(level, player, ctx, "vanilla_pickaxe", new ItemStack(Items.IRON_PICKAXE), 50, 4);
        } finally {
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            player.takeXpDelay = 0;
            player.totalExperience = 0;
            player.experienceLevel = 0;
            player.experienceProgress = 0.0F;
        }
    }

    private static void runCase(ServerLevel level, ServerPlayer player, ScenarioContext ctx,
                                String caseName, ItemStack stack, int startDamage, int xpValue) {
        stack.enchant(Enchantments.MENDING, 1);
        stack.setDamageValue(startDamage);
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        player.takeXpDelay = 0;
        player.totalExperience = 0;
        player.experienceLevel = 0;
        player.experienceProgress = 0.0F;

        ExperienceOrb orb = new ExperienceOrb(
                level, player.getX(), player.getY(), player.getZ(), xpValue);
        try {
            orb.playerTouch(player);
            JsonObject out = new JsonObject();
            out.addProperty("case", caseName);
            out.addProperty("damageAfter", player.getMainHandItem().getDamageValue());
            out.addProperty("repaired", startDamage - player.getMainHandItem().getDamageValue());
            out.addProperty("xpAfter", player.totalExperience);
            ctx.recordReturn("ExperienceOrb.repairPlayerItems", out);
        } finally {
            orb.discard();
        }
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterCustomItem() {
        Item existing = ForgeRegistries.ITEMS.getValue(CUSTOM_MEND_ID);
        if (ForgeRegistries.ITEMS.containsKey(CUSTOM_MEND_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item custom = new Item(new Item.Properties().durability(100)) {
                @Override
                public float getXpRepairRatio(ItemStack stack) {
                    return 5.0F;
                }
            };
            itemReg.register(CUSTOM_MEND_ID, custom);
            return custom;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
