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
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.animal.horse.Horse;
import net.minecraft.world.item.HorseArmorItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q0838: {@code net/minecraft/world/entity/animal/horse/Horse#playGallopSound}.
 *
 * <p>Covers {@code Horse.java.patch#1.1}: calling {@code stack.onHorseArmorTick(level(), this)}
 * when the horse wears armor.
 */
public final class Q0838Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_ARMOR_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0838_ticking_horse_armor");

    @Override
    public String questionId() {
        return "Q0838";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        final int[] tickCalls = new int[]{0};
        Item customArmor = getOrRegisterCustomArmor(tickCalls);

        Horse armored = new Horse(EntityType.HORSE, level) {
            @Override
            protected void playGallopSound(SoundType soundType) {
                super.playGallopSound(soundType);
            }
        };
        Horse bare = EntityType.HORSE.create(level);
        if (bare == null) {
            throw new IllegalStateException("Failed to create horse for Q0838");
        }

        try {
            armored.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
            armored.setOnGround(true);
            armored.getSlot(401).set(new ItemStack(customArmor));
            tickCalls[0] = 0;
            armored.move(MoverType.SELF, new Vec3(2.0, 0.0, 0.0));
            JsonObject armoredOut = new JsonObject();
            armoredOut.addProperty("case", "with_custom_horse_armor");
            armoredOut.addProperty("armorTickCalled", tickCalls[0] > 0);
            ctx.recordReturn("Horse.playGallopSound", armoredOut);

            bare.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
            bare.setOnGround(true);
            tickCalls[0] = 0;
            bare.move(MoverType.SELF, new Vec3(2.0, 0.0, 0.0));
            JsonObject bareOut = new JsonObject();
            bareOut.addProperty("case", "without_horse_armor");
            bareOut.addProperty("armorTickCalled", tickCalls[0] > 0);
            ctx.recordReturn("Horse.playGallopSound", bareOut);
        } finally {
            armored.discard();
            bare.discard();
        }
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterCustomArmor(int[] tickCalls) {
        Item existing = ForgeRegistries.ITEMS.getValue(CUSTOM_ARMOR_ID);
        if (ForgeRegistries.ITEMS.containsKey(CUSTOM_ARMOR_ID) && existing instanceof HorseArmorItem) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            HorseArmorItem custom = new HorseArmorItem(3, "iron", new Item.Properties().stacksTo(1)) {
                @Override
                public void onHorseArmorTick(ItemStack stack, Level level, Mob horse) {
                    tickCalls[0]++;
                }
            };
            itemReg.register(CUSTOM_ARMOR_ID, custom);
            return custom;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
