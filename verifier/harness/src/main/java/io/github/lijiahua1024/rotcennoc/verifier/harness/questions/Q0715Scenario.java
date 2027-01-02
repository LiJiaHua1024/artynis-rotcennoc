package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.common.util.LazyOptional;
import net.minecraftforge.event.entity.living.LivingMakeBrainEvent;
import net.minecraftforge.items.IItemHandler;

/**
 * Q0715: {@code net/minecraft/world/entity/LivingEntity#<init>}.
 *
 * <p>Covers both Forge edits in {@code LivingEntity.java.patch}:
 * <ul>
 *   <li>#2.1: {@code this.brain = ForgeHooks.onLivingMakeBrain(this, this.makeBrain(dyn), dyn);}</li>
 *   <li>#63.1: initializing {@code handlers = EntityEquipmentInvWrapper.create(this)} for {@link ForgeCapabilities#ITEM_HANDLER}</li>
 * </ul>
 */
public final class Q0715Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0715";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        final String[] currentCase = new String[]{""};
        final boolean[] active = new boolean[]{true};

        Pig pig = null;
        Villager villager = null;
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((LivingMakeBrainEvent event) -> {
                if (!active[0]) {
                    return;
                }
                JsonObject data = new JsonObject();
                data.addProperty("case", currentCase[0]);
                data.addProperty("entityType", BuiltInRegistries.ENTITY_TYPE.getKey(event.getEntity().getType()).toString());
                ctx.recordEvent("LivingMakeBrainEvent", data);
            });

            currentCase[0] = "construct_pig";
            pig = new Pig(EntityType.PIG, level);

            currentCase[0] = "construct_villager";
            villager = new Villager(EntityType.VILLAGER, level);

            pig.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.CARROT, 3));
            pig.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET, 1));

            recordCap(ctx, "pig_null_side", pig.getCapability(ForgeCapabilities.ITEM_HANDLER, null));
            recordCap(ctx, "pig_vertical_side", pig.getCapability(ForgeCapabilities.ITEM_HANDLER, Direction.UP));
            recordCap(ctx, "pig_horizontal_side", pig.getCapability(ForgeCapabilities.ITEM_HANDLER, Direction.NORTH));

            pig.invalidateCaps();
            recordCap(ctx, "pig_after_invalidate", pig.getCapability(ForgeCapabilities.ITEM_HANDLER, null));

            pig.reviveCaps();
            recordCap(ctx, "pig_after_revive", pig.getCapability(ForgeCapabilities.ITEM_HANDLER, null));
        } finally {
            active[0] = false;
            if (pig != null) {
                pig.discard();
            }
            if (villager != null) {
                villager.discard();
            }
        }
    }

    private static void recordCap(ScenarioContext ctx, String caseName, LazyOptional<IItemHandler> cap) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("present", cap.isPresent());
        cap.ifPresent(handler -> {
            out.addProperty("slots", handler.getSlots());
            com.google.gson.JsonArray items = new com.google.gson.JsonArray();
            for (int i = 0; i < handler.getSlots(); i++) {
                ItemStack stack = handler.getStackInSlot(i);
                JsonObject slot = new JsonObject();
                slot.addProperty("slot", i);
                slot.addProperty("item", BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
                slot.addProperty("count", stack.getCount());
                items.add(slot);
            }
            out.add("items", items);
        });
        ctx.recordReturn("LivingEntity.init", out);
    }
}
