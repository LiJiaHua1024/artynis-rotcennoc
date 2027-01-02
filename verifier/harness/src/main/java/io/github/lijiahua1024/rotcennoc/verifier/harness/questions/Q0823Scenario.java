package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Ocelot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraftforge.event.entity.living.AnimalTameEvent;

/**
 * Q0823: {@code net/minecraft/world/entity/animal/Ocelot#m_6071_} (mobInteract).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/animal/Ocelot.java.patch#1.1}:
 * {@code !ForgeEventFactory.onAnimalTame(this, player)} gate when trusting an ocelot.
 */
public final class Q0823Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0823";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        QuestionArena.clearArena(level);
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0823Player", QuestionArena.ORIGIN.offset(1, 0, 0), GameType.CREATIVE, ctx);
        level.addNewPlayer(player);
        try {
            runCase(level, player, "allow_tame", false, ctx);
            runCase(level, player, "cancel_tame", true, ctx);
            runCase(level, player, "non_food", false, ctx);
        } finally {
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            level.removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
            QuestionArena.clearArena(level);
        }
    }

    private static void runCase(ServerLevel level, ServerPlayer player, String caseName,
                                boolean cancelEvent, ScenarioContext ctx) {
        Ocelot ocelot = new Ocelot(EntityType.OCELOT, level);
        ocelot.setNoGravity(true);
        ocelot.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
        level.addFreshEntity(ocelot);
        player.setPos(QuestionArena.ORIGIN.getX() + 1.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);

        ItemStack held = "non_food".equals(caseName) ? new ItemStack(Items.STICK) : new ItemStack(Items.COD);
        player.setItemInHand(InteractionHand.MAIN_HAND, held);

        final boolean[] eventFired = new boolean[]{false};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((AnimalTameEvent e) -> {
                if (e.getAnimal() == ocelot) {
                    eventFired[0] = true;
                    if (cancelEvent) {
                        e.setCanceled(true);
                    }
                }
            });

            // Start TemptGoal when holding food.
            if (!"non_food".equals(caseName)) {
                for (int i = 0; i < 6; i++) {
                    ocelot.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(),
                            QuestionArena.ORIGIN.getZ() + 0.5);
                    ocelot.tick();
                }
            }

            if ("non_food".equals(caseName)) {
                ocelot.mobInteract(player, InteractionHand.MAIN_HAND);
            } else {
                // Retry deterministically until the 1/3 roll triggers (never record the random attempt count).
                for (int i = 0; i < 200; i++) {
                    player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.COD));
                    ocelot.mobInteract(player, InteractionHand.MAIN_HAND);
                    if (isTrusting(ocelot) || (cancelEvent && eventFired[0])) {
                        break;
                    }
                }
            }

            JsonObject out = new JsonObject();
            out.addProperty("case", caseName);
            out.addProperty("eventFired", eventFired[0]);
            out.addProperty("isTrusting", isTrusting(ocelot));
            ctx.recordReturn("Ocelot.mobInteract", out);
        } finally {
            ocelot.discard();
        }
    }

    private static boolean isTrusting(Ocelot ocelot) {
        return ocelot.saveWithoutId(new CompoundTag()).getBoolean("Trusting");
    }
}
