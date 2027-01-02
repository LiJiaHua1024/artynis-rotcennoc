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
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.behavior.CrossbowAttack;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.NearestVisibleLivingEntities;
import net.minecraft.world.entity.monster.piglin.Piglin;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ProjectileWeaponItem;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

import java.util.List;

/**
 * Q0780: {@code net/minecraft/world/entity/ai/behavior/CrossbowAttack#m_6114_} (checkExtraStartConditions).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/ai/behavior/CrossbowAttack.java.patch#1.1}:
 * {@code mob.isHolding(is -> is.getItem() instanceof CrossbowItem)}.
 */
public final class Q0780Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_CROSSBOW_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0780_custom_crossbow");

    @Override
    public String questionId() {
        return "Q0780";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        QuestionArena.clearArena(level);
        Item customCrossbow = getOrRegisterCustomCrossbow();
        ExposedCrossbowAttack behavior = new ExposedCrossbowAttack();

        runCase(level, behavior, "custom_crossbow", new ItemStack(customCrossbow), true, 3.0, ctx);
        runCase(level, behavior, "vanilla_crossbow", new ItemStack(Items.CROSSBOW), true, 3.0, ctx);
        runCase(level, behavior, "stick", new ItemStack(Items.STICK), true, 3.0, ctx);
        runCase(level, behavior, "out_of_sight", new ItemStack(Items.CROSSBOW), false, 3.0, ctx);
        runCase(level, behavior, "out_of_range", new ItemStack(Items.CROSSBOW), true, 30.0, ctx);
    }

    private static void runCase(ServerLevel level, ExposedCrossbowAttack behavior, String caseName,
                                ItemStack weapon, boolean visible, double distance, ScenarioContext ctx) {
        Piglin mob = new Piglin(EntityType.PIGLIN, level) {
            @Override
            public boolean canFireProjectileWeapon(ProjectileWeaponItem weapon) {
                return weapon instanceof CrossbowItem;
            }
        };
        Villager target = new Villager(EntityType.VILLAGER, level);
        try {
            mob.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(),
                    QuestionArena.ORIGIN.getZ() + 0.5);
            target.setPos(QuestionArena.ORIGIN.getX() + 0.5 + distance, QuestionArena.ORIGIN.getY(),
                    QuestionArena.ORIGIN.getZ() + 0.5);
            mob.setItemInHand(InteractionHand.MAIN_HAND, weapon);
            mob.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);
            mob.getBrain().setMemory(MemoryModuleType.NEAREST_VISIBLE_LIVING_ENTITIES,
                    visible ? new NearestVisibleLivingEntities(mob, List.of(target))
                            : NearestVisibleLivingEntities.empty());

            boolean canStart = behavior.check(level, mob);
            JsonObject out = new JsonObject();
            out.addProperty("case", caseName);
            out.addProperty("canStart", canStart);
            ctx.recordReturn("CrossbowAttack.checkExtraStartConditions", out);
        } finally {
            mob.discard();
            target.discard();
        }
    }

    private static final class ExposedCrossbowAttack extends CrossbowAttack<Piglin, net.minecraft.world.entity.LivingEntity> {
        boolean check(ServerLevel level, Piglin mob) {
            return this.checkExtraStartConditions(level, mob);
        }
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterCustomCrossbow() {
        Item existing = ForgeRegistries.ITEMS.getValue(CUSTOM_CROSSBOW_ID);
        if (ForgeRegistries.ITEMS.containsKey(CUSTOM_CROSSBOW_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item item = new CrossbowItem(new Item.Properties().stacksTo(1));
            itemReg.register(CUSTOM_CROSSBOW_ID, item);
            return item;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
