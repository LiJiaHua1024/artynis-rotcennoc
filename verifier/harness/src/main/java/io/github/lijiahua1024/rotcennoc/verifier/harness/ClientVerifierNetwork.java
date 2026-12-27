package io.github.lijiahua1024.rotcennoc.verifier.harness;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

/**
 * Client-verifier-only SimpleChannel registered ONLY when {@code Dist.CLIENT} and
 * {@code -Drotcennoc.verifier.client.out} are active. Never registered on dedicated servers,
 * preserving zero server registry/network impact.
 */
public final class ClientVerifierNetwork {
    public static final ResourceLocation CHANNEL_ID = new ResourceLocation(VerifierHarnessMod.MOD_ID, "client_net");
    private static final String PROTOCOL = "1";

    private static volatile SimpleChannel channel;
    private static volatile BiConsumer<Integer, String> serverPingHook;
    private static volatile BiConsumer<Integer, String> clientPongHook;

    private ClientVerifierNetwork() {
    }

    public static synchronized void init() {
        if (channel != null) {
            return;
        }
        SimpleChannel ch = NetworkRegistry.newSimpleChannel(
                CHANNEL_ID, () -> PROTOCOL, PROTOCOL::equals, PROTOCOL::equals);
        ch.registerMessage(0, ClientPingMsg.class, ClientPingMsg::encode, ClientPingMsg::decode,
                ClientPingMsg::handle, Optional.of(NetworkDirection.PLAY_TO_SERVER));
        ch.registerMessage(1, ClientPongMsg.class, ClientPongMsg::encode, ClientPongMsg::decode,
                ClientPongMsg::handle, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        channel = ch;
    }

    public static SimpleChannel channel() {
        if (channel == null) {
            throw new IllegalStateException("ClientVerifierNetwork not initialized");
        }
        return channel;
    }

    public static void setHooks(BiConsumer<Integer, String> onServerPing, BiConsumer<Integer, String> onClientPong) {
        serverPingHook = onServerPing;
        clientPongHook = onClientPong;
    }

    public static void clearHooks() {
        serverPingHook = null;
        clientPongHook = null;
    }

    public record ClientPingMsg(int seq, String payload) {
        public static void encode(ClientPingMsg msg, FriendlyByteBuf buf) {
            buf.writeVarInt(msg.seq);
            buf.writeUtf(msg.payload, 256);
        }

        public static ClientPingMsg decode(FriendlyByteBuf buf) {
            return new ClientPingMsg(buf.readVarInt(), buf.readUtf(256));
        }

        public static void handle(ClientPingMsg msg, Supplier<NetworkEvent.Context> ctxSup) {
            NetworkEvent.Context ctx = ctxSup.get();
            ctx.enqueueWork(() -> {
                BiConsumer<Integer, String> hook = serverPingHook;
                if (hook != null) {
                    hook.accept(msg.seq, msg.payload);
                }
                ServerPlayer sender = ctx.getSender();
                if (sender != null && channel != null) {
                    channel.send(PacketDistributor.PLAYER.with(() -> sender),
                            new ClientPongMsg(msg.seq, "pong:" + msg.payload));
                }
            });
            ctx.setPacketHandled(true);
        }
    }

    public record ClientPongMsg(int seq, String reply) {
        public static void encode(ClientPongMsg msg, FriendlyByteBuf buf) {
            buf.writeVarInt(msg.seq);
            buf.writeUtf(msg.reply, 256);
        }

        public static ClientPongMsg decode(FriendlyByteBuf buf) {
            return new ClientPongMsg(buf.readVarInt(), buf.readUtf(256));
        }

        public static void handle(ClientPongMsg msg, Supplier<NetworkEvent.Context> ctxSup) {
            NetworkEvent.Context ctx = ctxSup.get();
            ctx.enqueueWork(() -> {
                BiConsumer<Integer, String> hook = clientPongHook;
                if (hook != null) {
                    hook.accept(msg.seq, msg.reply);
                }
            });
            ctx.setPacketHandled(true);
        }
    }
}
