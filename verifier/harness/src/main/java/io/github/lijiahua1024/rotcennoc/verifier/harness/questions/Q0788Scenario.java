package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.goal.EatBlockGoal;
import net.minecraft.world.entity.animal.Sheep;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.event.entity.EntityMobGriefingEvent;
import net.minecraftforge.eventbus.api.Event;

/**
 * Q0788: {@code net/minecraft/world/entity/ai/goal/EatBlockGoal#m_8037_} (tick).
 *
 * <p>Covers both Forge changes (#1.1 tall grass, #2.1 grass block): checking
 * {@code ForgeEventFactory.getMobGriefingEvent(level, mob)} instead of reading
 * {@code GameRules.RULE_MOBGRIEFING} directly.
 */
public final class Q0788Scenario implements QuestionScenario {
    private static final BlockPos POS = QuestionArena.ORIGIN;
    private static final BlockPos BELOW = QuestionArena.ORIGIN.below();

    @Override
    public String questionId() {
        return "Q0788";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        GameRules rules = level.getGameRules();
        boolean origMobGriefing = rules.getBoolean(GameRules.RULE_MOBGRIEFING);
        final Sheep[] sheepHolder = new Sheep[]{null};
        final Event.Result[] griefResult = new Event.Result[]{Event.Result.DEFAULT};
        final String[] currentCase = new String[]{""};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((EntityMobGriefingEvent event) -> {
                if (sheepHolder[0] == null || event.getEntity() != sheepHolder[0]) {
                    return;
                }
                event.setResult(griefResult[0]);
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("result", event.getResult().name());
                ctx.recordEvent("EntityMobGriefingEvent", ev);
            });

            Sheep sheep = EntityType.SHEEP.create(level);
            if (sheep == null) {
                throw new IllegalStateException("Failed to create Sheep");
            }
            sheepHolder[0] = sheep;
            sheep.setPos(POS.getX() + 0.5, POS.getY(), POS.getZ() + 0.5);
            sheep.setNoAi(true);
            sheep.setNoGravity(true);
            EatBlockGoal goal = new EatBlockGoal(sheep);

            // Tall grass (#1.1)
            runCase(ctx, server, level, rules, goal, griefResult, currentCase,
                    "tall_grass_rule_false_allow", false, Event.Result.ALLOW, true);
            runCase(ctx, server, level, rules, goal, griefResult, currentCase,
                    "tall_grass_rule_true_deny", true, Event.Result.DENY, true);

            // Grass block (#2.1)
            runCase(ctx, server, level, rules, goal, griefResult, currentCase,
                    "grass_block_rule_false_allow", false, Event.Result.ALLOW, false);
            runCase(ctx, server, level, rules, goal, griefResult, currentCase,
                    "grass_block_rule_true_deny", true, Event.Result.DENY, false);
        } finally {
            rules.getRule(GameRules.RULE_MOBGRIEFING).set(origMobGriefing, server);
            if (sheepHolder[0] != null && !sheepHolder[0].isRemoved()) {
                sheepHolder[0].discard();
            }
            level.setBlock(POS, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(BELOW, Blocks.STONE.defaultBlockState(), 3);
        }
    }

    private static void runCase(ScenarioContext ctx, MinecraftServer server, ServerLevel level,
                                GameRules rules, EatBlockGoal goal,
                                Event.Result[] griefResult, String[] currentCase,
                                String caseName, boolean ruleVal, Event.Result result, boolean tallGrass) {
        currentCase[0] = caseName;
        griefResult[0] = result;
        rules.getRule(GameRules.RULE_MOBGRIEFING).set(ruleVal, server);
        if (tallGrass) {
            level.setBlock(BELOW, Blocks.DIRT.defaultBlockState(), 3);
            level.setBlock(POS, Blocks.GRASS.defaultBlockState(), 3);
        } else {
            level.setBlock(POS, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(BELOW, Blocks.GRASS_BLOCK.defaultBlockState(), 3);
        }
        goal.start();
        for (int i = 0; i < 40; i++) {
            goal.tick();
        }
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("blockAtPos", BuiltInRegistries.BLOCK.getKey(level.getBlockState(POS).getBlock()).toString());
        out.addProperty("blockBelow", BuiltInRegistries.BLOCK.getKey(level.getBlockState(BELOW).getBlock()).toString());
        ctx.recordReturn("EatBlockGoal.tick", out);
    }
}
