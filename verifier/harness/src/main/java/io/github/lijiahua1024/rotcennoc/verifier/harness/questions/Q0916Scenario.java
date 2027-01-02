package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraftforge.event.entity.item.ItemTossEvent;

import java.util.ArrayList;
import java.util.List;

/**
 * Q0916: {@code net/minecraft/world/entity/player/Player#m_36176_} (drop).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/player/Player.java.patch#9.1}:
 * calling {@code ForgeHooks.onPlayerTossEvent(this, stack, includeThrowerName)}.
 */
public final class Q0916Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0916";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0916Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        List<ItemEntity> spawned = new ArrayList<>();
        final String[] currentCase = new String[]{""};
        final boolean[] cancelNext = new boolean[]{false};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((ItemTossEvent event) -> {
                if (event.getPlayer() != player || currentCase[0].isEmpty()) {
                    return;
                }
                if (cancelNext[0]) {
                    event.setCanceled(true);
                }
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("count", event.getEntity().getItem().getCount());
                ev.addProperty("canceled", event.isCanceled());
                ctx.recordEvent("ItemTossEvent", ev);
            });

            runCase(ctx, player, spawned, currentCase, cancelNext, "allow_drop", false, false);
            runCase(ctx, player, spawned, currentCase, cancelNext, "allow_drop_with_thrower", true, false);
            runCase(ctx, player, spawned, currentCase, cancelNext, "canceled_drop", false, true);
        } finally {
            for (ItemEntity item : spawned) {
                item.discard();
            }
            player.discard();
        }
    }

    private static void runCase(ScenarioContext ctx, ServerPlayer player, List<ItemEntity> spawned,
                                String[] currentCase, boolean[] cancelNext,
                                String caseName, boolean includeThrower, boolean doCancel) {
        cancelNext[0] = doCancel;
        currentCase[0] = caseName;
        ItemEntity dropped = player.drop(new ItemStack(Items.APPLE, 2), includeThrower);
        currentCase[0] = "";
        if (dropped != null) {
            spawned.add(dropped);
        }
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("returnedNull", dropped == null);
        out.addProperty("hasThrower", dropped != null && dropped.getOwner() != null);
        ctx.recordReturn("Player.drop", out);
    }
}
