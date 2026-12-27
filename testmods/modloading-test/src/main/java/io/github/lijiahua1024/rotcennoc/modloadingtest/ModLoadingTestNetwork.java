package io.github.lijiahua1024.rotcennoc.modloadingtest;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.Optional;
import java.util.function.Supplier;

public final class ModLoadingTestNetwork {
    public static final ResourceLocation CHANNEL_ID = new ResourceLocation(ModLoadingTestMod.MOD_ID, "probe_net");
    private static final String PROTOCOL = "1";
    public static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            CHANNEL_ID, () -> PROTOCOL, PROTOCOL::equals, PROTOCOL::equals);

    private ModLoadingTestNetwork() {}

    public static void init() {
        CHANNEL.registerMessage(0, ProbeMsg.class, ProbeMsg::encode, ProbeMsg::decode,
                ProbeMsg::handle, Optional.of(NetworkDirection.PLAY_TO_SERVER));
    }

    public record ProbeMsg(int code, String tag) {
        public static void encode(ProbeMsg msg, FriendlyByteBuf buf) {
            buf.writeVarInt(msg.code);
            buf.writeUtf(msg.tag);
        }

        public static ProbeMsg decode(FriendlyByteBuf buf) {
            return new ProbeMsg(buf.readVarInt(), buf.readUtf(128));
        }

        public static void handle(ProbeMsg msg, Supplier<NetworkEvent.Context> ctx) {
            ctx.get().setPacketHandled(true);
        }
    }
}
