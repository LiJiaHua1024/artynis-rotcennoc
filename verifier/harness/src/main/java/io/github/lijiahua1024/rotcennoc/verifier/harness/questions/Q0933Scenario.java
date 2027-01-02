package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraftforge.event.entity.player.PlayerXpEvent;

/**
 * Q0933: {@code net/minecraft/world/entity/player/Player#m_7408_} (onEnchantmentPerformed).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/player/Player.java.patch#35.1}:
 * calling {@code giveExperienceLevels(-levels)} (fires {@link PlayerXpEvent.LevelChange})
 * instead of directly subtracting {@code this.experienceLevel}.
 */
public final class Q0933Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0933";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0933Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        int origLevel = player.experienceLevel;
        float origProgress = player.experienceProgress;

        final String[] currentCase = new String[]{""};
        final boolean[] cancelEvent = new boolean[]{false};
        final int[] overrideDelta = new int[]{0};
        final boolean[] hasOverride = new boolean[]{false};
        final boolean[] eventFired = new boolean[]{false};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((PlayerXpEvent.LevelChange event) -> {
                if (event.getEntity() != player) {
                    return;
                }
                eventFired[0] = true;
                if (cancelEvent[0]) {
                    event.setCanceled(true);
                } else if (hasOverride[0]) {
                    event.setLevels(overrideDelta[0]);
                }
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("levels", event.getLevels());
                ev.addProperty("canceled", event.isCanceled());
                ctx.recordEvent("PlayerXpEvent.LevelChange", ev);
            });

            runCase(player, "allowed", 10, 3, false, false, 0,
                    currentCase, cancelEvent, hasOverride, overrideDelta, eventFired, ctx);
            runCase(player, "canceled", 10, 3, true, false, 0,
                    currentCase, cancelEvent, hasOverride, overrideDelta, eventFired, ctx);
            runCase(player, "modified_delta", 10, 3, false, true, -1,
                    currentCase, cancelEvent, hasOverride, overrideDelta, eventFired, ctx);
            runCase(player, "clamp_below_zero", 2, 5, false, false, 0,
                    currentCase, cancelEvent, hasOverride, overrideDelta, eventFired, ctx);
        } finally {
            player.experienceLevel = origLevel;
            player.experienceProgress = origProgress;
        }
    }

    private static void runCase(ServerPlayer player, String caseName, int startLevel, int cost,
                                boolean cancel, boolean override, int delta,
                                String[] currentCase, boolean[] cancelEvent, boolean[] hasOverride,
                                int[] overrideDelta, boolean[] eventFired, ScenarioContext ctx) {
        currentCase[0] = caseName;
        cancelEvent[0] = cancel;
        hasOverride[0] = override;
        overrideDelta[0] = delta;
        eventFired[0] = false;

        player.experienceLevel = startLevel;
        player.experienceProgress = 0.5f;
        player.onEnchantmentPerformed(new ItemStack(Items.IRON_SWORD), cost);

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("eventFired", eventFired[0]);
        out.addProperty("levelAfter", player.experienceLevel);
        out.addProperty("progressAfter", NbtJson.f(player.experienceProgress));
        ctx.recordReturn("Player.onEnchantmentPerformed", out);
    }
}
