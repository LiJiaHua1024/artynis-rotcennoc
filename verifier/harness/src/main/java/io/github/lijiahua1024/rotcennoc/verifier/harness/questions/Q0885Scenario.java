package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.ZombieVillager;
import net.minecraft.world.entity.npc.Villager;
import net.minecraftforge.event.entity.living.LivingConversionEvent;

import java.util.List;
import java.util.UUID;

/**
 * Q0885: {@code net/minecraft/world/entity/monster/ZombieVillager#m_8119_} (tick).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/monster/ZombieVillager.java.patch#1.1}
 * (including {@code lambda$tick$2}): gating conversion completion on
 * {@code ForgeEventFactory.canLivingConvert(this, EntityType.VILLAGER, timer -> this.villagerConversionTime = timer)}.
 */
public final class Q0885Scenario implements QuestionScenario {
    private static final UUID CONVERTER_UUID = UUID.fromString("00000000-0000-4000-8000-000000000885");

    @Override
    public String questionId() {
        return "Q0885";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ZombieVillager zombie = null;
        final ZombieVillager[] zombieHolder = new ZombieVillager[]{null};
        final String[] currentCase = new String[]{""};
        final boolean[] cancelConvert = new boolean[]{false};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((LivingConversionEvent.Pre event) -> {
                if (zombieHolder[0] == null || event.getEntity() != zombieHolder[0]) {
                    return;
                }
                if (cancelConvert[0]) {
                    event.setCanceled(true);
                    event.setConversionTimer(42);
                }
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("outcome", EntityType.getKey(event.getOutcome()).toString());
                ev.addProperty("canceled", event.isCanceled());
                ctx.recordEvent("LivingConversionEvent.Pre", ev);
            });

            zombie = spawnZombie(level);
            zombieHolder[0] = zombie;

            // Case 1: Not converting -> ConversionTime stays -1.
            currentCase[0] = "not_converting";
            cancelConvert[0] = false;
            setConversionTime(zombie, -1);
            zombie.tick();
            recordState(ctx, level, currentCase[0], zombie);

            // Case 2: Converting with time remaining -> timer decrements without firing event.
            currentCase[0] = "converting_waiting";
            cancelConvert[0] = false;
            zombie.getRandom().setSeed(20270102L);
            setConversionTime(zombie, 50);
            zombie.tick();
            recordState(ctx, level, currentCase[0], zombie);

            // Case 3: Conversion timer hits 0, event canceled and timer reset via lambda$tick$2.
            currentCase[0] = "converting_canceled_reset_timer";
            cancelConvert[0] = true;
            setConversionTime(zombie, 1);
            zombie.tick();
            recordState(ctx, level, currentCase[0], zombie);

            // Case 4: Conversion timer hits 0, event allowed -> finishes conversion into Villager.
            currentCase[0] = "converting_allowed";
            cancelConvert[0] = false;
            setConversionTime(zombie, 1);
            zombie.tick();
            recordState(ctx, level, currentCase[0], zombie);
        } finally {
            if (zombie != null && !zombie.isRemoved()) {
                zombie.discard();
            }
            List<Villager> villagers = level.getEntitiesOfClass(Villager.class, QuestionArena.ARENA_BOX);
            for (Villager v : villagers) {
                v.discard();
            }
        }
    }

    private static ZombieVillager spawnZombie(ServerLevel level) {
        ZombieVillager zombie = EntityType.ZOMBIE_VILLAGER.create(level);
        if (zombie == null) {
            throw new IllegalStateException("Failed to create ZombieVillager");
        }
        zombie.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
        zombie.setNoAi(true);
        zombie.setNoGravity(true);
        zombie.setSilent(true);
        level.addFreshEntity(zombie);
        return zombie;
    }

    private static void setConversionTime(ZombieVillager zombie, int time) {
        CompoundTag tag = new CompoundTag();
        zombie.saveWithoutId(tag);
        tag.putInt("ConversionTime", time);
        if (time >= 0) {
            tag.putUUID("ConversionPlayer", CONVERTER_UUID);
        } else {
            tag.remove("ConversionPlayer");
        }
        zombie.readAdditionalSaveData(tag);
    }

    private static void recordState(ScenarioContext ctx, ServerLevel level, String caseName, ZombieVillager zombie) {
        CompoundTag saved = new CompoundTag();
        zombie.saveWithoutId(saved);
        int villagerCount = level.getEntitiesOfClass(Villager.class, QuestionArena.ARENA_BOX).size();
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("alive", zombie.isAlive());
        out.addProperty("removed", zombie.isRemoved());
        out.addProperty("converting", zombie.isConverting());
        out.addProperty("conversionTime", saved.getInt("ConversionTime"));
        out.addProperty("villagerCount", villagerCount);
        ctx.recordReturn("ZombieVillager.tick", out);
    }
}
