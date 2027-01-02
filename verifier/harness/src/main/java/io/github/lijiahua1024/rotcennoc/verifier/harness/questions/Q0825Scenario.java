package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.monster.ZombifiedPiglin;
import net.minecraftforge.event.entity.living.LivingConversionEvent;

/**
 * Q0825: {@code net/minecraft/world/entity/animal/Pig#m_8038_} (thunderHit).
 *
 * <p>Covers {@code #1.1} ({@code ForgeEventFactory.canLivingConvert}) and {@code #2.1}
 * ({@code ForgeEventFactory.onLivingConvert}).
 */
public final class Q0825Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0825";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Difficulty savedDiff = level.getDifficulty();
        LightningBolt bolt = EntityType.LIGHTNING_BOLT.create(level);
        if (bolt == null) {
            throw new IllegalStateException("Failed to create LightningBolt");
        }
        final boolean[] cancelPre = new boolean[]{false};
        final Pig[] activePig = new Pig[]{null};
        final String[] currentCase = new String[]{""};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((LivingConversionEvent.Pre event) -> {
                if (activePig[0] == null || event.getEntity() != activePig[0]) {
                    return;
                }
                if (cancelPre[0]) {
                    // Invoke the conversion timer lambda so Pig#lambda$thunderHit$0 is covered.
                    event.setConversionTimer(10);
                    event.setCanceled(true);
                }
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("canceled", event.isCanceled());
                ctx.recordEvent("LivingConversionEvent.Pre", ev);
            });
            events.on((LivingConversionEvent.Post event) -> {
                if (activePig[0] == null || event.getEntity() != activePig[0]) {
                    return;
                }
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("outcomeIsZombifiedPiglin", event.getOutcome() instanceof ZombifiedPiglin);
                ctx.recordEvent("LivingConversionEvent.Post", ev);
            });

            runCase(ctx, server, level, bolt, activePig, cancelPre, currentCase, "cancel_convert", Difficulty.NORMAL, true);
            runCase(ctx, server, level, bolt, activePig, cancelPre, currentCase, "allow_convert", Difficulty.NORMAL, false);
            runCase(ctx, server, level, bolt, activePig, cancelPre, currentCase, "peaceful_skip", Difficulty.PEACEFUL, false);
        } finally {
            server.setDifficulty(savedDiff, true);
            clearPiglins(level);
            bolt.discard();
        }
    }

    private static void runCase(ScenarioContext ctx, MinecraftServer server, ServerLevel level,
                                LightningBolt bolt, Pig[] activePig, boolean[] cancelPre, String[] currentCase,
                                String caseName, Difficulty diff, boolean cancel) {
        clearPiglins(level);
        server.setDifficulty(diff, true);
        Pig pig = EntityType.PIG.create(level);
        if (pig == null) {
            throw new IllegalStateException("Failed to create Pig");
        }
        pig.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
        activePig[0] = pig;
        currentCase[0] = caseName;
        cancelPre[0] = cancel;
        pig.thunderHit(level, bolt);
        int piglins = level.getEntitiesOfClass(ZombifiedPiglin.class, QuestionArena.ARENA_BOX).size();
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("pigRemoved", pig.isRemoved());
        out.addProperty("zombifiedPiglinCount", piglins);
        ctx.recordReturn("Pig.thunderHit", out);
        pig.discard();
        clearPiglins(level);
    }

    private static void clearPiglins(ServerLevel level) {
        for (ZombifiedPiglin zp : level.getEntitiesOfClass(ZombifiedPiglin.class, QuestionArena.ARENA_BOX)) {
            zp.discard();
        }
    }
}
