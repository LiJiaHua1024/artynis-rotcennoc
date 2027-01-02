package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.horse.Horse;
import net.minecraft.world.inventory.HorseInventoryMenu;
import net.minecraft.world.level.GameType;
import net.minecraftforge.event.entity.player.PlayerContainerEvent;

/**
 * Q0583: {@code net/minecraft/server/level/ServerPlayer#m_6658_} (openHorseInventory).
 *
 * <p>Covers {@code patches/net/minecraft/server/level/ServerPlayer.java.patch#10.1}:
 * posting {@code PlayerContainerEvent.Open}.
 */
public final class Q0583Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0583";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0583Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        Horse horse = EntityType.HORSE.create(level);
        if (horse == null) {
            throw new IllegalStateException("Failed to create Horse");
        }
        horse.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
        final int[] openEvents = new int[]{0};
        final boolean[] isHorseMenu = new boolean[]{false};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((PlayerContainerEvent.Open event) -> {
                if (event.getEntity() != player) {
                    return;
                }
                openEvents[0]++;
                isHorseMenu[0] = event.getContainer() instanceof HorseInventoryMenu;
                JsonObject ev = new JsonObject();
                ev.addProperty("isHorseMenu", isHorseMenu[0]);
                ctx.recordEvent("PlayerContainerEvent.Open", ev);
            });

            player.openHorseInventory(horse, new SimpleContainer(2));
            JsonObject out = new JsonObject();
            out.addProperty("openEvents", openEvents[0]);
            out.addProperty("isHorseMenu", isHorseMenu[0]);
            out.addProperty("activeMenuIsHorse", player.containerMenu instanceof HorseInventoryMenu);
            ctx.recordReturn("ServerPlayer.openHorseInventory", out);
        } finally {
            player.closeContainer();
            horse.discard();
        }
    }
}
