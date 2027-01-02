package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.SpawnEggItem;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1087: {@code net/minecraft/world/item/SpawnEggItem#m_43228_} (getType).
 *
 * <p>Covers both Forge edits in {@code patches/net/minecraft/world/item/SpawnEggItem.java.patch}:
 * <ul>
 *   <li>#3.1: {@code EntityType.byString(...).orElse(this.getDefaultType())}</li>
 *   <li>#3.2: fallback {@code return this.getDefaultType();}</li>
 * </ul>
 */
public final class Q1087Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_EGG_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1087_custom_spawn_egg");

    @Override
    public String questionId() {
        return "Q1087";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        SpawnEggItem customEgg = getOrRegisterCustomEgg();
        SpawnEggItem vanillaEgg = (SpawnEggItem) Items.COW_SPAWN_EGG;

        CompoundTag emptyTag = new CompoundTag();

        CompoundTag invalidIdTag = new CompoundTag();
        CompoundTag invalidEntityTag = new CompoundTag();
        invalidEntityTag.putString("id", "rotcennoc_testmod:q1087_nonexistent_entity");
        invalidIdTag.put("EntityTag", invalidEntityTag);

        CompoundTag validIdTag = new CompoundTag();
        CompoundTag validEntityTag = new CompoundTag();
        validEntityTag.putString("id", "minecraft:sheep");
        validIdTag.put("EntityTag", validEntityTag);

        // Catches #3.2 (null tag / missing EntityTag falls back to getDefaultType()).
        recordType(ctx, "custom_null_tag", customEgg.getType(null));
        recordType(ctx, "custom_empty_tag", customEgg.getType(emptyTag));

        // Catches #3.1 (unknown EntityTag.id falls back to getDefaultType()).
        recordType(ctx, "custom_invalid_entity_id", customEgg.getType(invalidIdTag));

        // Valid EntityTag.id overrides default.
        recordType(ctx, "custom_valid_entity_id", customEgg.getType(validIdTag));

        // Exercises SpawnEggItem#getDefaultType() base implementation for coverage.
        recordType(ctx, "vanilla_cow_null_tag", vanillaEgg.getType(null));
        recordType(ctx, "vanilla_cow_invalid_entity_id", vanillaEgg.getType(invalidIdTag));
    }

    private static void recordType(ScenarioContext ctx, String caseName, EntityType<?> type) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("isNull", type == null);
        out.addProperty("entityType", type == null ? "null" : BuiltInRegistries.ENTITY_TYPE.getKey(type).toString());
        ctx.recordReturn("SpawnEggItem.getType", out);
    }

    @SuppressWarnings("unchecked")
    private static SpawnEggItem getOrRegisterCustomEgg() {
        Item existing = ForgeRegistries.ITEMS.getValue(CUSTOM_EGG_ID);
        if (ForgeRegistries.ITEMS.containsKey(CUSTOM_EGG_ID) && existing instanceof SpawnEggItem egg) {
            return egg;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            SpawnEggItem custom = new SpawnEggItem(null, 0x112233, 0x445566, new Item.Properties()) {
                @Override
                protected EntityType<?> getDefaultType() {
                    return EntityType.PIG;
                }
            };
            itemReg.register(CUSTOM_EGG_ID, custom);
            return custom;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
