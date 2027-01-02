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
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.piglin.PiglinAi;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q0893: {@code net/minecraft/world/entity/monster/piglin/PiglinAi#m_34808_} (isWearingGold).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/monster/piglin/PiglinAi.java.patch#4.1}:
 * checks {@code itemstack.makesPiglinsNeutral(entity)} instead of hardcoded {@code ArmorMaterials.GOLD}.
 */
public final class Q0893Scenario implements QuestionScenario {
    private static final ResourceLocation NEUTRAL_ITEM_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0893_piglin_neutral_item");

    @Override
    public String questionId() {
        return "Q0893";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item custom = getOrRegisterNeutralItem();
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0893Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        try {
            player.setItemSlot(EquipmentSlot.HEAD, new ItemStack(custom));
            record(ctx, "custom_neutral_item", PiglinAi.isWearingGold(player));

            player.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.GOLDEN_HELMET));
            record(ctx, "golden_helmet", PiglinAi.isWearingGold(player));

            player.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.STICK));
            record(ctx, "stick", PiglinAi.isWearingGold(player));
        } finally {
            player.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
        }
    }

    private static void record(ScenarioContext ctx, String caseName, boolean neutral) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("isWearingGold", neutral);
        ctx.recordReturn("PiglinAi.isWearingGold", out);
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterNeutralItem() {
        Item existing = ForgeRegistries.ITEMS.getValue(NEUTRAL_ITEM_ID);
        if (ForgeRegistries.ITEMS.containsKey(NEUTRAL_ITEM_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item item = new Item(new Item.Properties()) {
                @Override
                public boolean makesPiglinsNeutral(ItemStack stack, LivingEntity wearer) {
                    return true;
                }
            };
            itemReg.register(NEUTRAL_ITEM_ID, item);
            return item;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
