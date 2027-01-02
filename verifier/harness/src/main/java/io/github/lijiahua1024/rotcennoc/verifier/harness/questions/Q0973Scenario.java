package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.vehicle.MinecartChest;
import net.minecraft.world.level.GameType;
import net.minecraftforge.common.ForgeMod;

import java.util.UUID;

/**
 * Q0973: {@code net/minecraft/world/entity/vehicle/ContainerEntity#m_219954_} (isChestVehicleStillValid).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/vehicle/ContainerEntity.java.patch#2.1}:
 * using {@code player.getAttributeValue(ForgeMod.ENTITY_REACH.get()) + 5.0} instead of fixed {@code 8.0}.
 */
public final class Q0973Scenario implements QuestionScenario {
    private static final UUID REACH_MOD_ID = UUID.fromString("00000000-0000-4000-8000-000000000973");

    @Override
    public String questionId() {
        return "Q0973";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0973Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        MinecartChest cart = new MinecartChest(
                level, QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
        AttributeInstance reachAttr = player.getAttribute(ForgeMod.ENTITY_REACH.get());
        AttributeModifier bonus = new AttributeModifier(REACH_MOD_ID, "q0973_reach", 4.0, AttributeModifier.Operation.ADDITION);
        try {
            // Default ENTITY_REACH=3.0 (+5.0 = 8.0). With +4.0 modifier -> 7.0 (+5.0 = 12.0).
            if (reachAttr != null) {
                reachAttr.removeModifier(REACH_MOD_ID);
                reachAttr.addTransientModifier(bonus);
            }
            player.setPos(QuestionArena.ORIGIN.getX() + 10.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
            record(ctx, "dist_10_bonus_reach", cart.isChestVehicleStillValid(player));

            player.setPos(QuestionArena.ORIGIN.getX() + 14.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
            record(ctx, "dist_14_out_of_reach", cart.isChestVehicleStillValid(player));

            cart.discard();
            player.setPos(QuestionArena.ORIGIN.getX() + 1.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
            record(ctx, "removed_cart", cart.isChestVehicleStillValid(player));
        } finally {
            if (reachAttr != null) {
                reachAttr.removeModifier(REACH_MOD_ID);
            }
            if (!cart.isRemoved()) {
                cart.discard();
            }
        }
    }

    private static void record(ScenarioContext ctx, String caseName, boolean valid) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("valid", valid);
        ctx.recordReturn("ContainerEntity.isChestVehicleStillValid", out);
    }
}
