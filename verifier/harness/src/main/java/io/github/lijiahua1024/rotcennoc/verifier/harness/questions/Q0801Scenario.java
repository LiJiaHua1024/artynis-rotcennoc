package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.goal.RemoveBlockGoal;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.event.entity.EntityMobGriefingEvent;
import net.minecraftforge.eventbus.api.Event;

/**
 * Q0801: {@code net/minecraft/world/entity/ai/goal/RemoveBlockGoal#canUse}.
 *
 * <p>Covers {@code RemoveBlockGoal.java.patch#1.1}: {@code ForgeEventFactory.getMobGriefingEvent}.
 */
public final class Q0801Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0801";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        BlockPos eggPos = QuestionArena.ORIGIN.above();
        BlockState prev = level.getBlockState(eggPos);
        GameRules.BooleanValue mobGriefing = level.getGameRules().getRule(GameRules.RULE_MOBGRIEFING);
        boolean prevGriefing = mobGriefing.get();
        Zombie zombie = EntityType.ZOMBIE.create(level);
        if (zombie == null) {
            throw new IllegalStateException("Failed to create Zombie for Q0801");
        }
        zombie.setPos(eggPos.getX() + 0.5, eggPos.getY(), eggPos.getZ() + 0.5);

        String[] currentCase = {""};
        Event.Result[] resultOverride = {Event.Result.DEFAULT};
        int[] eventCount = {0};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((EntityMobGriefingEvent event) -> {
                if (event.getEntity() == zombie) {
                    eventCount[0]++;
                    event.setResult(resultOverride[0]);
                    JsonObject out = new JsonObject();
                    out.addProperty("case", currentCase[0]);
                    out.addProperty("override", resultOverride[0].name());
                    ctx.recordEvent("EntityMobGriefingEvent", out);
                }
            });

            level.setBlock(eggPos, Blocks.TURTLE_EGG.defaultBlockState(), 2);

            runCase(ctx, server, mobGriefing, zombie, true, Event.Result.DEFAULT, currentCase, resultOverride, eventCount, "true_default");
            runCase(ctx, server, mobGriefing, zombie, false, Event.Result.DEFAULT, currentCase, resultOverride, eventCount, "false_default");
            runCase(ctx, server, mobGriefing, zombie, false, Event.Result.ALLOW, currentCase, resultOverride, eventCount, "false_allow");
            runCase(ctx, server, mobGriefing, zombie, true, Event.Result.DENY, currentCase, resultOverride, eventCount, "true_deny");
        } finally {
            zombie.discard();
            mobGriefing.set(prevGriefing, server);
            level.setBlock(eggPos, prev, 2);
        }
    }

    private static void runCase(
            ScenarioContext ctx,
            MinecraftServer server,
            GameRules.BooleanValue mobGriefing,
            Zombie zombie,
            boolean ruleValue,
            Event.Result override,
            String[] currentCase,
            Event.Result[] resultOverride,
            int[] eventCount,
            String caseName) {
        currentCase[0] = caseName;
        resultOverride[0] = override;
        eventCount[0] = 0;
        mobGriefing.set(ruleValue, server);
        boolean canUse = false;
        // RemoveBlockGoal#canUse checks random nextInt(20) == 0 after mobGriefing; repeat deterministically.
        RemoveBlockGoal goal = new RemoveBlockGoal(Blocks.TURTLE_EGG, zombie, 1.0, 3);
        zombie.getRandom().setSeed(801001L);
        for (int i = 0; i < 40; i++) {
            if (goal.canUse()) {
                canUse = true;
                break;
            }
        }
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("canUse", canUse);
        out.addProperty("eventCount", eventCount[0]);
        ctx.recordReturn("RemoveBlockGoal.canUse", out);
    }
}
