package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Cow;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.event.level.BlockEvent;

/**
 * Q1230: {@code net/minecraft/world/level/block/FarmBlock#fallOn}.
 *
 * <p>Covers {@code FarmBlock.java.patch#1.1}: {@code ForgeHooks.onFarmlandTrample}.
 */
public final class Q1230Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1230";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        BlockPos farmPos = QuestionArena.ORIGIN;
        BlockState prev = level.getBlockState(farmPos);
        GameRules.BooleanValue mobGriefing = level.getGameRules().getRule(GameRules.RULE_MOBGRIEFING);
        boolean prevGriefing = mobGriefing.get();
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q1230Player", farmPos.above(), GameType.SURVIVAL, ctx);
        Cow cow = EntityType.COW.create(level);
        if (cow == null) {
            throw new IllegalStateException("Failed to create Cow for Q1230");
        }
        cow.setPos(farmPos.getX() + 0.5, farmPos.getY() + 1.0, farmPos.getZ() + 0.5);

        String[] currentCase = {""};
        boolean[] cancelEvent = {false};
        int[] eventCount = {0};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((BlockEvent.FarmlandTrampleEvent event) -> {
                if (event.getPos().equals(farmPos) && event.getLevel() == level) {
                    eventCount[0]++;
                    if (cancelEvent[0]) {
                        event.setCanceled(true);
                    }
                    JsonObject out = new JsonObject();
                    out.addProperty("case", currentCase[0]);
                    out.addProperty("canceled", cancelEvent[0]);
                    out.addProperty("isCancelable", event.isCancelable());
                    ctx.recordEvent("FarmlandTrampleEvent", out);
                }
            });

            // Case 1: player fall, allow -> tramples farmland to dirt.
            runCase(ctx, level, farmPos, mobGriefing, player, 10.0F, true, false, currentCase, cancelEvent, eventCount, "player_allow");

            // Case 2: player fall, cancel -> farmland remains (catches #1.1).
            runCase(ctx, level, farmPos, mobGriefing, player, 10.0F, true, true, currentCase, cancelEvent, eventCount, "player_cancel");

            // Case 3: cow fall, mobGriefing=true, allow -> tramples.
            runCase(ctx, level, farmPos, mobGriefing, cow, 10.0F, true, false, currentCase, cancelEvent, eventCount, "cow_griefing_true");

            // Case 4: cow fall, mobGriefing=false -> no trample.
            runCase(ctx, level, farmPos, mobGriefing, cow, 10.0F, false, false, currentCase, cancelEvent, eventCount, "cow_griefing_false");

            // Case 5: tiny fall distance -> no trample.
            runCase(ctx, level, farmPos, mobGriefing, player, 0.1F, true, false, currentCase, cancelEvent, eventCount, "player_tiny_fall");
        } finally {
            cow.discard();
            mobGriefing.set(prevGriefing, server);
            level.setBlock(farmPos, prev, 2);
        }
    }

    private static void runCase(
            ScenarioContext ctx,
            ServerLevel level,
            BlockPos farmPos,
            GameRules.BooleanValue mobGriefing,
            Entity entity,
            float fallDistance,
            boolean ruleValue,
            boolean cancel,
            String[] currentCase,
            boolean[] cancelEvent,
            int[] eventCount,
            String caseName) {
        currentCase[0] = caseName;
        cancelEvent[0] = cancel;
        eventCount[0] = 0;
        mobGriefing.set(ruleValue, level.getServer());
        BlockState farmland = Blocks.FARMLAND.defaultBlockState();
        level.setBlock(farmPos, farmland, 2);
        Blocks.FARMLAND.fallOn(level, farmland, farmPos, entity, fallDistance);
        boolean trampled = level.getBlockState(farmPos).is(Blocks.DIRT);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("trampled", trampled);
        out.addProperty("eventCount", eventCount[0]);
        ctx.recordReturn("FarmBlock.fallOn", out);
    }
}
