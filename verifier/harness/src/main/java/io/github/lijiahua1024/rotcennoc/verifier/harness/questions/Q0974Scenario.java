package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.vehicle.Minecart;
import net.minecraft.world.level.GameType;

/**
 * Q0974: {@code net/minecraft/world/entity/vehicle/Minecart#m_6096_} (interact).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/vehicle/Minecart.java.patch#1.1}:
 * {@code InteractionResult ret = super.interact(player, hand); if (ret.consumesAction()) return ret;}.
 */
public final class Q0974Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0974";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0974Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        Minecart cart = new Minecart(EntityType.MINECART, level);
        try {
            cart.setPos(QuestionArena.ORIGIN.getX() + 0.5D, QuestionArena.ORIGIN.getY(),
                    QuestionArena.ORIGIN.getZ() + 0.5D);
            InteractionResult res = cart.interact(player, InteractionHand.MAIN_HAND);
            JsonObject out = new JsonObject();
            out.addProperty("result", res.name());
            out.addProperty("passenger", player.isPassenger());
            ctx.recordReturn("Minecart.interact", out);
        } finally {
            player.stopRiding();
            cart.discard();
        }
    }
}
