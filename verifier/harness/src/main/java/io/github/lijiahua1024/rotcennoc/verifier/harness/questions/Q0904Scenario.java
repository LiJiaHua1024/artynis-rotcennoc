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
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.entity.monster.Witch;
import net.minecraft.world.entity.npc.Villager;
import net.minecraftforge.event.entity.living.LivingConversionEvent;

import java.util.List;

/**
 * Q0904: {@code net/minecraft/world/entity/npc/Villager#m_8038_} (thunderHit).
 *
 * <p>Covers both Forge edits in {@code Villager.java.patch}:
 * <ul>
 *   <li>#3.1: {@code ForgeEventFactory.canLivingConvert(this, EntityType.WITCH, ...)}</li>
 *   <li>#4.1: {@code ForgeEventFactory.onLivingConvert(this, witch)}</li>
 * </ul>
 */
public final class Q0904Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0904";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Difficulty origDifficulty = level.getDifficulty();
        final String[] currentCase = new String[]{""};
        final boolean[] cancelPre = new boolean[]{false};
        final Villager[] activeVillager = new Villager[]{null};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((LivingConversionEvent.Pre event) -> {
                if (activeVillager[0] == null || event.getEntity() != activeVillager[0]) {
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
                if (activeVillager[0] == null || event.getEntity() != activeVillager[0]) {
                    return;
                }
                JsonObject data = new JsonObject();
                data.addProperty("case", currentCase[0]);
                data.addProperty("outcomeType", BuiltInRegistries.ENTITY_TYPE.getKey(event.getOutcome().getType()).toString());
                ctx.recordEvent("LivingConversionEvent.Post", data);
            });

            // Case 1: PEACEFUL difficulty -> skipped entirely.
            runCase(server, level, ctx, currentCase, cancelPre, activeVillager,
                    "peaceful_no_convert", Difficulty.PEACEFUL, false);

            // Case 2: NORMAL difficulty, Pre allowed -> converts to witch and fires Pre + Post.
            runCase(server, level, ctx, currentCase, cancelPre, activeVillager,
                    "normal_allowed_convert", Difficulty.NORMAL, false);

            // Case 3: NORMAL difficulty, Pre canceled -> Forge aborts conversion without Post; vanilla still converts.
            runCase(server, level, ctx, currentCase, cancelPre, activeVillager,
                    "normal_pre_canceled", Difficulty.NORMAL, true);
        } finally {
            activeVillager[0] = null;
            discardWitches(level);
            server.setDifficulty(origDifficulty, true);
        }
    }

    private static void runCase(MinecraftServer server, ServerLevel level, ScenarioContext ctx,
                                String[] currentCase, boolean[] cancelPre, Villager[] activeVillager,
                                String caseName, Difficulty difficulty, boolean cancel) {
        discardWitches(level);
        server.setDifficulty(difficulty, true);

        Villager villager = EntityType.VILLAGER.create(level);
        LightningBolt bolt = EntityType.LIGHTNING_BOLT.create(level);
        if (villager == null || bolt == null) {
            throw new IllegalStateException("Failed to create Villager or LightningBolt");
        }
        villager.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
        villager.setNoAi(true);
        villager.setNoGravity(true);
        villager.setInvulnerable(true);
        level.addFreshEntity(villager);

        bolt.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
        bolt.setVisualOnly(true);

        currentCase[0] = caseName;
        cancelPre[0] = cancel;
        activeVillager[0] = villager;
        try {
            villager.thunderHit(level, bolt);
            List<Witch> witches = level.getEntitiesOfClass(Witch.class, QuestionArena.ARENA_BOX);
            JsonObject out = new JsonObject();
            out.addProperty("case", caseName);
            out.addProperty("difficulty", difficulty.getKey());
            out.addProperty("villagerRemoved", villager.isRemoved());
            out.addProperty("witchCount", witches.size());
            if (!witches.isEmpty()) {
                out.addProperty("witchPersistenceRequired", witches.get(0).isPersistenceRequired());
            }
            ctx.recordReturn("Villager.thunderHit", out);
        } finally {
            activeVillager[0] = null;
            if (!villager.isRemoved()) {
                villager.discard();
            }
            if (!bolt.isRemoved()) {
                bolt.discard();
            }
            discardWitches(level);
        }
    }

    private static void discardWitches(ServerLevel level) {
        for (Witch witch : level.getEntitiesOfClass(Witch.class, QuestionArena.ARENA_BOX)) {
            witch.discard();
        }
    }
}
