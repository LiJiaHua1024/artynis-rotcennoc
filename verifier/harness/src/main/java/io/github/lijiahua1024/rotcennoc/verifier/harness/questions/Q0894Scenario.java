package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.piglin.Piglin;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q0894: {@code net/minecraft/world/entity/monster/piglin/PiglinAi#m_34857_} (wantsToPickup).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/monster/piglin/PiglinAi.java.patch#2.1}:
 * {@code else if (stack.isPiglinCurrency())}.
 */
public final class Q0894Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_CURRENCY_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0894_piglin_currency");

    @Override
    public String questionId() {
        return "Q0894";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item customCurrency = getOrRegisterCustomCurrency();
        Piglin piglin = new Piglin(EntityType.PIGLIN, level);
        piglin.setCanPickUpLoot(true);
        // Hold a non-loved weapon so canReplaceCurrentItem returns false for customCurrency.
        piglin.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
        try {
            record(ctx, "custom_currency", piglin.wantsToPickUp(new ItemStack(customCurrency)));
            record(ctx, "gold_ingot", piglin.wantsToPickUp(new ItemStack(Items.GOLD_INGOT)));
            record(ctx, "dirt", piglin.wantsToPickUp(new ItemStack(Items.DIRT)));
        } finally {
            piglin.discard();
        }
    }

    private static void record(ScenarioContext ctx, String caseName, boolean wants) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("wantsToPickUp", wants);
        ctx.recordReturn("PiglinAi.wantsToPickup", out);
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterCustomCurrency() {
        Item existing = ForgeRegistries.ITEMS.getValue(CUSTOM_CURRENCY_ID);
        if (ForgeRegistries.ITEMS.containsKey(CUSTOM_CURRENCY_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item item = new Item(new Item.Properties()) {
                @Override
                public boolean isPiglinCurrency(ItemStack stack) {
                    return true;
                }
            };
            itemReg.register(CUSTOM_CURRENCY_ID, item);
            return item;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
