package io.github.lijiahua1024.rotcennoc.testmod;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ServerboundCustomPayloadPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.Optional;
import java.util.function.Supplier;

public final class TestNetwork {
    public static final ResourceLocation CHANNEL_ID = new ResourceLocation(TestMod.MOD_ID, "main");
    private static final String PROTOCOL = "1";
    public static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            CHANNEL_ID, () -> PROTOCOL, PROTOCOL::equals, PROTOCOL::equals);

    private TestNetwork() {
    }

    public static void init() {
        CHANNEL.registerMessage(0, PingPacket.class, PingPacket::encode, PingPacket::decode,
                PingPacket::handle, Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(1, PongPacket.class, PongPacket::encode, PongPacket::decode,
                PongPacket::handle, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }

    public static ServerboundCustomPayloadPacket createServerboundPing(int seq, String text) {
        Packet<?> pkt = CHANNEL.toVanillaPacket(new PingPacket(seq, text), NetworkDirection.PLAY_TO_SERVER);
        return (ServerboundCustomPayloadPacket) pkt;
    }

    public static PongPacket decodeClientboundPong(ClientboundCustomPayloadPacket packet) {
        FriendlyByteBuf buf = packet.getData();
        try {
            int discriminator = buf.readUnsignedByte();
            if (discriminator != 1) {
                throw new IllegalArgumentException("Unexpected Pong discriminator: " + discriminator);
            }
            return PongPacket.decode(buf);
        } finally {
            buf.release();
        }
    }

    public record PingPacket(int seq, String text) {
        public static void encode(PingPacket msg, FriendlyByteBuf buf) {
            buf.writeVarInt(msg.seq);
            buf.writeUtf(msg.text);
        }

        public static PingPacket decode(FriendlyByteBuf buf) {
            return new PingPacket(buf.readVarInt(), buf.readUtf(256));
        }

        public static void handle(PingPacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
            if ("THROW_SYNC".equals(msg.text)) {
                throw new IllegalStateException("verifier_payload_boom");
            }
            NetworkEvent.Context ctx = ctxSupplier.get();
            ctx.enqueueWork(() -> {
                ServerPlayer sender = ctx.getSender();
                TestHooks.emit("TestNetwork.PingPacket.handle",
                        "seq", msg.seq,
                        "text", msg.text,
                        "sender", sender == null ? "null" : sender.getGameProfile().getName());
                if (sender != null) {
                    CHANNEL.send(PacketDistributor.PLAYER.with(() -> sender),
                            new PongPacket(msg.seq, "pong:" + msg.text));
                }
            });
            ctx.setPacketHandled(true);
        }
    }

    public record PongPacket(int seq, String reply) {
        public static void encode(PongPacket msg, FriendlyByteBuf buf) {
            buf.writeVarInt(msg.seq);
            buf.writeUtf(msg.reply);
        }

        public static PongPacket decode(FriendlyByteBuf buf) {
            return new PongPacket(buf.readVarInt(), buf.readUtf(256));
        }

        public static void handle(PongPacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
            ctxSupplier.get().setPacketHandled(true);
        }
    }
}
