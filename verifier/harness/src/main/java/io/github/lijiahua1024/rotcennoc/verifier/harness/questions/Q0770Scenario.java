package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraftforge.event.entity.living.LivingChangeTargetEvent;

import java.util.function.Consumer;

/**
 * Q0770: {@code net/minecraft/world/entity/Mob#m_6710_} (setTarget).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/Mob.java.patch#2.1}:
 * posts {@link LivingChangeTargetEvent} and honors cancellation and target replacement.
 */
public final class Q0770Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0770";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Zombie zombie = new Zombie(EntityType.ZOMBIE, level);
        Pig pig1 = new Pig(EntityType.PIG, level);
        Pig pig2 = new Pig(EntityType.PIG, level);
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            final int[] mode = new int[]{0};
            events.on((Consumer<LivingChangeTargetEvent>) event -> {
                if (event.getEntity() == zombie) {
                    if (mode[0] == 1) {
                        event.setCanceled(true);
                    } else if (mode[0] == 2) {
                        event.setNewTarget(pig2);
                    }
                }
            });

            // Case 1: canceled -> target stays null.
            mode[0] = 1;
            zombie.setTarget(null);
            zombie.setTarget(pig1);
            record(ctx, "cancel", zombie.getTarget(), pig1, pig2);

            // Case 2: redirected to pig2 -> target becomes pig2.
            mode[0] = 2;
            zombie.setTarget(null);
            zombie.setTarget(pig1);
            record(ctx, "redirect", zombie.getTarget(), pig1, pig2);

            // Case 3: untouched -> target becomes pig1.
            mode[0] = 0;
            zombie.setTarget(null);
            zombie.setTarget(pig1);
            record(ctx, "allow", zombie.getTarget(), pig1, pig2);
        } finally {
            zombie.discard();
            pig1.discard();
            pig2.discard();
        }
    }

    private static void record(ScenarioContext ctx, String caseName, Object target, Pig pig1, Pig pig2) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("isNull", target == null);
        out.addProperty("isPig1", target == pig1);
        out.addProperty("isPig2", target == pig2);
        ctx.recordReturn("Mob.setTarget", out);
    }
}
