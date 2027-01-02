package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.event.entity.living.LivingEquipmentChangeEvent;

import java.util.function.Consumer;

/**
 * Q0740: {@code net/minecraft/world/entity/LivingEntity#m_21319_} (collectEquipmentChanges).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/LivingEntity.java.patch#45.1}:
 * posts {@link LivingEquipmentChangeEvent} when an equipment slot changes.
 */
public final class Q0740Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0740";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Zombie zombie = new Zombie(EntityType.ZOMBIE, level);
        zombie.setPos(QuestionArena.ORIGIN.getX() + 0.5D, QuestionArena.ORIGIN.getY(),
                QuestionArena.ORIGIN.getZ() + 0.5D);
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((Consumer<LivingEquipmentChangeEvent>) event -> {
                if (event.getEntity() == zombie) {
                    JsonObject ev = new JsonObject();
                    ev.addProperty("slot", event.getSlot().getName());
                    ev.add("from", NbtJson.itemStack(event.getFrom()));
                    ev.add("to", NbtJson.itemStack(event.getTo()));
                    ctx.recordEvent("LivingEquipmentChangeEvent", ev);
                }
            });

            zombie.tick();
            zombie.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.STICK));
            zombie.tick();
            zombie.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
            zombie.tick();
            JsonObject out = new JsonObject();
            out.addProperty("done", true);
            ctx.recordReturn("LivingEntity.collectEquipmentChanges", out);
        } finally {
            zombie.discard();
        }
    }
}
