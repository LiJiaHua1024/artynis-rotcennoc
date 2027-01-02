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
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.SpawnEggItem;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1085: {@code net/minecraft/world/item/SpawnEggItem#<init>}.
 *
 * <p>Covers {@code patches/net/minecraft/world/item/SpawnEggItem.java.patch#1.2}:
 * {@code if (type != null) BY_ID.put(type, this);}.
 */
public final class Q1085Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1085";
    }

    @SuppressWarnings({"unchecked", "deprecation"})
    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            // Case 1 (notTaken branch): null EntityType must NOT be inserted into BY_ID.
            SpawnEggItem nullBefore = SpawnEggItem.byId(null);
            SpawnEggItem nullEgg = new SpawnEggItem(null, 0x111111, 0x222222, new Item.Properties());
            itemReg.register(nextUnusedId("q1085_null_egg_"), nullEgg);
            SpawnEggItem nullAfter = SpawnEggItem.byId(null);

            JsonObject nullOut = new JsonObject();
            nullOut.addProperty("case", "null_type");
            nullOut.addProperty("beforeIsNull", nullBefore == null);
            nullOut.addProperty("afterIsNull", nullAfter == null);
            nullOut.addProperty("registeredUnderNull", nullAfter == nullEgg);
            ctx.recordReturn("SpawnEggItem.<init>", nullOut);

            // Case 2 (taken branch): non-null EntityType IS inserted into BY_ID.
            EntityType<Pig> dummyType = getOrRegisterDummyEntityType();
            SpawnEggItem dummyEgg = new SpawnEggItem(dummyType, 0x333333, 0x444444, new Item.Properties());
            itemReg.register(nextUnusedId("q1085_dummy_egg_"), dummyEgg);

            JsonObject dummyOut = new JsonObject();
            dummyOut.addProperty("case", "non_null_type");
            dummyOut.addProperty("registeredMatches", SpawnEggItem.byId(dummyType) == dummyEgg);
            ctx.recordReturn("SpawnEggItem.<init>", dummyOut);
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }

    @SuppressWarnings("unchecked")
    private static EntityType<Pig> getOrRegisterDummyEntityType() {
        ResourceLocation id = new ResourceLocation(TestMod.MOD_ID, "q1085_dummy_entity");
        EntityType<?> existing = ForgeRegistries.ENTITY_TYPES.getValue(id);
        if (ForgeRegistries.ENTITY_TYPES.containsKey(id) && existing != null) {
            return (EntityType<Pig>) existing;
        }
        ForgeRegistry<EntityType<?>> entReg = (ForgeRegistry<EntityType<?>>) ForgeRegistries.ENTITY_TYPES;
        MappedRegistry<?> builtinEnts = (MappedRegistry<?>) (Object) BuiltInRegistries.ENTITY_TYPE;
        builtinEnts.unfreeze();
        entReg.unfreeze();
        try {
            EntityType<Pig> type = EntityType.Builder.<Pig>of(Pig::new, MobCategory.MISC)
                    .noSave()
                    .build(id.toString());
            entReg.register(id, type);
            return type;
        } finally {
            entReg.freeze();
            builtinEnts.freeze();
        }
    }

    private static ResourceLocation nextUnusedId(String prefix) {
        int i = 0;
        while (true) {
            ResourceLocation id = new ResourceLocation(TestMod.MOD_ID, prefix + i);
            if (!ForgeRegistries.ITEMS.containsKey(id)) {
                return id;
            }
            i++;
        }
    }
}
