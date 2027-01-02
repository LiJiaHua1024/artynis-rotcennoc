package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.Cow;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.event.entity.EntityMobGriefingEvent;
import net.minecraftforge.eventbus.api.Event;

import java.util.List;

/**
 * Q0737: {@code net/minecraft/world/entity/LivingEntity#createWitherRose}.
 *
 * <p>Covers {@code LivingEntity.java.patch#25.1} ({@code ForgeEventFactory.getMobGriefingEvent})
 * and {@code #25.2} ({@code isEmptyBlock} replacing {@code isAir}).
 */
public final class Q0737Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0737";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        BlockPos groundPos = QuestionArena.ORIGIN;
        BlockPos rosePos = groundPos.above();
        BlockState prevGround = level.getBlockState(groundPos);
        BlockState prevRose = level.getBlockState(rosePos);
        GameRules.BooleanValue mobGriefing = level.getGameRules().getRule(GameRules.RULE_MOBGRIEFING);
        boolean prevGriefing = mobGriefing.get();

        WitherBoss wither = EntityType.WITHER.create(level);
        Zombie zombie = EntityType.ZOMBIE.create(level);
        if (wither == null || zombie == null) {
            throw new IllegalStateException("Failed to create test mobs for Q0737");
        }
        wither.setPos(rosePos.getX() + 0.5, rosePos.getY(), rosePos.getZ() + 0.5);
        zombie.setPos(rosePos.getX() + 0.5, rosePos.getY(), rosePos.getZ() + 0.5);

        String[] currentCase = {""};
        Event.Result[] resultOverride = {Event.Result.DEFAULT};
        int[] eventCount = {0};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((EntityMobGriefingEvent event) -> {
                if (event.getEntity() == wither || event.getEntity() == zombie) {
                    eventCount[0]++;
                    event.setResult(resultOverride[0]);
                    JsonObject out = new JsonObject();
                    out.addProperty("case", currentCase[0]);
                    out.addProperty("override", resultOverride[0].name());
                    out.addProperty("isWither", event.getEntity() == wither);
                    ctx.recordEvent("EntityMobGriefingEvent", out);
                }
            });

            // Case 1: non-wither killer.
            runCase(ctx, level, groundPos, rosePos, mobGriefing, zombie, Blocks.DIRT.defaultBlockState(),
                    Blocks.AIR.defaultBlockState(), true, Event.Result.DEFAULT, currentCase, resultOverride, eventCount, "zombie_killer");

            // Case 2: wither killer, rule=true, DEFAULT -> plants wither rose.
            runCase(ctx, level, groundPos, rosePos, mobGriefing, wither, Blocks.DIRT.defaultBlockState(),
                    Blocks.AIR.defaultBlockState(), true, Event.Result.DEFAULT, currentCase, resultOverride, eventCount, "wither_true_default");

            // Case 3: wither killer, rule=false, DEFAULT -> drops wither rose item.
            runCase(ctx, level, groundPos, rosePos, mobGriefing, wither, Blocks.DIRT.defaultBlockState(),
                    Blocks.AIR.defaultBlockState(), false, Event.Result.DEFAULT, currentCase, resultOverride, eventCount, "wither_false_default");

            // Case 4: wither killer, rule=false, ALLOW -> plants wither rose (catches #25.1).
            runCase(ctx, level, groundPos, rosePos, mobGriefing, wither, Blocks.DIRT.defaultBlockState(),
                    Blocks.AIR.defaultBlockState(), false, Event.Result.ALLOW, currentCase, resultOverride, eventCount, "wither_false_allow");

            // Case 5: wither killer, rule=true, DENY -> drops wither rose item (catches #25.1).
            runCase(ctx, level, groundPos, rosePos, mobGriefing, wither, Blocks.DIRT.defaultBlockState(),
                    Blocks.AIR.defaultBlockState(), true, Event.Result.DENY, currentCase, resultOverride, eventCount, "wither_true_deny");

            // Case 6: wither killer, rule=true, occupied by grass -> cannot plant (isEmptyBlock == false).
            runCase(ctx, level, groundPos, rosePos, mobGriefing, wither, Blocks.DIRT.defaultBlockState(),
                    Blocks.GRASS.defaultBlockState(), true, Event.Result.DEFAULT, currentCase, resultOverride, eventCount, "wither_occupied_grass");

            // Case 7: wither killer, rule=true, glass below -> cannot survive.
            runCase(ctx, level, groundPos, rosePos, mobGriefing, wither, Blocks.GLASS.defaultBlockState(),
                    Blocks.AIR.defaultBlockState(), true, Event.Result.DEFAULT, currentCase, resultOverride, eventCount, "wither_glass_below");

            // Case 8: null killer.
            runCase(ctx, level, groundPos, rosePos, mobGriefing, null, Blocks.DIRT.defaultBlockState(),
                    Blocks.AIR.defaultBlockState(), true, Event.Result.DEFAULT, currentCase, resultOverride, eventCount, "null_killer");
        } finally {
            mobGriefing.set(prevGriefing, server);
            level.setBlock(rosePos, prevRose, 2);
            level.setBlock(groundPos, prevGround, 2);
            cleanupRoseItems(level, rosePos);
            wither.discard();
            zombie.discard();
        }
    }

    private static void runCase(
            ScenarioContext ctx,
            ServerLevel level,
            BlockPos groundPos,
            BlockPos rosePos,
            GameRules.BooleanValue mobGriefing,
            LivingEntity killer,
            BlockState ground,
            BlockState occupy,
            boolean ruleValue,
            Event.Result override,
            String[] currentCase,
            Event.Result[] resultOverride,
            int[] eventCount,
            String caseName) {
        currentCase[0] = caseName;
        resultOverride[0] = override;
        eventCount[0] = 0;
        mobGriefing.set(ruleValue, level.getServer());
        level.setBlock(groundPos, ground, 2);
        level.setBlock(rosePos, occupy, 2);
        cleanupRoseItems(level, rosePos);

        Cow cow = EntityType.COW.create(level);
        if (cow == null) {
            throw new IllegalStateException("Failed to create Cow for Q0737");
        }
        cow.setPos(rosePos.getX() + 0.5, rosePos.getY(), rosePos.getZ() + 0.5);
        level.addFreshEntity(cow);
        try {
            if (killer != null) {
                cow.setLastHurtByMob(killer);
                cow.die(level.damageSources().mobAttack(killer));
            } else {
                cow.die(level.damageSources().generic());
            }
            boolean planted = level.getBlockState(rosePos).is(Blocks.WITHER_ROSE);
            int droppedRoseItems = countRoseItems(level, rosePos);
            JsonObject out = new JsonObject();
            out.addProperty("case", caseName);
            out.addProperty("planted", planted);
            out.addProperty("droppedRoseItems", droppedRoseItems);
            out.addProperty("eventCount", eventCount[0]);
            ctx.recordReturn("LivingEntity.createWitherRose", out);
        } finally {
            cow.discard();
            cleanupRoseItems(level, rosePos);
        }
    }

    private static int countRoseItems(ServerLevel level, BlockPos pos) {
        List<ItemEntity> items = level.getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(2.0),
                item -> item.getItem().is(Items.WITHER_ROSE));
        int total = 0;
        for (ItemEntity item : items) {
            total += item.getItem().getCount();
        }
        return total;
    }

    private static void cleanupRoseItems(ServerLevel level, BlockPos pos) {
        List<ItemEntity> items = level.getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(2.0));
        for (ItemEntity item : items) {
            item.discard();
        }
    }
}
