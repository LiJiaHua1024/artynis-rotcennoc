package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.Holder;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.GameType;
import net.minecraftforge.event.PlayLevelSoundEvent;

import java.util.ArrayList;
import java.util.List;

/**
 * Q0567: {@code net/minecraft/server/level/ServerLevel#m_262808_} (playSeededSound at position).
 *
 * <p>Covers {@code patches/net/minecraft/server/level/ServerLevel.java.patch#14.1}:
 * firing {@code PlayLevelSoundEvent.AtPosition}, returning early on cancel or null sound,
 * and using event-overridden sound, source, volume, and pitch.
 */
public final class Q0567Scenario implements QuestionScenario {
    private static final double SOUND_X = 2000.5;
    private static final double SOUND_Y = 100.5;
    private static final double SOUND_Z = 2000.5;

    @Override
    public String questionId() {
        return "Q0567";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer listener = QuestionArena.createFakePlayer(
                server, level, "Q0567Listener", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        List<String> received = new ArrayList<>();
        final boolean[] capture = new boolean[]{false};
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
            public void send(Packet<?> packet, PacketSendListener sendListener) {
                if (capture[0] && packet instanceof ClientboundSoundPacket sp) {
                    received.add(sp.getSound().value().getLocation()
                            + "|" + sp.getSource().name()
                            + "|" + NbtJson.f(sp.getVolume())
                            + "|" + NbtJson.f(sp.getPitch()));
                }
            }
        };
        listener.connection = new ServerGamePacketListenerImpl(server, conn, listener);

        final int[] mode = new int[]{0}; // 0=allow, 1=modify, 2=cancel, 3=nullSound
        final String[] currentCase = new String[]{""};
        List<ServerPlayer> playerList = server.getPlayerList().getPlayers();
        boolean added = false;
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((PlayLevelSoundEvent.AtPosition event) -> {
                if (!capture[0] || event.getLevel() != level) {
                    return;
                }
                if (mode[0] == 1) {
                    event.setSound(Holder.direct(SoundEvents.ANVIL_LAND));
                    event.setSource(SoundSource.MASTER);
                    event.setNewVolume(0.25f);
                    event.setNewPitch(1.75f);
                } else if (mode[0] == 2) {
                    event.setCanceled(true);
                } else if (mode[0] == 3) {
                    event.setSound(null);
                }
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("canceled", event.isCanceled());
                ev.addProperty("soundNull", event.getSound() == null);
                ev.addProperty("source", event.getSource().name());
                ev.addProperty("volume", NbtJson.f(event.getNewVolume()));
                ev.addProperty("pitch", NbtJson.f(event.getNewPitch()));
                ctx.recordEvent("PlayLevelSoundEvent.AtPosition", ev);
            });

            playerList.add(listener);
            added = true;

            runCase(ctx, level, received, capture, mode, currentCase, "allow", 0);
            runCase(ctx, level, received, capture, mode, currentCase, "modify", 1);
            runCase(ctx, level, received, capture, mode, currentCase, "cancel", 2);
            runCase(ctx, level, received, capture, mode, currentCase, "null_sound", 3);
        } finally {
            capture[0] = false;
            if (added) {
                playerList.remove(listener);
            }
        }
    }

    private static void runCase(ScenarioContext ctx, ServerLevel level, List<String> received,
                                boolean[] capture, int[] mode, String[] currentCase,
                                String caseName, int eventMode) {
        currentCase[0] = caseName;
        mode[0] = eventMode;
        received.clear();
        capture[0] = true;
        level.playSeededSound(
                null, SOUND_X, SOUND_Y, SOUND_Z,
                Holder.direct(SoundEvents.EXPERIENCE_ORB_PICKUP),
                SoundSource.PLAYERS, 0.5f, 1.2f, 42L);
        capture[0] = false;
        JsonArray arr = new JsonArray();
        for (String s : received) {
            arr.add(s);
        }
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.add("packets", arr);
        ctx.recordReturn("ServerLevel.playSeededSound", out);
    }
}
