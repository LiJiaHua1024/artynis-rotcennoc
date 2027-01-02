package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Ravager;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.event.entity.EntityMobGriefingEvent;
import net.minecraftforge.eventbus.api.Event;

/**
 * Q0872: {@code net/minecraft/world/entity/monster/Ravager#m_8107_} (aiStep).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/monster/Ravager.java.patch#1.1}:
 * replacing {@code GameRules.RULE_MOBGRIEFING} with {@code ForgeEventFactory.getMobGriefingEvent}.
 */
public final class Q0872Scenario implements QuestionScenario {
    private static final BlockPos LEAF_POS = QuestionArena.ORIGIN.offset(1, 0, 0);

    @Override
    public String questionId() {
        return "Q0872";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        GameRules rules = level.getGameRules();
        boolean origMobGriefing = rules.getBoolean(GameRules.RULE_MOBGRIEFING);
        final Ravager[] ravagerHolder = new Ravager[]{null};
        final Event.Result[] griefResult = new Event.Result[]{Event.Result.DEFAULT};
        final String[] currentCase = new String[]{""};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((EntityMobGriefingEvent event) -> {
                if (ravagerHolder[0] == null || event.getEntity() != ravagerHolder[0]) {
                    return;
                }
                event.setResult(griefResult[0]);
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("result", event.getResult().name());
                ctx.recordEvent("EntityMobGriefingEvent", ev);
            });

            Ravager ravager = EntityType.RAVAGER.create(level);
            if (ravager == null) {
                throw new IllegalStateException("Failed to create Ravager");
            }
            ravagerHolder[0] = ravager;
            ravager.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
            ravager.setNoAi(true);
            ravager.setNoGravity(true);

            runCase(ctx, server, level, rules, ravager, griefResult, currentCase,
                    "rule_false_allow", false, Event.Result.ALLOW, true);
            runCase(ctx, server, level, rules, ravager, griefResult, currentCase,
                    "rule_true_deny", true, Event.Result.DENY, true);
            runCase(ctx, server, level, rules, ravager, griefResult, currentCase,
                    "rule_true_default", true, Event.Result.DEFAULT, true);
            runCase(ctx, server, level, rules, ravager, griefResult, currentCase,
                    "no_collision", true, Event.Result.DEFAULT, false);
        } finally {
            rules.getRule(GameRules.RULE_MOBGRIEFING).set(origMobGriefing, server);
            if (ravagerHolder[0] != null && !ravagerHolder[0].isRemoved()) {
                ravagerHolder[0].discard();
            }
            level.setBlock(LEAF_POS, Blocks.AIR.defaultBlockState(), 3);
            for (ItemEntity item : level.getEntitiesOfClass(ItemEntity.class, QuestionArena.ARENA_BOX)) {
                item.discard();
            }
        }
    }

    private static void runCase(ScenarioContext ctx, MinecraftServer server, ServerLevel level,
                                GameRules rules, Ravager ravager,
                                Event.Result[] griefResult, String[] currentCase,
                                String caseName, boolean ruleVal, Event.Result result, boolean collided) {
        level.setBlock(LEAF_POS, Blocks.OAK_LEAVES.defaultBlockState(), 3);
        currentCase[0] = caseName;
        griefResult[0] = result;
        rules.getRule(GameRules.RULE_MOBGRIEFING).set(ruleVal, server);
        ravager.horizontalCollision = collided;
        ravager.aiStep();
        boolean leafGone = level.getBlockState(LEAF_POS).isAir();
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("leafGone", leafGone);
        ctx.recordReturn("Ravager.aiStep", out);
        for (ItemEntity item : level.getEntitiesOfClass(ItemEntity.class, QuestionArena.ARENA_BOX)) {
            item.discard();
        }
    }
}
