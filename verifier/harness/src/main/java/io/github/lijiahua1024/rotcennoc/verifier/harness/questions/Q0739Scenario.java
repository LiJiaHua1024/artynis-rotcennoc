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
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.event.entity.living.LivingSwapItemsEvent;

/**
 * Q0739: {@code net/minecraft/world/entity/LivingEntity#m_21312_} (swapHandItems).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/LivingEntity.java.patch#37.1}:
 * firing {@link LivingSwapItemsEvent.Hands}, honoring cancellation, and applying modified stacks.
 */
public final class Q0739Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0739";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Pig pig = new Pig(EntityType.PIG, level);
        final String[] currentCase = new String[]{""};
        final boolean[] cancelEvent = new boolean[]{false};
        final boolean[] replaceItems = new boolean[]{false};
        final boolean[] eventFired = new boolean[]{false};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((LivingSwapItemsEvent.Hands event) -> {
                if (event.getEntity() != pig) {
                    return;
                }
                eventFired[0] = true;
                if (cancelEvent[0]) {
                    event.setCanceled(true);
                } else if (replaceItems[0]) {
                    event.setItemSwappedToMainHand(new ItemStack(Items.APPLE, 3));
                    event.setItemSwappedToOffHand(new ItemStack(Items.BREAD, 2));
                }
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("canceled", event.isCanceled());
                ev.add("toMainHand", NbtJson.itemStack(event.getItemSwappedToMainHand()));
                ev.add("toOffHand", NbtJson.itemStack(event.getItemSwappedToOffHand()));
                ctx.recordEvent("LivingSwapItemsEvent.Hands", ev);
            });

            runCase(pig, "swap_allowed", false, false, currentCase, cancelEvent, replaceItems, eventFired, ctx);
            runCase(pig, "swap_canceled", true, false, currentCase, cancelEvent, replaceItems, eventFired, ctx);
            runCase(pig, "swap_replaced", false, true, currentCase, cancelEvent, replaceItems, eventFired, ctx);
        } finally {
            pig.discard();
        }
    }

    private static void runCase(Pig pig, String caseName, boolean cancel, boolean replace,
                                String[] currentCase, boolean[] cancelEvent, boolean[] replaceItems,
                                boolean[] eventFired, ScenarioContext ctx) {
        currentCase[0] = caseName;
        cancelEvent[0] = cancel;
        replaceItems[0] = replace;
        eventFired[0] = false;

        pig.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_SWORD, 1));
        pig.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD, 1));
        pig.handleEntityEvent((byte) 55);

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("eventFired", eventFired[0]);
        out.add("mainHandAfter", NbtJson.itemStack(pig.getItemBySlot(EquipmentSlot.MAINHAND)));
        out.add("offHandAfter", NbtJson.itemStack(pig.getItemBySlot(EquipmentSlot.OFFHAND)));
        ctx.recordReturn("LivingEntity.swapHandItems", out);
    }
}
