package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.vehicle.MinecartCommandBlock;
import net.minecraft.world.level.GameType;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;

import java.util.UUID;

/**
 * Question Q0975:
 * {@code net/minecraft/world/entity/vehicle/MinecartCommandBlock#m_6096_} (interact).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/vehicle/MinecartCommandBlock.java.patch#1.1}:
 * {@code InteractionResult ret = super.interact(player, hand); if (ret.consumesAction()) return ret;}.
 */
public final class Q0975Scenario implements QuestionScenario {
    private static final UUID OP_UUID = UUID.fromString("00000000-0000-4000-8000-000000000975");

    private static final class OpServerPlayer extends ServerPlayer {
        OpServerPlayer(MinecraftServer server, ServerLevel level) {
            super(server, level, new GameProfile(OP_UUID, "Q0975OpPlayer"));
        }

        @Override
        protected int getPermissionLevel() {
            return 2;
        }
    }

    @Override
    public String questionId() {
        return "Q0975";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        QuestionArena.clearArena(level);
        ServerPlayer survivalPlayer = QuestionArena.createFakePlayer(
                server, level, "Q0975Survival", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        OpServerPlayer opPlayer = new OpServerPlayer(server, level);
        opPlayer.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
        opPlayer.getAbilities().instabuild = true;

        MinecartCommandBlock cart = new MinecartCommandBlock(
                level, QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
        level.addFreshEntity(cart);

        final String[] currentCase = new String[]{""};
        final boolean[] cancelInteract = new boolean[]{false};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((PlayerInteractEvent.EntityInteract event) -> {
                if (event.getTarget() != cart) {
                    return;
                }
                if (cancelInteract[0]) {
                    event.setCancellationResult(InteractionResult.SUCCESS);
                    event.setCanceled(true);
                }
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("hand", event.getHand().name());
                ev.addProperty("canceled", event.isCanceled());
                ctx.recordEvent("PlayerInteractEvent.EntityInteract", ev);
            });

            currentCase[0] = "direct_survival_non_op";
            recordResult(ctx, currentCase[0], cart.interact(survivalPlayer, InteractionHand.MAIN_HAND));

            currentCase[0] = "direct_creative_op";
            recordResult(ctx, currentCase[0], cart.interact(opPlayer, InteractionHand.MAIN_HAND));

            currentCase[0] = "interactOn_allowed";
            cancelInteract[0] = false;
            recordResult(ctx, currentCase[0], survivalPlayer.interactOn(cart, InteractionHand.MAIN_HAND));

            currentCase[0] = "interactOn_canceled";
            cancelInteract[0] = true;
            recordResult(ctx, currentCase[0], survivalPlayer.interactOn(cart, InteractionHand.MAIN_HAND));
        } finally {
            cart.discard();
            QuestionArena.clearArena(level);
        }
    }

    private static void recordResult(ScenarioContext ctx, String caseName, InteractionResult result) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("result", result.name());
        out.addProperty("consumesAction", result.consumesAction());
        ctx.recordReturn("MinecartCommandBlock.interact", out);
    }
}
