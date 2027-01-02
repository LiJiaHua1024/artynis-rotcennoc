package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.behavior.HarvestFarmland;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraftforge.event.entity.EntityMobGriefingEvent;
import net.minecraftforge.eventbus.api.Event;

import java.util.function.BiPredicate;

/**
 * Q0782: {@code net/minecraft/world/entity/ai/behavior/HarvestFarmland#m_6114_} (checkExtraStartConditions).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/ai/behavior/HarvestFarmland.java.patch#1.1}:
 * replacing {@code GameRules.RULE_MOBGRIEFING} with {@code ForgeEventFactory.getMobGriefingEvent}.
 */
public final class Q0782Scenario implements QuestionScenario {
    private static final BlockPos CROP_POS = QuestionArena.ORIGIN;
    private static final BlockPos SOIL_POS = QuestionArena.ORIGIN.below();

    @Override
    public String questionId() {
        return "Q0782";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        GameRules rules = level.getGameRules();
        boolean origMobGriefing = rules.getBoolean(GameRules.RULE_MOBGRIEFING);
        final Villager[] villagerHolder = new Villager[]{null};
        final Event.Result[] griefResult = new Event.Result[]{Event.Result.DEFAULT};
        final String[] currentCase = new String[]{""};

        var behavior = new HarvestFarmland() {
            @Override
            public boolean checkExtraStartConditions(ServerLevel l, Villager v) {
                return super.checkExtraStartConditions(l, v);
            }
        };

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((EntityMobGriefingEvent event) -> {
                if (villagerHolder[0] == null || event.getEntity() != villagerHolder[0]) {
                    return;
                }
                event.setResult(griefResult[0]);
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("result", event.getResult().name());
                ctx.recordEvent("EntityMobGriefingEvent", ev);
            });

            level.setBlock(SOIL_POS, Blocks.FARMLAND.defaultBlockState(), 3);
            level.setBlock(CROP_POS, Blocks.WHEAT.defaultBlockState().setValue(CropBlock.AGE, 7), 3);

            Villager villager = EntityType.VILLAGER.create(level);
            if (villager == null) {
                throw new IllegalStateException("Failed to create Villager");
            }
            villagerHolder[0] = villager;
            villager.setVillagerData(villager.getVillagerData().setProfession(VillagerProfession.FARMER));
            villager.setPos(CROP_POS.getX() + 0.5, CROP_POS.getY(), CROP_POS.getZ() + 0.5);
            villager.setNoAi(true);
            villager.setNoGravity(true);

            runCase(ctx, server, level, rules, behavior::checkExtraStartConditions, villager, griefResult, currentCase,
                    "rule_false_allow", false, Event.Result.ALLOW);
            runCase(ctx, server, level, rules, behavior::checkExtraStartConditions, villager, griefResult, currentCase,
                    "rule_true_deny", true, Event.Result.DENY);
            runCase(ctx, server, level, rules, behavior::checkExtraStartConditions, villager, griefResult, currentCase,
                    "rule_true_default", true, Event.Result.DEFAULT);
        } finally {
            rules.getRule(GameRules.RULE_MOBGRIEFING).set(origMobGriefing, server);
            if (villagerHolder[0] != null && !villagerHolder[0].isRemoved()) {
                villagerHolder[0].discard();
            }
            level.setBlock(CROP_POS, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(SOIL_POS, Blocks.STONE.defaultBlockState(), 3);
        }
    }

    private static void runCase(ScenarioContext ctx, MinecraftServer server, ServerLevel level,
                                GameRules rules, BiPredicate<ServerLevel, Villager> checkFn, Villager villager,
                                Event.Result[] griefResult, String[] currentCase,
                                String caseName, boolean ruleVal, Event.Result result) {
        currentCase[0] = caseName;
        griefResult[0] = result;
        rules.getRule(GameRules.RULE_MOBGRIEFING).set(ruleVal, server);
        boolean ok = checkFn.test(level, villager);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("ok", ok);
        ctx.recordReturn("HarvestFarmland.checkExtraStartConditions", out);
    }
}
