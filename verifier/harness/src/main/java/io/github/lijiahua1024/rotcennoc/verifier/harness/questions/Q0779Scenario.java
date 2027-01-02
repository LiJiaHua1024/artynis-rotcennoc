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
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.behavior.CrossbowAttack;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.NearestVisibleLivingEntities;
import net.minecraft.world.entity.monster.Pillager;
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
 * Q0779: {@code net/minecraft/world/entity/ai/behavior/CrossbowAttack#crossbowAttack}.
 *
 * <p>Covers both Forge edits in {@code CrossbowAttack.java.patch}:
 * <ul>
 *   <li>#3.1: using {@code ProjectileUtil.getWeaponHoldingHand(mob, item -> item instanceof CrossbowItem)} when starting charge</li>
 *   <li>#4.1: using the same predicate when firing and uncharging the crossbow</li>
 * </ul>
 */
public final class Q0779Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_CROSSBOW_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0779_custom_crossbow");

    @Override
    public String questionId() {
        return "Q0779";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item customCrossbow = getOrRegisterCustomCrossbow();
        Pillager pillager = new Pillager(EntityType.PILLAGER, level) {
            @Override
            public boolean canFireProjectileWeapon(ProjectileWeaponItem weapon) {
                return weapon instanceof CrossbowItem;
            }
        };
        Villager target = EntityType.VILLAGER.create(level);
        if (target == null) {
            throw new IllegalStateException("Failed to create villager for Q0779");
        }

        double x = QuestionArena.ORIGIN.getX() + 0.5;
        double y = QuestionArena.ORIGIN.getY();
        double z = QuestionArena.ORIGIN.getZ() + 0.5;
        pillager.setPos(x, y, z);
        target.setPos(x + 4.0, y, z);
        pillager.setNoAi(true);
        target.setNoAi(true);
        pillager.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(customCrossbow));
        pillager.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.ARROW, 16));

        try {
            level.addFreshEntity(pillager);
            level.addFreshEntity(target);
            pillager.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);
            pillager.getBrain().setMemory(MemoryModuleType.NEAREST_VISIBLE_LIVING_ENTITIES,
                    new NearestVisibleLivingEntities(pillager, List.of(target)));

            CrossbowAttack<Pillager, LivingEntity> behavior = new CrossbowAttack<>();
            long baseTime = level.getGameTime();
            boolean started = behavior.tryStart(level, pillager, baseTime);
            String usedHandAfterStart = pillager.isUsingItem() ? pillager.getUsedItemHand().name() : "NOT_USING";

            boolean seenCharged = false;
            boolean seenDischarged = false;
            for (int tick = 1; tick < 120; tick++) {
                pillager.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);
                pillager.getBrain().setMemory(MemoryModuleType.NEAREST_VISIBLE_LIVING_ENTITIES,
                        new NearestVisibleLivingEntities(pillager, List.of(target)));
                behavior.tickOrStop(level, pillager, baseTime + tick);
                boolean chargedNow = CrossbowItem.isCharged(pillager.getMainHandItem());
                if (chargedNow) {
                    seenCharged = true;
                } else if (seenCharged) {
                    seenDischarged = true;
                    break;
                }
                pillager.tick();
            }

            JsonObject out = new JsonObject();
            out.addProperty("started", started);
            out.addProperty("usedHandAfterStart", usedHandAfterStart);
            out.addProperty("seenCharged", seenCharged);
            out.addProperty("seenDischarged", seenDischarged);
            out.addProperty("mainHandChargedAtEnd", CrossbowItem.isCharged(pillager.getMainHandItem()));
            ctx.recordReturn("CrossbowAttack.crossbowAttack", out);
        } finally {
            pillager.discard();
            target.discard();
        }
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterCustomCrossbow() {
        Item existing = ForgeRegistries.ITEMS.getValue(CUSTOM_CROSSBOW_ID);
        if (ForgeRegistries.ITEMS.containsKey(CUSTOM_CROSSBOW_ID) && existing instanceof CrossbowItem) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            CrossbowItem custom = new CrossbowItem(new Item.Properties().stacksTo(1));
            itemReg.register(CUSTOM_CROSSBOW_ID, custom);
            return custom;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
