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
import net.minecraft.world.level.GameType;
import net.minecraftforge.common.ForgeMod;

import java.util.UUID;

/**
 * Q0911: {@code net/minecraft/world/entity/player/Inventory#m_6542_} (stillValid).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/player/Inventory.java.patch#5.1}:
 * {@code double reach = player.getAttributeValue(ForgeMod.ENTITY_REACH.get()) + 5.0; return !(owner.distanceToSqr(player) > reach * reach);}.
 */
public final class Q0911Scenario implements QuestionScenario {
    private static final UUID REACH_MOD_ID = UUID.fromString("00000000-0000-4000-8000-000000000911");

    @Override
    public String questionId() {
        return "Q0911";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer owner = QuestionArena.createFakePlayer(
                server, level, "Q0911Owner", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        ServerPlayer viewer = QuestionArena.createFakePlayer(
                server, level, "Q0911Viewer", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        AttributeInstance reachAttr = viewer.getAttribute(ForgeMod.ENTITY_REACH.get());

        try {
            // Case 1: default reach (3 + 5 = 8) at distance 7 -> valid.
            record(ctx, "default_within_8", owner, viewer, 7.0D, reachAttr, 0.0D);

            // Case 2: default reach (8) at distance 9 -> invalid.
            record(ctx, "default_beyond_8", owner, viewer, 9.0D, reachAttr, 0.0D);

            // Case 3: extended reach (+6 -> 9 + 5 = 14) at distance 12 -> Forge true, vanilla false.
            record(ctx, "extended_reach_12", owner, viewer, 12.0D, reachAttr, 6.0D);

            // Case 4: reduced reach (-2 -> 1 + 5 = 6) at distance 7 -> Forge false, vanilla true.
            record(ctx, "reduced_reach_7", owner, viewer, 7.0D, reachAttr, -2.0D);

            // Case 5: owner removed -> false regardless of distance.
            owner.discard();
            record(ctx, "owner_removed", owner, viewer, 0.0D, reachAttr, 0.0D);
        } finally {
            reachAttr.removeModifier(REACH_MOD_ID);
        }
    }

    private static void record(ScenarioContext ctx, String caseName, ServerPlayer owner, ServerPlayer viewer,
                               double distance, AttributeInstance reachAttr, double reachDelta) {
        reachAttr.removeModifier(REACH_MOD_ID);
        if (reachDelta != 0.0D) {
            reachAttr.addTransientModifier(new AttributeModifier(
                    REACH_MOD_ID, "q0911_reach", reachDelta, AttributeModifier.Operation.ADDITION));
        }
        viewer.setPos(owner.getX() + distance, owner.getY(), owner.getZ());
        boolean valid = owner.getInventory().stillValid(viewer);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("stillValid", valid);
        ctx.recordReturn("Inventory.stillValid", out);
    }
}
