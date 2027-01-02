package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Parrot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraftforge.event.entity.living.AnimalTameEvent;

/**
 * Q0824: {@code net/minecraft/world/entity/animal/Parrot#m_6071_} (mobInteract).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/animal/Parrot.java.patch#1.1}:
 * checking {@code !ForgeEventFactory.onAnimalTame(this, player)} when taming a parrot.
 */
public final class Q0824Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0824";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0824Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        final boolean[] cancelEvent = new boolean[]{false};
        final Parrot[] activeParrot = new Parrot[]{null};
        final int[] eventCount = new int[]{0};
        final String[] currentCase = new String[]{""};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((AnimalTameEvent event) -> {
                if (activeParrot[0] == null || event.getAnimal() != activeParrot[0]) {
                    return;
                }
                eventCount[0]++;
                if (cancelEvent[0]) {
                    event.setCanceled(true);
                }
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("canceled", event.isCanceled());
                ctx.recordEvent("AnimalTameEvent", ev);
            });

            runCase(ctx, level, player, activeParrot, cancelEvent, eventCount, currentCase, "cancel_tame", true);
            runCase(ctx, level, player, activeParrot, cancelEvent, eventCount, currentCase, "allow_tame", false);
        } finally {
            player.getInventory().clearContent();
        }
    }

    private static void runCase(ScenarioContext ctx, ServerLevel level, ServerPlayer player,
                                Parrot[] activeParrot, boolean[] cancelEvent, int[] eventCount,
                                String[] currentCase, String caseName, boolean cancel) {
        Parrot parrot = EntityType.PARROT.create(level);
        if (parrot == null) {
            throw new IllegalStateException("Failed to create Parrot");
        }
        try {
            parrot.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
            parrot.setNoAi(true);
            parrot.getRandom().setSeed(42L);
            activeParrot[0] = parrot;
            cancelEvent[0] = cancel;
            eventCount[0] = 0;
            currentCase[0] = caseName;
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.WHEAT_SEEDS, 64));
            for (int i = 0; i < 60 && !parrot.isTame() && eventCount[0] == 0; i++) {
                parrot.mobInteract(player, InteractionHand.MAIN_HAND);
            }
            JsonObject out = new JsonObject();
            out.addProperty("case", caseName);
            out.addProperty("tamed", parrot.isTame());
            out.addProperty("eventCount", eventCount[0]);
            ctx.recordReturn("Parrot.mobInteract", out);
        } finally {
            parrot.discard();
        }
    }
}
