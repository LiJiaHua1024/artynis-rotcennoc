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
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q0852: {@code net/minecraft/world/entity/item/ItemEntity#m_32065_} (makeFakeItem).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/item/ItemEntity.java.patch#14.1}:
 * sets {@code age} to {@code getItem().getEntityLifespan(level) - 1} instead of hardcoded {@code 5999}.
 */
public final class Q0852Scenario implements QuestionScenario {
    private static final ResourceLocation LIFESPAN_ITEM_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0852_lifespan_item");

    @Override
    public String questionId() {
        return "Q0852";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item customItem = getOrRegisterLifespanItem();
        ItemEntity entity = new ItemEntity(level,
                QuestionArena.ORIGIN.getX() + 0.5D,
                QuestionArena.ORIGIN.getY(),
                QuestionArena.ORIGIN.getZ() + 0.5D,
                new ItemStack(customItem));
        try {
            entity.makeFakeItem();
            JsonObject out = new JsonObject();
            out.addProperty("age", entity.getAge());
            out.addProperty("hasPickUpDelay", entity.hasPickUpDelay());
            ctx.recordReturn("ItemEntity.makeFakeItem", out);
        } finally {
            entity.discard();
        }
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterLifespanItem() {
        Item existing = ForgeRegistries.ITEMS.getValue(LIFESPAN_ITEM_ID);
        if (ForgeRegistries.ITEMS.containsKey(LIFESPAN_ITEM_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item item = new Item(new Item.Properties()) {
                @Override
                public int getEntityLifespan(ItemStack stack, Level world) {
                    return 1234;
                }
            };
            itemReg.register(LIFESPAN_ITEM_ID, item);
            return item;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
