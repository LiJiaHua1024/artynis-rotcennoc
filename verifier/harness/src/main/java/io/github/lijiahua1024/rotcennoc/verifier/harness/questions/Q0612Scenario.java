package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import io.netty.buffer.Unpooled;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.login.ServerboundCustomQueryPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.network.ServerLoginPacketListenerImpl;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.event.EventNetworkChannel;

/**
 * Q0612: {@code net/minecraft/server/network/ServerLoginPacketListenerImpl#handleCustomQueryPacket}.
 *
 * <p>Covers {@code ServerLoginPacketListenerImpl.java.patch#7.1}:
 * {@code if (!NetworkHooks.onCustomPayload(packet, this.connection)) this.disconnect(...)}.
 */
public final class Q0612Scenario implements QuestionScenario {
    private static final ResourceLocation HANDLED_CHANNEL =
            new ResourceLocation(TestMod.MOD_ID, "q0612_ack");
    private static final ResourceLocation UNKNOWN_CHANNEL =
            new ResourceLocation(TestMod.MOD_ID, "q0612_unknown");

    @Override
    public String questionId() {
        return "Q0612";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ensureAckChannel();

        runCase(server, ctx, "handled_channel", HANDLED_CHANNEL);
        runCase(server, ctx, "unknown_channel", UNKNOWN_CHANNEL);
    }

    private static void ensureAckChannel() {
        try {
            EventNetworkChannel channel = NetworkRegistry.newEventChannel(
                    HANDLED_CHANNEL, () -> "1", v -> true, v -> true);
            channel.addListener(event -> {
                if (event instanceof net.minecraftforge.network.NetworkEvent.ChannelRegistrationChangeEvent) {
                    return;
                }
                event.getSource().get().setPacketHandled(true);
            });
        } catch (IllegalArgumentException alreadyRegistered) {
            // Already registered from a previous daemon execution in this JVM.
        }
    }

    private static void runCase(MinecraftServer server, ScenarioContext ctx, String caseName,
                                ResourceLocation targetChannel) {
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

        ServerLoginPacketListenerImpl listener = new ServerLoginPacketListenerImpl(server, connection);
        FriendlyByteBuf wrapped = new FriendlyByteBuf(Unpooled.buffer());
        try {
            wrapped.writeResourceLocation(targetChannel);
            wrapped.writeVarInt(0);
            ServerboundCustomQueryPacket packet = new ServerboundCustomQueryPacket(17, wrapped);
            listener.handleCustomQueryPacket(packet);
        } finally {
            wrapped.release();
        }

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("disconnected", disconnected[0]);
        out.addProperty("packetsSent", packetsSent[0]);
        ctx.recordReturn("ServerLoginPacketListenerImpl.handleCustomQueryPacket", out);
    }
}
