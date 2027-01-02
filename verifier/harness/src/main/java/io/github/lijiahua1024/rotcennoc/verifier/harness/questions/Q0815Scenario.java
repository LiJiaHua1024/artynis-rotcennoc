package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.animal.Fox;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.event.entity.living.LivingDropsEvent;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Q0815: {@code net/minecraft/world/entity/animal/Fox#m_6668_} (dropAllDeathLoot).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/animal/Fox.java.patch#1.1}:
 * moves held-item drop into {@code dropEquipment()} so {@link LivingDropsEvent} captures it.
 */
public final class Q0815Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0815";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        clearItems(level);
        TestableFox fox = new TestableFox(level);
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((LivingDropsEvent event) -> {
                if (event.getEntity() != fox) {
                    return;
                }
                List<String> items = new ArrayList<>();
                for (ItemEntity entity : event.getDrops()) {
                    items.add(BuiltInRegistries.ITEM.getKey(entity.getItem().getItem()).toString());
                }
                Collections.sort(items);
                JsonArray arr = new JsonArray();
                for (String s : items) {
                    arr.add(s);
                }
                JsonObject data = new JsonObject();
                data.add("drops", arr);
                data.addProperty("hasEmerald", items.contains("minecraft:emerald"));
                ctx.recordEvent("LivingDropsEvent", data);
            });

            fox.setPos(QuestionArena.ORIGIN.getX() + 0.5D, QuestionArena.ORIGIN.getY(),
                    QuestionArena.ORIGIN.getZ() + 0.5D);
            fox.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.EMERALD, 1));
            fox.callDropAllDeathLoot(level.damageSources().generic());

            JsonObject out = new JsonObject();
            out.addProperty("mainHandEmptyAfter", fox.getItemBySlot(EquipmentSlot.MAINHAND).isEmpty());
            ctx.recordReturn("Fox.dropAllDeathLoot", out);
        } finally {
            fox.discard();
            clearItems(level);
        }
    }

    private static void clearItems(ServerLevel level) {
        for (ItemEntity item : level.getEntitiesOfClass(ItemEntity.class, QuestionArena.ARENA_BOX)) {
            item.discard();
        }
    }

    private static final class TestableFox extends Fox {
        TestableFox(ServerLevel level) {
            super(EntityType.FOX, level);
        }

        void callDropAllDeathLoot(DamageSource source) {
            this.dropAllDeathLoot(source);
        }
    }
}
