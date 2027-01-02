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
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.monster.Illusioner;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Q0867: {@code net/minecraft/world/entity/monster/Illusioner#m_6504_} (performRangedAttack).
 *
 * <p>Covers both Forge edits in {@code patches/net/minecraft/world/entity/monster/Illusioner.java.patch}:
 * {@code #1.1} ({@code getWeaponHoldingHand}) and {@code #1.2} ({@code BowItem#customArrow}).
 */
public final class Q0867Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_BOW_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0867_custom_bow");
    private static final UUID ILLUSIONER_UUID = UUID.fromString("00000000-0000-4000-8000-000000000867");
    private static final UUID TARGET_UUID = UUID.fromString("00000000-0000-4000-8000-000000000868");

    @Override
    public String questionId() {
        return "Q0867";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item customBow = getOrRegisterCustomBow();
        Illusioner illusioner = new Illusioner(EntityType.ILLUSIONER, level);
        illusioner.setUUID(ILLUSIONER_UUID);
        illusioner.setNoAi(true);
        illusioner.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);

        Pig target = new Pig(EntityType.PIG, level);
        target.setUUID(TARGET_UUID);
        target.setNoAi(true);
        target.setPos(QuestionArena.ORIGIN.getX() + 5.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);

        List<Entity> arrows = new ArrayList<>();
        final String[] currentCase = new String[]{""};
        final double[] lastDamage = new double[]{-1.0D};
        final String[] lastArrowType = new String[]{"none"};
        final boolean[] sawArrow = new boolean[]{false};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((EntityJoinLevelEvent event) -> {
                if (currentCase[0].isEmpty() || !(event.getEntity() instanceof AbstractArrow arrow)) {
                    return;
                }
                if (arrow.getOwner() == illusioner) {
                    arrows.add(arrow);
                    sawArrow[0] = true;
                    lastDamage[0] = arrow.getBaseDamage();
                    lastArrowType[0] = BuiltInRegistries.ENTITY_TYPE.getKey(arrow.getType()).toString();
                }
            });

            runCase(ctx, illusioner, target, currentCase, sawArrow, lastDamage, lastArrowType,
                    "custom_bow_main_hand", new ItemStack(customBow), ItemStack.EMPTY);
            runCase(ctx, illusioner, target, currentCase, sawArrow, lastDamage, lastArrowType,
                    "custom_bow_off_hand_spectral", new ItemStack(Items.SPECTRAL_ARROW), new ItemStack(customBow));
            runCase(ctx, illusioner, target, currentCase, sawArrow, lastDamage, lastArrowType,
                    "vanilla_bow_main_hand", new ItemStack(Items.BOW), ItemStack.EMPTY);
            runCase(ctx, illusioner, target, currentCase, sawArrow, lastDamage, lastArrowType,
                    "no_bow_stick", new ItemStack(Items.STICK), ItemStack.EMPTY);
        } finally {
            for (Entity e : arrows) {
                e.discard();
            }
            illusioner.discard();
            target.discard();
        }
    }

    private static void runCase(ScenarioContext ctx, Illusioner illusioner, Pig target,
                                String[] currentCase, boolean[] sawArrow,
                                double[] lastDamage, String[] lastArrowType,
                                String caseName, ItemStack mainHand, ItemStack offHand) {
        illusioner.setItemSlot(EquipmentSlot.MAINHAND, mainHand);
        illusioner.setItemSlot(EquipmentSlot.OFFHAND, offHand);
        sawArrow[0] = false;
        lastDamage[0] = -1.0D;
        lastArrowType[0] = "none";
        currentCase[0] = caseName;
        illusioner.performRangedAttack(target, 1.0F);
        currentCase[0] = "";

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("sawArrow", sawArrow[0]);
        out.addProperty("isCustomDamage", lastDamage[0] == 7.5D);
        out.addProperty("arrowType", lastArrowType[0]);
        ctx.recordReturn("Illusioner.performRangedAttack", out);
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterCustomBow() {
        Item existing = ForgeRegistries.ITEMS.getValue(CUSTOM_BOW_ID);
        if (ForgeRegistries.ITEMS.containsKey(CUSTOM_BOW_ID) && existing instanceof BowItem) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item custom = new BowItem(new Item.Properties().stacksTo(1)) {
                @Override
                public Predicate<ItemStack> getAllSupportedProjectiles() {
                    return stack -> stack.is(Items.SPECTRAL_ARROW);
                }

                @Override
                public AbstractArrow customArrow(AbstractArrow arrow) {
                    arrow.setBaseDamage(7.5D);
                    return arrow;
                }
            };
            itemReg.register(CUSTOM_BOW_ID, custom);
            return custom;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
