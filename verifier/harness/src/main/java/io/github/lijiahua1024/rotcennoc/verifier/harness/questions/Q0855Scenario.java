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
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

import java.util.UUID;

/**
 * Q0855: {@code net/minecraft/world/entity/item/ItemEntity#m_6469_} (hurt).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/item/ItemEntity.java.patch#9.1}:
 * invoking {@code ItemStack#onDestroyed(ItemEntity, DamageSource)} instead of the 1-arg overload.
 */
public final class Q0855Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_ITEM_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0855_custom_destroy_item");
    private static final UUID ITEM_UUID = UUID.fromString("00000000-0000-4000-8000-000000000855");
    private static final String TAG_KEY = "q0855_destroyed_by";

    @Override
    public String questionId() {
        return "Q0855";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item custom = getOrRegisterCustomItem();
        ItemEntity entity = new ItemEntity(
                level,
                QuestionArena.ORIGIN.getX() + 0.5,
                QuestionArena.ORIGIN.getY(),
                QuestionArena.ORIGIN.getZ() + 0.5,
                new ItemStack(custom)
        );
        entity.setUUID(ITEM_UUID);
        try {
            boolean hurt = entity.hurt(level.damageSources().cactus(), 10.0F);
            JsonObject out = new JsonObject();
            out.addProperty("hurt", hurt);
            out.addProperty("removed", entity.isRemoved());
            out.addProperty("destroyedBy", entity.getPersistentData().getString(TAG_KEY));
            ctx.recordReturn("ItemEntity.hurt", out);
        } finally {
            entity.discard();
        }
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
            Item custom = new Item(new Item.Properties()) {
                @Override
                public void onDestroyed(ItemEntity itemEntity) {
                    itemEntity.getPersistentData().putString(TAG_KEY, "one_arg");
                }

                @Override
                public void onDestroyed(ItemEntity itemEntity, DamageSource source) {
                    itemEntity.getPersistentData().putString(TAG_KEY, "two_arg:" + source.getMsgId());
                }
            };
            itemReg.register(CUSTOM_ITEM_ID, custom);
            return custom;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
