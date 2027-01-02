package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.level.GameType;
import net.minecraftforge.event.entity.player.PlayerContainerEvent;

import java.util.OptionalInt;

/**
 * Q0582: {@code net/minecraft/server/level/ServerPlayer#m_5893_} (openMenu).
 *
 * <p>Covers {@code patches/net/minecraft/server/level/ServerPlayer.java.patch#9.1}:
 * posting {@link PlayerContainerEvent.Open}.
 */
public final class Q0582Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0582";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0582Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);

        final boolean[] eventFired = new boolean[]{false};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((PlayerContainerEvent.Open event) -> {
                if (event.getEntity() != player) {
                    return;
                }
                eventFired[0] = true;
                JsonObject ev = new JsonObject();
                ev.addProperty("containerClass", event.getContainer().getClass().getName());
                ev.addProperty("containerId", event.getContainer().containerId);
                ctx.recordEvent("PlayerContainerEvent.Open", ev);
            });

            OptionalInt opened = player.openMenu(new SimpleMenuProvider(
                    (id, inv, p) -> new ChestMenu(MenuType.GENERIC_9x1, id, inv, new SimpleContainer(9), 1),
                    Component.literal("Q0582Chest")));

            JsonObject out = new JsonObject();
            out.addProperty("openedPresent", opened.isPresent());
            out.addProperty("eventFired", eventFired[0]);
            out.addProperty("containerActive", player.containerMenu instanceof ChestMenu);
            ctx.recordReturn("ServerPlayer.openMenu", out);
        } finally {
            player.closeContainer();
        }
    }
}
