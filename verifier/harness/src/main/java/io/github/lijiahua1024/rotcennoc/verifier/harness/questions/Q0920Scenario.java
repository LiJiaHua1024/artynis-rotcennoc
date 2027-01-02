package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.common.ForgeMod;

/**
 * Q0920: {@code net/minecraft/world/entity/player/Player#createAttributes}.
 *
 * <p>Covers {@code Player.java.patch#3.1}: adding {@link ForgeMod#BLOCK_REACH},
 * {@link Attributes#ATTACK_SPEED}, and {@link ForgeMod#ENTITY_REACH} to the player attribute builder.
 */
public final class Q0920Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0920";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        AttributeSupplier supplier = Player.createAttributes().build();
        JsonObject out = new JsonObject();
        out.addProperty("hasBlockReach", supplier.hasAttribute(ForgeMod.BLOCK_REACH.get()));
        out.addProperty("hasEntityReach", supplier.hasAttribute(ForgeMod.ENTITY_REACH.get()));
        out.addProperty("hasAttackSpeed", supplier.hasAttribute(Attributes.ATTACK_SPEED));
        out.addProperty("hasAttackDamage", supplier.hasAttribute(Attributes.ATTACK_DAMAGE));
        if (supplier.hasAttribute(ForgeMod.BLOCK_REACH.get())) {
            out.addProperty("blockReachBase", NbtJson.d(supplier.getBaseValue(ForgeMod.BLOCK_REACH.get())));
        }
        if (supplier.hasAttribute(ForgeMod.ENTITY_REACH.get())) {
            out.addProperty("entityReachBase", NbtJson.d(supplier.getBaseValue(ForgeMod.ENTITY_REACH.get())));
        }
        ctx.recordReturn("Player.createAttributes", out);
    }
}
