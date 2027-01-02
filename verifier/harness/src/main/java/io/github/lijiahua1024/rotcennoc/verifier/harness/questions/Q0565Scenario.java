package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundSoundEntityPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.level.GameType;
import net.minecraftforge.event.PlayLevelSoundEvent;
import org.jetbrains.annotations.Nullable;

/**
 * Q0565: {@code net/minecraft/server/level/ServerLevel#m_213890_} (playSeededSound at entity).
 *
 * <p>Covers {@code ServerLevel.java.patch#14.2}: firing {@link PlayLevelSoundEvent.AtEntity},
 * aborting when canceled or sound is null, and applying modified sound, source, volume, and pitch
 * to the broadcast {@link ClientboundSoundEntityPacket}.
 */
public final class Q0565Scenario implements QuestionScenario {
    private static final long FIXED_SOUND_SEED = 42L;

    @Override
    public String questionId() {
        return "Q0565";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer listener = QuestionArena.createFakePlayer(
                server, level, "Q0565Listener", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx, false);
        Pig target = EntityType.PIG.create(level);
        if (target == null) {
            throw new IllegalStateException("Failed to create Pig");
        }
        target.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
        target.setNoAi(true);
        target.setNoGravity(true);

        final String[] currentCase = new String[]{""};
        final int[] packetCount = new int[]{0};

        Connection conn = new Connection(PacketFlow.SERVERBOUND) {
            @Override
            public boolean isConnected() {
                return true;
            }

            @Override
            public void send(Packet<?> packet) {
                send(packet, null);
            }

            @Override
            public void send(Packet<?> packet, @Nullable PacketSendListener sendListener) {
                if (packet instanceof ClientboundSoundEntityPacket pkt) {
                    packetCount[0]++;
                    JsonObject data = new JsonObject();
                    data.addProperty("case", currentCase[0]);
                    data.addProperty("sound", pkt.getSound().value().getLocation().toString());
                    data.addProperty("source", pkt.getSource().name());
                    data.addProperty("volume", NbtJson.f(pkt.getVolume()));
                    data.addProperty("pitch", NbtJson.f(pkt.getPitch()));
                    data.addProperty("seed", pkt.getSeed());
                    data.addProperty("matchesTarget", pkt.getId() == target.getId());
                    ctx.recordPacket("ClientboundSoundEntityPacket", data);
                }
            }
        };
        listener.connection = new ServerGamePacketListenerImpl(server, conn, listener);

        final String[] mode = new String[]{"allow"};
        boolean playerAdded = false;
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            server.getPlayerList().getPlayers().add(listener);
            playerAdded = true;

            events.on((PlayLevelSoundEvent.AtEntity event) -> {
                if (event.getEntity() != target) {
                    return;
                }
                if ("modify".equals(mode[0])) {
                    event.setSound(BuiltInRegistries.SOUND_EVENT.wrapAsHolder(SoundEvents.BELL_BLOCK));
                    event.setSource(SoundSource.RECORDS);
                    event.setNewVolume(0.75F);
                    event.setNewPitch(1.5F);
                } else if ("cancel".equals(mode[0])) {
                    event.setCanceled(true);
                } else if ("null_sound".equals(mode[0])) {
                    event.setSound(null);
                }
                JsonObject data = new JsonObject();
                data.addProperty("case", currentCase[0]);
                if (event.getSound() != null) {
                    data.addProperty("sound", event.getSound().value().getLocation().toString());
                } else {
                    data.add("sound", JsonNull.INSTANCE);
                }
                data.addProperty("source", event.getSource().name());
                data.addProperty("newVolume", NbtJson.f(event.getNewVolume()));
                data.addProperty("newPitch", NbtJson.f(event.getNewPitch()));
                data.addProperty("canceled", event.isCanceled());
                ctx.recordEvent("PlayLevelSoundEvent.AtEntity", data);
            });

            runCase(ctx, level, target, currentCase, mode, packetCount, "allow");
            runCase(ctx, level, target, currentCase, mode, packetCount, "modify");
            runCase(ctx, level, target, currentCase, mode, packetCount, "cancel");
            runCase(ctx, level, target, currentCase, mode, packetCount, "null_sound");
        } finally {
            if (playerAdded) {
                server.getPlayerList().getPlayers().remove(listener);
            }
            target.discard();
        }
    }

    private static void runCase(ScenarioContext ctx, ServerLevel level, Pig target,
                                String[] currentCase, String[] mode, int[] packetCount, String caseName) {
        currentCase[0] = caseName;
        mode[0] = caseName;
        packetCount[0] = 0;

        level.playSeededSound(
                null,
                target,
                BuiltInRegistries.SOUND_EVENT.wrapAsHolder(SoundEvents.PIG_AMBIENT),
                SoundSource.NEUTRAL,
                1.0F,
                1.0F,
                FIXED_SOUND_SEED
        );

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("packetsSent", packetCount[0]);
        ctx.recordReturn("ServerLevel.playSeededSound", out);
    }
}
