package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.stats.Stat;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Q0755: {@code net/minecraft/world/entity/LivingEntity#m_6515_} (getDamageAfterMagicAbsorb).
 *
 * <p>Covers {@code LivingEntity.java.patch#33.1} and {@code #33.2}: calling
 * {@code awardStat(Stats.CUSTOM.get(stat), amount)} instead of {@code awardStat(stat, amount)}
 * for both the damaged {@link ServerPlayer} and an attacking {@link ServerPlayer}.
 */
public final class Q0755Scenario implements QuestionScenario {
    private static final UUID VICTIM_UUID = UUID.fromString("00000000-0000-4000-8000-000000000755");
    private static final UUID ATTACKER_UUID = UUID.fromString("00000000-0000-4000-8000-000000000756");

    @Override
    public String questionId() {
        return "Q0755";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        final List<String> victimCalls = new ArrayList<>();
        ProbePlayer victim = new ProbePlayer(server, level, new GameProfile(VICTIM_UUID, "Q0755Victim")) {
            @Override
            public void awardStat(ResourceLocation stat, int amount) {
                victimCalls.add("rl:" + stat + "=" + amount);
            }

            @Override
            public void awardStat(Stat<?> stat, int amount) {
                victimCalls.add("stat:" + stat.getName() + "=" + amount);
            }
        };
        final List<String> attackerCalls = new ArrayList<>();
        ServerPlayer attacker = new ServerPlayer(server, level, new GameProfile(ATTACKER_UUID, "Q0755Attacker")) {
            @Override
            public void awardStat(ResourceLocation stat, int amount) {
                attackerCalls.add("rl:" + stat + "=" + amount);
            }

            @Override
            public void awardStat(Stat<?> stat, int amount) {
                attackerCalls.add("stat:" + stat.getName() + "=" + amount);
            }
        };
        ProbePig pig = new ProbePig(level);
        Connection dummyConn = new Connection(PacketFlow.SERVERBOUND) {
            @Override
            public boolean isConnected() {
                return true;
            }

            @Override
            public void send(Packet<?> packet, PacketSendListener listener) {
            }
        };
        victim.connection = new ServerGamePacketListenerImpl(server, dummyConn, victim);
        attacker.connection = new ServerGamePacketListenerImpl(server, dummyConn, attacker);

        try {
            // Case 1 (#33.1): ServerPlayer victim with Resistance II takes generic damage.
            victim.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 200, 1));
            float afterVictim = victim.callMagicAbsorb(level.damageSources().generic(), 10.0F);
            recordCase(ctx, "player_victim_resisted", afterVictim, victimCalls);

            // Case 2 (#33.2): Pig victim with Resistance II hit by ServerPlayer attacker.
            pig.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 200, 1));
            float afterPig = pig.callMagicAbsorb(level.damageSources().playerAttack(attacker), 10.0F);
            recordCase(ctx, "player_attacker_resisted", afterPig, attackerCalls);
        } finally {
            pig.discard();
        }
    }

    private static void recordCase(ScenarioContext ctx, String caseName, float dmgAfter, List<String> calls) {
        JsonArray arr = new JsonArray();
        for (String c : calls) {
            arr.add(c);
        }
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("damageAfter", NbtJson.f(dmgAfter));
        out.add("calls", arr);
        ctx.recordReturn("LivingEntity.getDamageAfterMagicAbsorb", out);
    }

    private static class ProbePlayer extends ServerPlayer {
        ProbePlayer(MinecraftServer server, ServerLevel level, GameProfile profile) {
            super(server, level, profile);
        }

        float callMagicAbsorb(DamageSource source, float amount) {
            return this.getDamageAfterMagicAbsorb(source, amount);
        }
    }

    private static final class ProbePig extends Pig {
        ProbePig(Level level) {
            super(EntityType.PIG, level);
        }

        float callMagicAbsorb(DamageSource source, float amount) {
            return this.getDamageAfterMagicAbsorb(source, amount);
        }
    }
}
