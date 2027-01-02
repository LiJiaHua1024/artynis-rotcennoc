package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerEntity;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.level.GameType;
import net.minecraftforge.event.entity.player.PlayerEvent;

/**
 * Q0562: {@code net/minecraft/server/level/ServerEntity#m_8541_} (addPairing).
 *
 * <p>Covers {@code patches/net/minecraft/server/level/ServerEntity.java.patch#4.1}:
 * fires {@link PlayerEvent.StartTracking} via {@code ForgeEventFactory.onStartEntityTracking}.
 */
public final class Q0562Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0562";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0562Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        Pig target = new Pig(EntityType.PIG, level);
        target.setPos(QuestionArena.ORIGIN.getX() + 0.5D, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5D);
        ServerEntity serverEntity = new ServerEntity(level, target, 3, true, pkt -> {
        });

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((PlayerEvent.StartTracking event) -> {
                if (event.getEntity() != player || event.getTarget() != target) {
                    return;
                }
                JsonObject data = new JsonObject();
                data.addProperty("player", event.getEntity().getGameProfile().getName());
                data.addProperty("targetType", BuiltInRegistries.ENTITY_TYPE.getKey(event.getTarget().getType()).toString());
                ctx.recordEvent("PlayerEvent.StartTracking", data);
            });

            serverEntity.addPairing(player);

            JsonObject marker = new JsonObject();
            marker.addProperty("done", true);
            ctx.recordReturn("ServerEntity.addPairing", marker);
        } finally {
            target.discard();
        }
    }
}
