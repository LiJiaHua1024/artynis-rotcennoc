package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.testmod.TestNetwork;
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
import net.minecraft.network.protocol.game.ServerboundCustomPayloadPacket;
import net.minecraft.network.protocol.login.ServerboundCustomQueryPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.network.ServerLoginPacketListenerImpl;
import net.minecraftforge.network.NetworkDirection;

/**
 * Q0612: {@code net/minecraft/server/network/ServerLoginPacketListenerImpl#handleCustomQueryPacket}.
 *
 * <p>Covers {@code ServerLoginPacketListenerImpl.java.patch#7.1}:
 * {@code if (!NetworkHooks.onCustomPayload(packet, this.connection)) this.disconnect(...)}.
 * Uses {@link TestNetwork#CHANNEL_ID} (already registered during mod loading) for the handled
 * branch and overrides {@code getUserName()} to avoid {@code DualStackUtils.getAddressString(null)}.
 */
public final class Q0612Scenario implements QuestionScenario {
    private static final ResourceLocation UNKNOWN_CHANNEL =
            new ResourceLocation(TestMod.MOD_ID, "q0612_unknown");

    @Override
    public String questionId() {
        return "Q0612";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        final String[] currentCase = new String[]{""};
        try (QuestionArena.TestHookScope hooks = QuestionArena.testHooks(ctx, () -> currentCase[0])) {
            currentCase[0] = "handled_channel";
            runCase(server, ctx, currentCase[0], true);

            currentCase[0] = "unknown_channel";
            runCase(server, ctx, currentCase[0], false);
        }
    }

    private static void runCase(MinecraftServer server, ScenarioContext ctx, String caseName, boolean handled) {
        final boolean[] disconnected = new boolean[]{false};
        final int[] packetsSent = new int[]{0};

        Connection connection = new Connection(PacketFlow.SERVERBOUND) {
            @Override
            public void send(Packet<?> packet) {
                packetsSent[0]++;
            }

            @Override
            public void send(Packet<?> packet, PacketSendListener listener) {
                packetsSent[0]++;
            }

            @Override
            public void disconnect(Component reason) {
                disconnected[0] = true;
            }
        };

        ServerLoginPacketListenerImpl listener = new ServerLoginPacketListenerImpl(server, connection) {
            @Override
            public String getUserName() {
                return "Q0612Player";
            }
        };
        if (handled) {
            ServerboundCustomPayloadPacket ping = TestNetwork.createServerboundPing(77, "q0612");
            FriendlyByteBuf pingData = ping.getData();
            try {
                ServerboundCustomQueryPacket packet = new ServerboundCustomQueryPacket(17, pingData) {
                    @Override
                    public ResourceLocation getName() {
                        return TestNetwork.CHANNEL_ID;
                    }

                    @Override
                    public NetworkDirection getDirection() {
                        return NetworkDirection.PLAY_TO_SERVER;
                    }
                };
                listener.handleCustomQueryPacket(packet);
                for (int i = 0; i < 16 && server.pollTask(); i++) {
                    // Flush TestNetwork.PingPacket enqueued work deterministically.
                }
            } finally {
                if (pingData.refCnt() > 0) {
                    pingData.release();
                }
            }
        } else {
            FriendlyByteBuf wrapped = new FriendlyByteBuf(Unpooled.buffer());
            try {
                wrapped.writeResourceLocation(UNKNOWN_CHANNEL);
                wrapped.writeVarInt(0);
                listener.handleCustomQueryPacket(new ServerboundCustomQueryPacket(18, wrapped));
            } finally {
                wrapped.release();
            }
        }

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("disconnected", disconnected[0]);
        out.addProperty("packetsSent", packetsSent[0]);
        ctx.recordReturn("ServerLoginPacketListenerImpl.handleCustomQueryPacket", out);
    }
}
