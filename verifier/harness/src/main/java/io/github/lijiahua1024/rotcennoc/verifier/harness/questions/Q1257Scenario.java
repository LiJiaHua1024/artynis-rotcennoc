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
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.Fox;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.vehicle.Minecart;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.PowderSnowBlock;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1257: {@code net/minecraft/world/level/block/PowderSnowBlock#m_154255_} (canEntityWalkOnPowderSnow).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/PowderSnowBlock.java.patch#1.1}:
 * {@code ((LivingEntity)entity).getItemBySlot(EquipmentSlot.FEET).canWalkOnPowderedSnow((LivingEntity)entity)}.
 */
public final class Q1257Scenario implements QuestionScenario {
    private static final ResourceLocation SNOW_BOOTS_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1257_snow_walker_boots");

    @Override
    public String questionId() {
        return "Q1257";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item customSnowBoots = getOrRegisterCustomBoots();
        Pig pig = new Pig(EntityType.PIG, level);
        Fox fox = new Fox(EntityType.FOX, level);
        Minecart cart = new Minecart(EntityType.MINECART, level);
        try {
            record(ctx, "fox_tag", PowderSnowBlock.canEntityWalkOnPowderSnow(fox));
            record(ctx, "non_living_minecart", PowderSnowBlock.canEntityWalkOnPowderSnow(cart));

            pig.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.IRON_BOOTS));
            record(ctx, "pig_iron_boots", PowderSnowBlock.canEntityWalkOnPowderSnow(pig));

            pig.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.LEATHER_BOOTS));
            record(ctx, "pig_leather_boots", PowderSnowBlock.canEntityWalkOnPowderSnow(pig));

            pig.setItemSlot(EquipmentSlot.FEET, new ItemStack(customSnowBoots));
            record(ctx, "pig_custom_snow_boots", PowderSnowBlock.canEntityWalkOnPowderSnow(pig));
        } finally {
            cart.discard();
            fox.discard();
            pig.discard();
        }
    }

    private static void record(ScenarioContext ctx, String caseName, boolean canWalk) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("canWalk", canWalk);
        ctx.recordReturn("PowderSnowBlock.canEntityWalkOnPowderSnow", out);
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterCustomBoots() {
        Item existing = ForgeRegistries.ITEMS.getValue(SNOW_BOOTS_ID);
        if (ForgeRegistries.ITEMS.containsKey(SNOW_BOOTS_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item item = new Item(new Item.Properties()) {
                @Override
                public boolean canWalkOnPowderedSnow(ItemStack stack, LivingEntity wearer) {
                    return true;
                }
            };
            itemReg.register(SNOW_BOOTS_ID, item);
            return item;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
