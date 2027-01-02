package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestHooks;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.monster.Skeleton;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

import java.util.List;

/**
 * Q0857: {@code net/minecraft/world/entity/monster/AbstractSkeleton#m_6504_} (performRangedAttack).
 *
 * <p>Covers both changes in {@code patches/net/minecraft/world/entity/monster/AbstractSkeleton.java.patch#2}:
 * <ul>
 *   <li>#2.1: {@code ProjectileUtil.getWeaponHoldingHand(this, item -> item instanceof BowItem)}</li>
 *   <li>#2.2: {@code ((BowItem) mainHand.getItem()).customArrow(arrow)}</li>
 * </ul>
 */
public final class Q0857Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_BOW_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0857_custom_bow");

    @Override
    public String questionId() {
        return "Q0857";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        QuestionArena.clearArena(level);
        Item customBow = getOrRegisterCustomBow();
        Pig target = new Pig(EntityType.PIG, level);
        target.setPos(QuestionArena.ORIGIN.getX() + 6.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);

        final String[] currentCase = new String[]{""};
        try (QuestionArena.TestHookScope hooks = QuestionArena.testHooks(ctx, () -> currentCase[0])) {
            runCase(level, target, "custom_bow_main_vanilla_off", new ItemStack(customBow), new ItemStack(Items.BOW), currentCase, ctx);
            runCase(level, target, "custom_bow_offhand", new ItemStack(Items.STICK), new ItemStack(customBow), currentCase, ctx);
            runCase(level, target, "vanilla_bow_mainhand", new ItemStack(Items.BOW), ItemStack.EMPTY, currentCase, ctx);
        } finally {
            target.discard();
            for (AbstractArrow arrow : level.getEntitiesOfClass(AbstractArrow.class, QuestionArena.ARENA_BOX.inflate(10.0))) {
                arrow.discard();
            }
            QuestionArena.clearArena(level);
        }
    }

    private static void runCase(ServerLevel level, Pig target, String caseName, ItemStack main, ItemStack off,
                                String[] currentCase, ScenarioContext ctx) {
        currentCase[0] = caseName;
        Skeleton skeleton = new Skeleton(EntityType.SKELETON, level);
        skeleton.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
        skeleton.setItemInHand(InteractionHand.MAIN_HAND, main);
        skeleton.setItemInHand(InteractionHand.OFF_HAND, off);
        try {
            skeleton.performRangedAttack(target, 1.0f);
            List<AbstractArrow> arrows = level.getEntitiesOfClass(AbstractArrow.class, QuestionArena.ARENA_BOX.inflate(10.0));
            JsonObject out = new JsonObject();
            out.addProperty("case", caseName);
            out.addProperty("arrowCount", arrows.size());
            if (!arrows.isEmpty()) {
                out.addProperty("isCustomDamage", arrows.get(0).getBaseDamage() == 9.5D);
            }
            ctx.recordReturn("AbstractSkeleton.performRangedAttack", out);
        } finally {
            for (AbstractArrow arrow : level.getEntitiesOfClass(AbstractArrow.class, QuestionArena.ARENA_BOX.inflate(10.0))) {
                arrow.discard();
            }
            skeleton.discard();
        }
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterCustomBow() {
        Item existing = ForgeRegistries.ITEMS.getValue(CUSTOM_BOW_ID);
        if (ForgeRegistries.ITEMS.containsKey(CUSTOM_BOW_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item bow = new BowItem(new Item.Properties().stacksTo(1)) {
                @Override
                public AbstractArrow customArrow(AbstractArrow arrow) {
                    arrow.setBaseDamage(9.5D);
                    TestHooks.emit("Q0857.customArrow", "baseDamage", arrow.getBaseDamage());
                    return arrow;
                }
            };
            itemReg.register(CUSTOM_BOW_ID, bow);
            return bow;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
