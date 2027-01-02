package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import io.netty.buffer.Unpooled;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundDisguisedChatPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerChatPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.network.protocol.game.ServerboundChatPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.GameType;
import net.minecraftforge.event.ServerChatEvent;

import java.util.BitSet;
import java.util.List;
import java.util.concurrent.locks.LockSupport;

/**
 * Q0606: {@code net/minecraft/server/network/ServerGamePacketListenerImpl#handleChat}.
 *
 * <p>Covers both Forge edits in {@code ServerGamePacketListenerImpl.java.patch}:
 * <ul>
 *   <li>#6.1: calling {@code ForgeHooks.getServerChatSubmittedDecorator().decorate(...)}</li>
 *   <li>#6.2: returning early without broadcasting when {@code decoratedContent == null} (canceled)</li>
 * </ul>
 * Constructs {@link ServerboundChatPacket} via {@link FriendlyByteBuf} to avoid referencing
 * forbidden {@code java.time.Instant}.
 */
public final class Q0606Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0606";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0606Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        List<ServerPlayer> players = server.getPlayerList().getPlayers();
        boolean added = false;

        final String[] currentCase = new String[]{""};
        final boolean[] cancelEvent = new boolean[]{false};
        final boolean[] modifyEvent = new boolean[]{false};
        final int[] eventCount = new int[]{0};
        final int[] chatPackets = new int[]{0};
        final String[] lastChatText = new String[]{""};
        final boolean[] disconnected = new boolean[]{false};

        ServerGamePacketListenerImpl prevConn = player.connection;
        Connection captureNet = new Connection(PacketFlow.SERVERBOUND) {
            @Override
            public boolean isConnected() {
                return true;
            }

            @Override
            public void send(Packet<?> packet) {
                send(packet, null);
            }

            @Override
            public void send(Packet<?> packet, PacketSendListener listener) {
                if (packet instanceof ClientboundPlayerChatPacket playerChat) {
                    chatPackets[0]++;
                    Component unsigned = playerChat.unsignedContent();
                    lastChatText[0] = unsigned != null ? unsigned.getString() : playerChat.body().content();
                } else if (packet instanceof ClientboundDisguisedChatPacket disguised) {
                    chatPackets[0]++;
                    lastChatText[0] = disguised.message().getString();
                } else if (packet instanceof ClientboundSystemChatPacket sys) {
                    String s = sys.content().getString();
                    if (s.contains("Q0606") || s.contains("hello")) {
                        chatPackets[0]++;
                        lastChatText[0] = s;
                    }
                }
            }

            @Override
            public void disconnect(Component reason) {
                disconnected[0] = true;
            }
        };
        ServerGamePacketListenerImpl listener = new ServerGamePacketListenerImpl(server, captureNet, player);
        player.connection = listener;

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((ServerChatEvent event) -> {
                if (event.getPlayer() != player) {
                    return;
                }
                eventCount[0]++;
                if (cancelEvent[0]) {
                    event.setCanceled(true);
                } else if (modifyEvent[0]) {
                    event.setMessage(Component.literal("Q0606_MODIFIED"));
                }
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("rawText", event.getRawText());
                ev.addProperty("canceled", event.isCanceled());
                ev.addProperty("message", event.getMessage().getString());
                ctx.recordEvent("ServerChatEvent", ev);
            });

            if (!players.contains(player)) {
                players.add(player);
                added = true;
            }

            runChatCase(server, listener, ctx, currentCase, cancelEvent, modifyEvent,
                    eventCount, chatPackets, lastChatText, disconnected,
                    "modify_message", "hello_q0606_one", 1000L, false, true);

            runChatCase(server, listener, ctx, currentCase, cancelEvent, modifyEvent,
                    eventCount, chatPackets, lastChatText, disconnected,
                    "cancel_message", "hello_q0606_two", 2000L, true, false);

            runChatCase(server, listener, ctx, currentCase, cancelEvent, modifyEvent,
                    eventCount, chatPackets, lastChatText, disconnected,
                    "allow_plain", "hello_q0606_three", 3000L, false, false);
        } finally {
            if (added) {
                players.remove(player);
            }
            player.connection = prevConn;
        }
    }

    private static void runChatCase(MinecraftServer server, ServerGamePacketListenerImpl listener,
                                    ScenarioContext ctx, String[] currentCase,
                                    boolean[] cancelEvent, boolean[] modifyEvent,
                                    int[] eventCount, int[] chatPackets, String[] lastChatText,
                                    boolean[] disconnected, String caseName, String text,
                                    long epochMillis, boolean cancel, boolean modify) {
        currentCase[0] = caseName;
        cancelEvent[0] = cancel;
        modifyEvent[0] = modify;
        eventCount[0] = 0;
        chatPackets[0] = 0;
        lastChatText[0] = "";
        disconnected[0] = false;

        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            buf.writeUtf(text, 256);
            buf.writeLong(epochMillis);
            buf.writeLong(12345L);
            buf.writeBoolean(false);
            buf.writeVarInt(0);
            buf.writeFixedBitSet(new BitSet(20), 20);
            listener.handleChat(new ServerboundChatPacket(buf));
        } finally {
            buf.release();
        }

        // Pump server tasks briefly so FutureChain chat tasks finish deterministically.
        for (int i = 0; i < 2000; i++) {
            boolean did = server.pollTask();
            if (chatPackets[0] > 0 || (cancel && eventCount[0] > 0 && i > 200 && !did)) {
                if (i > 50 && !did) {
                    break;
                }
            }
            if (!did) {
                LockSupport.parkNanos(200_000L);
            }
        }

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("eventCount", eventCount[0]);
        out.addProperty("chatPackets", chatPackets[0]);
        out.addProperty("lastChatText", lastChatText[0]);
        out.addProperty("disconnected", disconnected[0]);
        ctx.recordReturn("ServerGamePacketListenerImpl.handleChat", out);
    }
}
