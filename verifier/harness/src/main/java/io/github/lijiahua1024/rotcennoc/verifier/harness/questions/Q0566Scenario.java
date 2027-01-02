package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.VanillaGameEvent;

/**
 * Q0566: {@code net/minecraft/server/level/ServerLevel#m_214171_} (gameEvent).
 *
 * <p>Covers {@code patches/net/minecraft/server/level/ServerLevel.java.patch#15.1}:
 * posting {@code VanillaGameEvent} and returning early when canceled.
 */
public final class Q0566Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0566";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        final boolean[] cancelEvent = new boolean[]{false};
        final boolean[] capturing = new boolean[]{false};
        final String[] currentCase = new String[]{""};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((VanillaGameEvent event) -> {
                if (!capturing[0] || event.getLevel() != level) {
                    return;
                }
                if (cancelEvent[0]) {
                    event.setCanceled(true);
                }
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("canceled", event.isCanceled());
                ev.addProperty("vanillaEvent", event.getVanillaEvent().getName());
                ctx.recordEvent("VanillaGameEvent", ev);
            });

            Vec3 pos = Vec3.atCenterOf(QuestionArena.ORIGIN);
            currentCase[0] = "cancel";
            cancelEvent[0] = true;
            capturing[0] = true;
            level.gameEvent(GameEvent.BLOCK_PLACE, pos, GameEvent.Context.of(Blocks.STONE.defaultBlockState()));
            capturing[0] = false;

            currentCase[0] = "allow";
            cancelEvent[0] = false;
            capturing[0] = true;
            level.gameEvent(GameEvent.BLOCK_PLACE, pos, GameEvent.Context.of(Blocks.STONE.defaultBlockState()));
            capturing[0] = false;
        } finally {
            capturing[0] = false;
        }
    }
}
