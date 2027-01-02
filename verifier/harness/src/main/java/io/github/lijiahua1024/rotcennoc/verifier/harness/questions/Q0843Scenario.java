package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.boss.EnderDragonPart;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;

/**
 * Q0843: {@code net/minecraft/world/entity/boss/enderdragon/EnderDragon#m_141965_}
 * (recreateFromPacket).
 *
 * <p>Covers {@code EnderDragon.java.patch#6.2}: early {@code if (true) return;} skipping the
 * off-by-one part ID assignment that moved into {@code setId(int)}.
 */
public final class Q0843Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0843";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        EnderDragon dragon = new EnderDragon(EntityType.ENDER_DRAGON, level);
        try {
            dragon.setId(500);
            ClientboundAddEntityPacket packet = new ClientboundAddEntityPacket(dragon);
            dragon.recreateFromPacket(packet);

            JsonArray offsets = new JsonArray();
            for (EnderDragonPart part : dragon.getSubEntities()) {
                offsets.add(part.getId() - dragon.getId());
            }
            JsonObject out = new JsonObject();
            out.addProperty("partCount", dragon.getSubEntities().length);
            out.add("idOffsets", offsets);
            ctx.recordReturn("EnderDragon.recreateFromPacket", out);
        } finally {
            dragon.discard();
        }
    }
}
