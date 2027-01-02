package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Ravager;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.event.entity.EntityMobGriefingEvent;
import net.minecraftforge.eventbus.api.Event;

/**
 * Q1221: {@code net/minecraft/world/level/block/CropBlock#m_7892_} (entityInside).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/CropBlock.java.patch#3.1}:
 * replacing {@code RULE_MOBGRIEFING} check with {@code ForgeEventFactory.getMobGriefingEvent}.
 */
public final class Q1221Scenario implements QuestionScenario {
    private static final BlockPos CROP_POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1221";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        GameRules rules = level.getGameRules();
        boolean origMobGriefing = rules.getBoolean(GameRules.RULE_MOBGRIEFING);
        Ravager ravager = EntityType.RAVAGER.create(level);
        Pig pig = EntityType.PIG.create(level);
        if (ravager == null || pig == null) {
            throw new IllegalStateException("Failed to create Ravager or Pig");
        }
        final Event.Result[] griefResult = new Event.Result[]{Event.Result.DEFAULT};
        final String[] currentCase = new String[]{""};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((EntityMobGriefingEvent event) -> {
                if (event.getEntity() != ravager) {
                    return;
                }
                event.setResult(griefResult[0]);
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("result", event.getResult().name());
                ctx.recordEvent("EntityMobGriefingEvent", ev);
            });

            runCase(ctx, server, level, rules, ravager, griefResult, currentCase,
                    "rule_false_allow", false, Event.Result.ALLOW);
            runCase(ctx, server, level, rules, ravager, griefResult, currentCase,
                    "rule_true_deny", true, Event.Result.DENY);
            runCase(ctx, server, level, rules, ravager, griefResult, currentCase,
                    "rule_true_default", true, Event.Result.DEFAULT);
            runCase(ctx, server, level, rules, ravager, griefResult, currentCase,
                    "rule_false_default", false, Event.Result.DEFAULT);
            runCase(ctx, server, level, rules, pig, griefResult, currentCase,
                    "non_ravager", true, Event.Result.DEFAULT);
        } finally {
            rules.getRule(GameRules.RULE_MOBGRIEFING).set(origMobGriefing, server);
            level.setBlock(CROP_POS, Blocks.AIR.defaultBlockState(), 3);
            for (ItemEntity item : level.getEntitiesOfClass(ItemEntity.class, QuestionArena.ARENA_BOX)) {
                item.discard();
            }
            ravager.discard();
            pig.discard();
        }
    }

    private static void runCase(ScenarioContext ctx, MinecraftServer server, ServerLevel level, GameRules rules,
                                Entity entity, Event.Result[] griefResult, String[] currentCase,
                                String caseName, boolean ruleVal, Event.Result result) {
        BlockState wheat = Blocks.WHEAT.defaultBlockState();
        level.setBlock(CROP_POS, wheat, 2);
        rules.getRule(GameRules.RULE_MOBGRIEFING).set(ruleVal, server);
        currentCase[0] = caseName;
        griefResult[0] = result;
        Blocks.WHEAT.entityInside(wheat, level, CROP_POS, entity);
        boolean destroyed = level.getBlockState(CROP_POS).isAir();
        for (ItemEntity item : level.getEntitiesOfClass(ItemEntity.class, QuestionArena.ARENA_BOX)) {
            item.discard();
        }
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("destroyed", destroyed);
        ctx.recordReturn("CropBlock.entityInside", out);
    }
}
