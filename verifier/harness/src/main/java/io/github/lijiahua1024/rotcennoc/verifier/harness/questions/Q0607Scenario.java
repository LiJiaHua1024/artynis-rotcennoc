package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestNetwork;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.game.ServerboundCustomPayloadPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;

/**
 * Q0607: {@code net/minecraft/server/network/ServerGamePacketListenerImpl#m_7423_} (handleCustomPayload).
 *
 * <p>Covers {@code patches/net/minecraft/server/network/ServerGamePacketListenerImpl.java.patch#9.1}:
 * {@code net.minecraftforge.network.NetworkHooks.onCustomPayload(packet, this.connection);}.
 */
public final class Q0607Scenario implements QuestionScenario {
    private static final ResourceLocation UNKNOWN_CHANNEL =
            new ResourceLocation("rotcennoc_testmod", "q0607_unknown_channel");

    @Override
    public String questionId() {
        return "Q0607";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0607Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx, false);

        final String[] currentCase = new String[]{""};
        try (QuestionArena.TestHookScope hooks = QuestionArena.testHooks(ctx, () -> currentCase[0])) {
            currentCase[0] = "known_ping_alpha";
            dispatch(player, TestNetwork.createServerboundPing(1, "alpha"), currentCase[0], ctx);

            currentCase[0] = "known_ping_beta";
            dispatch(player, TestNetwork.createServerboundPing(2, "beta"), currentCase[0], ctx);

            currentCase[0] = "unknown_channel";
            FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
            try {
                buf.writeVarInt(9);
                dispatch(player, new ServerboundCustomPayloadPacket(UNKNOWN_CHANNEL, buf), currentCase[0], ctx);
            } finally {
                if (buf.refCnt() > 0) {
                    buf.release();
                }
            }
        }
    }

    private static void dispatch(ServerPlayer player, ServerboundCustomPayloadPacket packet,
                                 String caseName, ScenarioContext ctx) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("channel", packet.getIdentifier().toString());
        try {
            player.connection.handleCustomPayload(packet);
            out.add("thrown", JsonNull.INSTANCE);
        } catch (RuntimeException ex) {
            out.addProperty("thrown", ex.getClass().getName() + ":" + ex.getMessage());
        }
        ctx.recordReturn("ServerGamePacketListenerImpl.handleCustomPayload", out);
    }
}
