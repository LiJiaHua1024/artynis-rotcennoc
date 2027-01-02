package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.Drowned;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraftforge.event.entity.living.LivingConversionEvent;

/**
 * Q0880: {@code net/minecraft/world/entity/monster/Zombie#m_34310_} (convertToZombieType).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/monster/Zombie.java.patch#2.1}:
 * firing {@code ForgeEventFactory.onLivingConvert(this, zombie)}.
 */
public final class Q0880Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0880";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        var zombie = new Zombie(EntityType.ZOMBIE, level) {
            @Override
            public void convertToZombieType(EntityType<? extends Zombie> entityType) {
                super.convertToZombieType(entityType);
            }
        };
        zombie.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
        zombie.setNoAi(true);
        final int[] postCount = new int[]{0};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((LivingConversionEvent.Post event) -> {
                if (event.getEntity() != zombie) {
                    return;
                }
                postCount[0]++;
                JsonObject ev = new JsonObject();
                ev.addProperty("outcomeIsDrowned", event.getOutcome() instanceof Drowned);
                ctx.recordEvent("LivingConversionEvent.Post", ev);
            });
            zombie.convertToZombieType(EntityType.DROWNED);
            JsonObject out = new JsonObject();
            out.addProperty("postCount", postCount[0]);
            out.addProperty("zombieRemoved", zombie.isRemoved());
            ctx.recordReturn("Zombie.convertToZombieType", out);
        } finally {
            zombie.discard();
            for (Drowned d : level.getEntitiesOfClass(Drowned.class, QuestionArena.ARENA_BOX)) {
                d.discard();
            }
        }
    }
}
