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
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

import java.util.UUID;
import java.util.function.Consumer;

/**
 * Q1058: {@code net/minecraft/world/item/ItemStack#m_41622_} (hurtAndBreak).
 *
 * <p>Covers {@code ItemStack.java.patch#10.1}: replacing {@code amount} with
 * {@code this.getItem().damageItem(this, amount, entity, onBroken)}.
 */
public final class Q1058Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_ITEM_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1058_damage_item_hook");
    private static final UUID PIG_UUID = UUID.fromString("00000000-0000-4000-8000-000000001058");

    @Override
    public String questionId() {
        return "Q1058";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item custom = getOrRegisterCustomItem();
        Pig pig = EntityType.PIG.create(level);
        pig.setUUID(PIG_UUID);
        pig.setNoAi(true);
        level.addFreshEntity(pig);

        try {
            ItemStack tripled = new ItemStack(custom);
            final boolean[] broken1 = new boolean[]{false};
            tripled.hurtAndBreak(5, pig, p -> broken1[0] = true);
            recordCase(ctx, "custom_triple", tripled.getDamageValue(), broken1[0]);

            ItemStack zeroed = new ItemStack(custom);
            zeroed.getOrCreateTag().putBoolean("zero", true);
            final boolean[] broken2 = new boolean[]{false};
            zeroed.hurtAndBreak(5, pig, p -> broken2[0] = true);
            recordCase(ctx, "custom_zero", zeroed.getDamageValue(), broken2[0]);

            ItemStack vanilla = new ItemStack(Items.IRON_PICKAXE);
            final boolean[] broken3 = new boolean[]{false};
            vanilla.hurtAndBreak(5, pig, p -> broken3[0] = true);
            recordCase(ctx, "vanilla_pickaxe", vanilla.getDamageValue(), broken3[0]);
        } finally {
            pig.discard();
        }
    }

    private static void recordCase(ScenarioContext ctx, String caseName, int damageAfter, boolean broken) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("damageAfter", damageAfter);
        out.addProperty("broken", broken);
        ctx.recordReturn("ItemStack.hurtAndBreak", out);
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterCustomItem() {
        Item existing = ForgeRegistries.ITEMS.getValue(CUSTOM_ITEM_ID);
        if (ForgeRegistries.ITEMS.containsKey(CUSTOM_ITEM_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item item = new Item(new Item.Properties().durability(100)) {
                @Override
                public <T extends LivingEntity> int damageItem(ItemStack stack, int amount, T entity,
                                                               Consumer<T> onBroken) {
                    if (stack.hasTag() && stack.getTag().getBoolean("zero")) {
                        return 0;
                    }
                    return amount * 3;
                }
            };
            itemReg.register(CUSTOM_ITEM_ID, item);
            return item;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
