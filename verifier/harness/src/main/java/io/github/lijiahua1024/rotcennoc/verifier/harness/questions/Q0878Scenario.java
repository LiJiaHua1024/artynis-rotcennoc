package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.monster.ZombieVillager;
import net.minecraftforge.event.entity.living.LivingConversionEvent;

import java.util.List;

/**
 * Q0878: {@code net/minecraft/world/entity/monster/Zombie#m_214076_} (killedEntity).
 *
 * <p>Covers both Forge edits in {@code Zombie.java.patch}:
 * <ul>
 *   <li>#5.1: {@code ForgeEventFactory.canLivingConvert(target, EntityType.ZOMBIE_VILLAGER, ...)}</li>
 *   <li>#6.1: {@code ForgeEventFactory.onLivingConvert(target, zombievillager)}</li>
 * </ul>
 */
public final class Q0878Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0878";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Difficulty origDifficulty = level.getDifficulty();
        final String[] currentCase = new String[]{""};
        final boolean[] cancelPre = new boolean[]{false};
        final LivingEntity[] activeTarget = new LivingEntity[]{null};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((LivingConversionEvent.Pre event) -> {
                if (activeTarget[0] == null || event.getEntity() != activeTarget[0]) {
                    return;
                }
                if (cancelPre[0]) {
                    event.setConversionTimer(10);
                    event.setCanceled(true);
                }
                JsonObject data = new JsonObject();
                data.addProperty("case", currentCase[0]);
                data.addProperty("outcomeType", BuiltInRegistries.ENTITY_TYPE.getKey(event.getOutcome()).toString());
                data.addProperty("canceled", event.isCanceled());
                ctx.recordEvent("LivingConversionEvent.Pre", data);
            });

            events.on((LivingConversionEvent.Post event) -> {
                if (activeTarget[0] == null || event.getEntity() != activeTarget[0]) {
                    return;
                }
                JsonObject data = new JsonObject();
                data.addProperty("case", currentCase[0]);
                data.addProperty("outcomeType", BuiltInRegistries.ENTITY_TYPE.getKey(event.getOutcome().getType()).toString());
                ctx.recordEvent("LivingConversionEvent.Post", data);
            });

            runCase(server, level, ctx, currentCase, cancelPre, activeTarget,
                    "hard_villager_allowed", Difficulty.HARD, true, false);
            runCase(server, level, ctx, currentCase, cancelPre, activeTarget,
                    "hard_villager_canceled", Difficulty.HARD, true, true);
            runCase(server, level, ctx, currentCase, cancelPre, activeTarget,
                    "easy_villager", Difficulty.EASY, true, false);
            runCase(server, level, ctx, currentCase, cancelPre, activeTarget,
                    "hard_pig_no_convert", Difficulty.HARD, false, false);
        } finally {
            activeTarget[0] = null;
            discardZombieVillagers(level);
            server.setDifficulty(origDifficulty, true);
        }
    }

    private static void runCase(MinecraftServer server, ServerLevel level, ScenarioContext ctx,
                                String[] currentCase, boolean[] cancelPre, LivingEntity[] activeTarget,
                                String caseName, Difficulty difficulty, boolean isVillager, boolean cancel) {
        discardZombieVillagers(level);
        server.setDifficulty(difficulty, true);

        Zombie zombie = EntityType.ZOMBIE.create(level);
        Mob target = isVillager ? EntityType.VILLAGER.create(level) : new Pig(EntityType.PIG, level);
        if (zombie == null || target == null) {
            throw new IllegalStateException("Failed to create Zombie or target");
        }
        zombie.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
        zombie.setNoAi(true);
        zombie.setNoGravity(true);
        zombie.setSilent(true);

        target.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 1.0);
        target.setNoAi(true);
        target.setNoGravity(true);
        level.addFreshEntity(target);

        currentCase[0] = caseName;
        cancelPre[0] = cancel;
        activeTarget[0] = target;
        try {
            boolean result = zombie.killedEntity(level, target);
            List<ZombieVillager> converted = level.getEntitiesOfClass(ZombieVillager.class, QuestionArena.ARENA_BOX);
            JsonObject out = new JsonObject();
            out.addProperty("case", caseName);
            out.addProperty("returned", result);
            out.addProperty("targetRemoved", target.isRemoved());
            out.addProperty("convertedCount", converted.size());
            ctx.recordReturn("Zombie.killedEntity", out);
        } finally {
            activeTarget[0] = null;
            if (!target.isRemoved()) {
                target.discard();
            }
            zombie.discard();
            discardZombieVillagers(level);
        }
    }

    private static void discardZombieVillagers(ServerLevel level) {
        for (ZombieVillager zv : level.getEntitiesOfClass(ZombieVillager.class, QuestionArena.ARENA_BOX)) {
            zv.discard();
        }
    }
}
