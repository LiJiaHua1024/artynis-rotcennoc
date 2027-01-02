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
import net.minecraft.world.entity.vehicle.MinecartFurnace;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;

/**
 * Q0976: {@code net/minecraft/world/entity/vehicle/MinecartFurnace#m_6096_} (interact).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/vehicle/MinecartFurnace.java.patch#1.1}:
 * calls {@code super.interact(player, hand)} and returns early if {@code consumesAction()}.
 */
public final class Q0976Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0976";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0976Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        MinecartFurnace cart = new MinecartFurnace(level,
                QuestionArena.ORIGIN.getX() + 0.5D,
                QuestionArena.ORIGIN.getY(),
                QuestionArena.ORIGIN.getZ() + 0.5D);
        try {
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.COAL));
            InteractionResult r1 = cart.interact(player, InteractionHand.MAIN_HAND);
            record(ctx, "coal", r1);

            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STICK));
            InteractionResult r2 = cart.interact(player, InteractionHand.MAIN_HAND);
            record(ctx, "stick", r2);
        } finally {
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            cart.discard();
        }
    }

    private static void record(ScenarioContext ctx, String caseName, InteractionResult result) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("result", result.name());
        ctx.recordReturn("MinecartFurnace.interact", out);
    }
}
