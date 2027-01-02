package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.event.entity.EntityMobGriefingEvent;
import net.minecraftforge.eventbus.api.Event;

/**
 * Q1289: {@code net/minecraft/world/level/block/TurtleEggBlock#canDestroyEgg(Level, Entity)}.
 *
 * <p>Covers {@code TurtleEggBlock.java.patch#1.1}: calling
 * {@code ForgeEventFactory.getMobGriefingEvent(level, entity)} instead of directly reading
 * {@code GameRules.RULE_MOBGRIEFING}. Uses {@link Pig} because {@code TurtleEggBlock#fallOn}
 * skips {@code Zombie}.
 */
public final class Q1289Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1289";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        BlockPos eggPos = QuestionArena.ORIGIN;
        GameRules.BooleanValue mobGriefingRule = level.getGameRules().getRule(GameRules.RULE_MOBGRIEFING);
        boolean origRule = mobGriefingRule.get();
        Pig pig = EntityType.PIG.create(level);
        if (pig == null) {
            throw new IllegalStateException("Failed to create pig for Q1289");
        }
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q1289Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);

        final String[] currentCase = new String[]{""};
        final Event.Result[] forcedResult = new Event.Result[]{Event.Result.DEFAULT};
        final int[] eventCount = new int[]{0};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((EntityMobGriefingEvent event) -> {
                if (event.getEntity() != pig) {
                    return;
                }
                eventCount[0]++;
                event.setResult(forcedResult[0]);
            });

            // Case 1: RULE_MOBGRIEFING=true, event forces DENY -> egg stays intact on Forge, breaks on revert.
            currentCase[0] = "rule_true_event_deny";
            mobGriefingRule.set(true, server);
            forcedResult[0] = Event.Result.DENY;
            eventCount[0] = 0;
            level.setBlock(eggPos, Blocks.TURTLE_EGG.defaultBlockState(), 3);
            for (int i = 0; i < 30; i++) {
                Blocks.TURTLE_EGG.fallOn(level, level.getBlockState(eggPos), eggPos, pig, 10.0F);
            }
            recordResult(ctx, currentCase[0], eventCount[0] > 0, level.getBlockState(eggPos).is(Blocks.TURTLE_EGG));

            // Case 2: RULE_MOBGRIEFING=false, event forces ALLOW -> egg breaks on Forge, stays intact on revert.
            currentCase[0] = "rule_false_event_allow";
            mobGriefingRule.set(false, server);
            forcedResult[0] = Event.Result.ALLOW;
            eventCount[0] = 0;
            level.setBlock(eggPos, Blocks.TURTLE_EGG.defaultBlockState(), 3);
            for (int i = 0; i < 30 && level.getBlockState(eggPos).is(Blocks.TURTLE_EGG); i++) {
                Blocks.TURTLE_EGG.fallOn(level, level.getBlockState(eggPos), eggPos, pig, 10.0F);
            }
            recordResult(ctx, currentCase[0], eventCount[0] > 0, level.getBlockState(eggPos).is(Blocks.TURTLE_EGG));

            // Case 3: Player bypasses mob griefing check completely.
            currentCase[0] = "player_bypasses";
            mobGriefingRule.set(false, server);
            forcedResult[0] = Event.Result.DENY;
            eventCount[0] = 0;
            level.setBlock(eggPos, Blocks.TURTLE_EGG.defaultBlockState(), 3);
            for (int i = 0; i < 30 && level.getBlockState(eggPos).is(Blocks.TURTLE_EGG); i++) {
                Blocks.TURTLE_EGG.fallOn(level, level.getBlockState(eggPos), eggPos, player, 10.0F);
            }
            recordResult(ctx, currentCase[0], eventCount[0] > 0, level.getBlockState(eggPos).is(Blocks.TURTLE_EGG));
        } finally {
            mobGriefingRule.set(origRule, server);
            level.setBlock(eggPos, Blocks.AIR.defaultBlockState(), 3);
            pig.discard();
        }
    }

    private static void recordResult(ScenarioContext ctx, String caseName, boolean eventSeen, boolean eggSurvived) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("eventSeen", eventSeen);
        out.addProperty("eggSurvived", eggSurvived);
        ctx.recordReturn("TurtleEggBlock.canDestroyEgg", out);
    }
}
