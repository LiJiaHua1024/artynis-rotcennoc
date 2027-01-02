package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.ZombieVillager;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.level.GameType;
import net.minecraftforge.event.entity.living.LivingConversionEvent;

import java.util.List;

/**
 * Q0884: {@code net/minecraft/world/entity/monster/ZombieVillager#m_34398_} (finishConversion).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/monster/ZombieVillager.java.patch#2.1}:
 * {@code ForgeEventFactory.onLivingConvert(this, villager);}.
 */
public final class Q0884Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0884";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        QuestionArena.clearArena(level);
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0884Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);

        final LivingEntity[] converted = new LivingEntity[]{null};
        final String[] currentCase = new String[]{""};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((LivingConversionEvent.Post event) -> {
                if (!(event.getEntity() instanceof ZombieVillager)) {
                    return;
                }
                LivingEntity outcome = event.getOutcome();
                converted[0] = outcome;
                MobEffectInstance confusion = outcome.getEffect(MobEffects.CONFUSION);
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("sourceType", BuiltInRegistries.ENTITY_TYPE.getKey(event.getEntity().getType()).toString());
                ev.addProperty("outcomeType", BuiltInRegistries.ENTITY_TYPE.getKey(outcome.getType()).toString());
                ev.addProperty("outcomeHasConfusion", confusion != null);
                ev.addProperty("confusionDuration", confusion != null ? confusion.getDuration() : -1);
                ev.addProperty("confusionAmplifier", confusion != null ? confusion.getAmplifier() : -1);
                ctx.recordEvent("LivingConversionEvent.Post", ev);
            });

            runCase(level, player, "not_silent", false, currentCase, converted, ctx);
            runCase(level, player, "silent", true, currentCase, converted, ctx);
        } finally {
            if (converted[0] != null) {
                converted[0].discard();
            }
            QuestionArena.clearArena(level);
        }
    }

    private static void runCase(ServerLevel level, ServerPlayer player, String caseName, boolean silent,
                                String[] currentCase, LivingEntity[] converted, ScenarioContext ctx) {
        currentCase[0] = caseName;
        converted[0] = null;

        ZombieVillager zv = new ZombieVillager(EntityType.ZOMBIE_VILLAGER, level);
        zv.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
        zv.setNoAi(true);
        zv.setPersistenceRequired();
        zv.setSilent(silent);
        CompoundTag nbt = new CompoundTag();
        nbt.putInt("ConversionTime", 1);
        nbt.putUUID("ConversionPlayer", player.getUUID());
        zv.readAdditionalSaveData(nbt);
        level.addFreshEntity(zv);

        try {
            zv.tick();
            List<Villager> villagers = level.getEntitiesOfClass(Villager.class, QuestionArena.ARENA_BOX);
            JsonObject out = new JsonObject();
            out.addProperty("case", caseName);
            out.addProperty("sourceRemoved", zv.isRemoved());
            out.addProperty("postEventFired", converted[0] != null);
            out.addProperty("spawnedVillagerCount", villagers.size());
            if (!villagers.isEmpty()) {
                out.addProperty("spawnedHasConfusion", villagers.get(0).hasEffect(MobEffects.CONFUSION));
            }
            ctx.recordReturn("ZombieVillager.finishConversion", out);
        } finally {
            zv.discard();
            for (Villager v : level.getEntitiesOfClass(Villager.class, QuestionArena.ARENA_BOX)) {
                v.discard();
            }
            converted[0] = null;
        }
    }
}
