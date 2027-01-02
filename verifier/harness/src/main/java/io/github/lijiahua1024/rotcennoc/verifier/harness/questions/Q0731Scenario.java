package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraftforge.event.entity.living.LivingExperienceDropEvent;

/**
 * Q0731: {@code net/minecraft/world/entity/LivingEntity#m_6126_} (dropExperience).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/LivingEntity.java.patch#49.1}:
 * delegating dropped XP amount to {@code ForgeEventFactory.getExperienceDrop(...)}.
 */
public final class Q0731Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0731";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        GameRules rules = level.getGameRules();
        boolean origMobLoot = rules.getBoolean(GameRules.RULE_DOMOBLOOT);
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0731Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        var zombie = new Zombie(EntityType.ZOMBIE, level) {
            @Override
            public void dropExperience() {
                super.dropExperience();
            }
        };
        zombie.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
        zombie.setNoAi(true);
        zombie.setNoGravity(true);

        final int[] overrideXp = new int[]{42};
        final boolean[] cancelEvent = new boolean[]{false};
        final String[] currentCase = new String[]{""};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((LivingExperienceDropEvent event) -> {
                if (event.getEntity() != zombie) {
                    return;
                }
                if (cancelEvent[0]) {
                    event.setCanceled(true);
                } else {
                    event.setDroppedExperience(overrideXp[0]);
                }
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("canceled", event.isCanceled());
                ev.addProperty("droppedExperience", event.getDroppedExperience());
                ctx.recordEvent("LivingExperienceDropEvent", ev);
            });

            rules.getRule(GameRules.RULE_DOMOBLOOT).set(true, server);
            zombie.hurt(level.damageSources().playerAttack(player), 1.0f);

            clearOrbs(level);
            currentCase[0] = "modify_xp";
            cancelEvent[0] = false;
            overrideXp[0] = 42;
            zombie.dropExperience();
            int totalModified = sumOrbs(level);
            clearOrbs(level);
            record(ctx, currentCase[0], totalModified);

            currentCase[0] = "cancel_xp";
            cancelEvent[0] = true;
            zombie.dropExperience();
            int totalCanceled = sumOrbs(level);
            clearOrbs(level);
            record(ctx, currentCase[0], totalCanceled);
        } finally {
            rules.getRule(GameRules.RULE_DOMOBLOOT).set(origMobLoot, server);
            clearOrbs(level);
            zombie.discard();
        }
    }

    private static void clearOrbs(ServerLevel level) {
        for (ExperienceOrb orb : level.getEntitiesOfClass(ExperienceOrb.class, QuestionArena.ARENA_BOX)) {
            orb.discard();
        }
    }

    private static int sumOrbs(ServerLevel level) {
        int sum = 0;
        for (ExperienceOrb orb : level.getEntitiesOfClass(ExperienceOrb.class, QuestionArena.ARENA_BOX)) {
            sum += orb.getValue();
        }
        return sum;
    }

    private static void record(ScenarioContext ctx, String caseName, int totalXp) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("totalXp", totalXp);
        ctx.recordReturn("LivingEntity.dropExperience", out);
    }
}
