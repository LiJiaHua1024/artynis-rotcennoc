package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.piglin.Piglin;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

import java.util.List;

/**
 * Q0895: {@code net/minecraft/world/entity/monster/piglin/PiglinAi#stopHoldingOffHandItem}.
 *
 * <p>Covers {@code PiglinAi.java.patch#1.1}: using {@code itemstack.isPiglinCurrency()} instead
 * of {@code isBarterCurrency(itemstack)}.
 */
public final class Q0895Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_CURRENCY_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0895_piglin_currency");

    @Override
    public String questionId() {
        return "Q0895";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item customCurrency = getOrRegisterCustomCurrency();
        BlockPos pos = QuestionArena.ORIGIN;
        Piglin piglin = EntityType.PIGLIN.create(level);
        if (piglin == null) {
            throw new IllegalStateException("Failed to create Piglin for Q0895");
        }
        try {
            cleanupItems(level, pos);
            piglin.setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
            piglin.setBaby(false);
            piglin.setImmuneToZombification(true);
            piglin.getRandom().setSeed(895001L);
            level.getRandom().setSeed(895001L);
            piglin.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(customCurrency));
            // Trigger StopHoldingItemIfNoLongerAdmiring -> PiglinAi.stopHoldingOffHandItem(piglin, true).
            piglin.getBrain().eraseMemory(MemoryModuleType.ADMIRING_ITEM);
            for (int i = 0; i < 6; i++) {
                piglin.tick();
                if (piglin.getItemInHand(InteractionHand.OFF_HAND).isEmpty()) {
                    break;
                }
            }

            List<ItemEntity> drops = level.getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(8.0));
            int droppedCustom = 0;
            int droppedOther = 0;
            for (ItemEntity item : drops) {
                if (item.getItem().is(customCurrency)) {
                    droppedCustom += item.getItem().getCount();
                } else {
                    droppedOther += item.getItem().getCount();
                }
            }

            JsonObject out = new JsonObject();
            out.addProperty("offhandEmpty", piglin.getItemInHand(InteractionHand.OFF_HAND).isEmpty());
            out.addProperty("droppedCustom", droppedCustom);
            out.addProperty("droppedOtherPositive", droppedOther > 0);
            ctx.recordReturn("PiglinAi.stopHoldingOffHandItem", out);
        } finally {
            piglin.discard();
            cleanupItems(level, pos);
        }
    }

    private static void cleanupItems(ServerLevel level, BlockPos pos) {
        List<ItemEntity> drops = level.getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(8.0));
        for (ItemEntity item : drops) {
            item.discard();
        }
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterCustomCurrency() {
        Item existing = ForgeRegistries.ITEMS.getValue(CUSTOM_CURRENCY_ID);
        if (ForgeRegistries.ITEMS.containsKey(CUSTOM_CURRENCY_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item custom = new Item(new Item.Properties()) {
                @Override
                public boolean isPiglinCurrency(ItemStack stack) {
                    return true;
                }
            };
            itemReg.register(CUSTOM_CURRENCY_ID, custom);
            return custom;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
