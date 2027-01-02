package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.login.ServerboundHelloPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.network.ServerLoginPacketListenerImpl;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Q0611: {@code net/minecraft/server/network/ServerLoginPacketListenerImpl#m_5990_} (handleHello).
 *
 * <p>Covers both Forge changes (#3.1 singleplayer host branch, #3.2 offline/memory branch):
 * setting login state to {@code NEGOTIATING} instead of {@code READY_TO_ACCEPT}, so the first
 * {@code tick()} runs Forge negotiation instead of immediately calling {@code handleAcceptedLogin()}.
 */
public final class Q0611Scenario implements QuestionScenario {
    private static final UUID HOST_UUID = UUID.fromString("00000000-0000-4000-8000-000000000611");
    private static final String HOST_NAME = "Q0611Host";
    private static final String GUEST_NAME = "Q0611Guest";

    @Override
    public String questionId() {
        return "Q0611";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        GameProfile origProfile = server.getSingleplayerProfile();
        try {
            // Case 1 (#3.1): matching singleplayer profile -> Forge enters NEGOTIATING.
            server.setSingleplayerProfile(new GameProfile(HOST_UUID, HOST_NAME));
            runLoginCase(ctx, server, "singleplayer_host", HOST_NAME);

            // Case 2 (#3.2): non-matching profile over memory connection -> Forge enters NEGOTIATING.
            server.setSingleplayerProfile(null);
            runLoginCase(ctx, server, "offline_memory_guest", GUEST_NAME);
        } finally {
            server.setSingleplayerProfile(origProfile);
        }
    }

    private static void runLoginCase(ScenarioContext ctx, MinecraftServer server, String caseName, String name) {
        List<String> sentPackets = new ArrayList<>();
        Connection conn = new Connection(PacketFlow.SERVERBOUND) {
            @Override
            public boolean isConnected() {
                return true;
            }

            @Override
            public boolean isMemoryConnection() {
                return true;
            }

            @Override
            public void send(Packet<?> packet) {
                send(packet, null);
            }

            @Override
            public void send(Packet<?> packet, PacketSendListener listener) {
                sentPackets.add(packet.getClass().getSimpleName());
            }
        };
        final int[] acceptedLoginCalls = new int[]{0};
        ServerLoginPacketListenerImpl login = new ServerLoginPacketListenerImpl(server, conn) {
            @Override
            public String getUserName() {
                // Avoid DualStackUtils.getAddressString(null) NPE inside Fabric API's ServerLoginNetworkAddon.<init>.
                return name;
            }

            @Override
            public void handleAcceptedLogin() {
                acceptedLoginCalls[0]++;
            }
        };
        login.handleHello(new ServerboundHelloPacket(name, Optional.empty()));
        String tick1Outcome = "ok";
        try {
            login.tick();
        } catch (Exception e) {
            tick1Outcome = "exception:" + e.getClass().getSimpleName();
        }
        int afterTick1 = acceptedLoginCalls[0];
        String tick2Outcome = "ok";
        try {
            login.tick();
        } catch (Exception e) {
            tick2Outcome = "exception:" + e.getClass().getSimpleName();
        }
        JsonArray pkts = new JsonArray();
        for (String p : sentPackets) {
            pkts.add(p);
        }
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("tick1Outcome", tick1Outcome);
        out.addProperty("tick2Outcome", tick2Outcome);
        out.addProperty("acceptedAfterTick1", afterTick1);
        out.addProperty("acceptedAfterTick2", acceptedLoginCalls[0]);
        out.add("sentPackets", pkts);
        ctx.recordReturn("ServerLoginPacketListenerImpl.handleHello", out);
    }
}
