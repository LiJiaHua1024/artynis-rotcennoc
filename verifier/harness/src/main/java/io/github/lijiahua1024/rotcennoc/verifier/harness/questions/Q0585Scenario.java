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

import java.util.ArrayList;
import java.util.Collection;

/**
 * Q0585: {@code net/minecraft/server/level/ServerPlayer#drop(ItemStack, boolean, boolean)}.
 *
 * <p>Covers {@code ServerPlayer.java.patch#19.1}: adding the dropped {@link ItemEntity} to
 * {@code captureDrops()} instead of spawning it into the level when drop capturing is active.
 */
public final class Q0585Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0585";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0585Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        ItemEntity capturedEntity = null;
        ItemEntity normalEntity = null;

        try {
            // Case 1: captureDrops active -> entity goes into captured list and is NOT added to level.
            Collection<ItemEntity> captured = new ArrayList<>();
            player.captureDrops(captured);
            capturedEntity = player.drop(new ItemStack(Items.APPLE, 2), false, true);
            player.captureDrops(null);

            JsonObject capOut = new JsonObject();
            capOut.addProperty("case", "capture_active");
            capOut.addProperty("returnedNonNull", capturedEntity != null);
            capOut.addProperty("capturedCount", captured.size());
            capOut.addProperty("inWorldAfter", capturedEntity != null && level.getEntity(capturedEntity.getUUID()) != null);
            ctx.recordReturn("ServerPlayer.drop", capOut);

            // Case 2: captureDrops null -> entity is spawned into level normally.
            normalEntity = player.drop(new ItemStack(Items.BREAD, 1), false, true);
            JsonObject normOut = new JsonObject();
            normOut.addProperty("case", "capture_inactive");
            normOut.addProperty("returnedNonNull", normalEntity != null);
            normOut.addProperty("inWorldAfter", normalEntity != null && level.getEntity(normalEntity.getUUID()) != null);
            ctx.recordReturn("ServerPlayer.drop", normOut);
        } finally {
            player.captureDrops(null);
            if (capturedEntity != null) {
                capturedEntity.discard();
            }
            if (normalEntity != null) {
                normalEntity.discard();
            }
        }
    }
}
