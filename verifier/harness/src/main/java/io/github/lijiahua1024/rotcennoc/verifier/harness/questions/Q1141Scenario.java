package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestHooks;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1141: {@code net/minecraft/world/item/trading/MerchantOffer#m_45365_} (isRequiredItem).
 *
 * <p>Covers {@code patches/net/minecraft/world/item/trading/MerchantOffer.java.patch#2.1}:
 * checks stack-aware {@code item.isDamageable(stack)} instead of {@code item.canBeDepleted()}.
 */
public final class Q1141Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_DAMAGEABLE_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1141_damageable_item");

    @Override
    public String questionId() {
        return "Q1141";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item customItem = getOrRegisterCustomItem();
        final String[] currentCase = new String[]{""};
        try (QuestionArena.TestHookScope hooks = QuestionArena.testHooks(ctx, () -> currentCase[0])) {
            // Case 1: custom item with maxDamage=0 (canBeDepleted=false) but isDamageable(stack)=true.
            // Required stack expects {Damage:0}; Forge calls setDamageValue(0) on the copy so it matches.
            currentCase[0] = "custom_damageable_match";
            ItemStack required = new ItemStack(customItem, 1);
            CompoundTag reqTag = new CompoundTag();
            reqTag.putInt("Damage", 0);
            required.setTag(reqTag);
            MerchantOffer customOffer = new MerchantOffer(required, new ItemStack(Items.EMERALD), 1, 1, 0.05F);
            record(ctx, currentCase[0], customOffer.satisfiedBy(new ItemStack(customItem, 1), ItemStack.EMPTY));

            // Case 2: empty input stack (early return branch).
            currentCase[0] = "empty_input";
            record(ctx, currentCase[0], customOffer.satisfiedBy(ItemStack.EMPTY, ItemStack.EMPTY));

            // Case 3: vanilla damageable item.
            currentCase[0] = "vanilla_sword";
            MerchantOffer swordOffer = new MerchantOffer(new ItemStack(Items.IRON_SWORD), new ItemStack(Items.EMERALD), 1, 1, 0.05F);
            record(ctx, currentCase[0], swordOffer.satisfiedBy(new ItemStack(Items.IRON_SWORD), ItemStack.EMPTY));
        }
    }

    private static void record(ScenarioContext ctx, String caseName, boolean satisfied) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("satisfied", satisfied);
        ctx.recordReturn("MerchantOffer.isRequiredItem", out);
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterCustomItem() {
        Item existing = ForgeRegistries.ITEMS.getValue(CUSTOM_DAMAGEABLE_ID);
        if (ForgeRegistries.ITEMS.containsKey(CUSTOM_DAMAGEABLE_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item item = new Item(new Item.Properties()) {
                @Override
                public boolean isDamageable(ItemStack stack) {
                    TestHooks.emit("Q1141.isDamageable", "called", true);
                    return true;
                }
            };
            itemReg.register(CUSTOM_DAMAGEABLE_ID, item);
            return item;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
