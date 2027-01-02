package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundGameEventPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.List;

/**
 * Q0564: {@code net/minecraft/server/level/ServerLevel#m_184096_} (advanceWeatherCycle).
 *
 * <p>Covers all 3 Forge changes (#7.2, #7.3, #7.4): sending weather transition packets
 * (STOP_RAINING, START_RAINING, RAIN_LEVEL_CHANGE, THUNDER_LEVEL_CHANGE) only to players
 * in {@code this.dimension()} instead of all players across every dimension.
 */
public final class Q0564Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0564";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerLevel nether = server.getLevel(Level.NETHER);
        if (nether == null) {
            throw new IllegalStateException("Nether level is unavailable");
        }

        GameRules rules = level.getGameRules();
        boolean origWeatherCycle = rules.getBoolean(GameRules.RULE_WEATHER_CYCLE);
        boolean origDaylight = rules.getBoolean(GameRules.RULE_DAYLIGHT);
        boolean origMobSpawning = rules.getBoolean(GameRules.RULE_DOMOBSPAWNING);
        int origRandomTick = rules.getInt(GameRules.RULE_RANDOMTICKING);
        boolean origRaining = level.isRaining();
        boolean origThundering = level.isThundering();

        List<String> overworldPackets = new ArrayList<>();
        List<String> netherPackets = new ArrayList<>();
        final boolean[] capture = new boolean[]{false};

        ServerPlayer overworldPlayer = QuestionArena.createFakePlayer(
                server, level, "Q0564Overworld", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        ServerPlayer netherPlayer = QuestionArena.createFakePlayer(
                server, level, "Q0564Nether", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);

        Connection overworldConn = new Connection(PacketFlow.SERVERBOUND) {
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
                if (capture[0] && packet instanceof ClientboundGameEventPacket gameEvent) {
                    overworldPackets.add(formatGameEvent(gameEvent));
                }
            }
        };
        Connection netherConn = new Connection(PacketFlow.SERVERBOUND) {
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
                if (capture[0] && packet instanceof ClientboundGameEventPacket gameEvent) {
                    netherPackets.add(formatGameEvent(gameEvent));
                }
            }
        };

        boolean addedOverworld = false;
        boolean addedNether = false;
        try {
            server.getPlayerList().placeNewPlayer(overworldConn, overworldPlayer);
            addedOverworld = true;
            server.getPlayerList().placeNewPlayer(netherConn, netherPlayer);
            addedNether = true;
            netherPlayer.teleportTo(nether,
                    QuestionArena.ORIGIN.getX() + 0.5,
                    QuestionArena.ORIGIN.getY(),
                    QuestionArena.ORIGIN.getZ() + 0.5,
                    0.0f, 0.0f);
            rules.getRule(GameRules.RULE_WEATHER_CYCLE).set(true, server);
            rules.getRule(GameRules.RULE_DAYLIGHT).set(false, server);
            rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, server);
            rules.getRule(GameRules.RULE_RANDOMTICKING).set(0, server);

            // Case 1 (#7.3 + #7.4): clear -> raining emits START_RAINING, RAIN_LEVEL_CHANGE, THUNDER_LEVEL_CHANGE.
            level.setWeatherParameters(0, 1, false, false);
            overworldPackets.clear();
            netherPackets.clear();
            capture[0] = true;
            level.tick(() -> true);
            capture[0] = false;
            recordCase(ctx, "start_raining", level.isRaining(),
                    overworldPlayer.level().dimension() == Level.OVERWORLD,
                    netherPlayer.level().dimension() == Level.NETHER,
                    overworldPackets, netherPackets);

            // Case 2 (#7.2 + #7.4): raining -> clear emits STOP_RAINING, RAIN_LEVEL_CHANGE, THUNDER_LEVEL_CHANGE.
            level.setWeatherParameters(0, 1, true, false);
            overworldPackets.clear();
            netherPackets.clear();
            capture[0] = true;
            level.tick(() -> true);
            capture[0] = false;
            recordCase(ctx, "stop_raining", level.isRaining(),
                    overworldPlayer.level().dimension() == Level.OVERWORLD,
                    netherPlayer.level().dimension() == Level.NETHER,
                    overworldPackets, netherPackets);
        } finally {
            capture[0] = false;
            if (addedOverworld) {
                server.getPlayerList().remove(overworldPlayer);
            }
            if (addedNether) {
                server.getPlayerList().remove(netherPlayer);
            }
            rules.getRule(GameRules.RULE_WEATHER_CYCLE).set(origWeatherCycle, server);
            rules.getRule(GameRules.RULE_DAYLIGHT).set(origDaylight, server);
            rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(origMobSpawning, server);
            rules.getRule(GameRules.RULE_RANDOMTICKING).set(origRandomTick, server);
            level.setWeatherParameters(origRaining ? 0 : 6000, origRaining ? 6000 : 0, origRaining, origThundering);
        }
    }

    private static String formatGameEvent(ClientboundGameEventPacket pkt) {
        ClientboundGameEventPacket.Type event = pkt.getEvent();
        String name;
        if (event == ClientboundGameEventPacket.START_RAINING) {
            name = "START_RAINING";
        } else if (event == ClientboundGameEventPacket.STOP_RAINING) {
            name = "STOP_RAINING";
        } else if (event == ClientboundGameEventPacket.RAIN_LEVEL_CHANGE) {
            name = "RAIN_LEVEL_CHANGE";
        } else if (event == ClientboundGameEventPacket.THUNDER_LEVEL_CHANGE) {
            name = "THUNDER_LEVEL_CHANGE";
        } else {
            name = "OTHER";
        }
        return name + ":" + NbtJson.f(pkt.getParam());
    }

    private static void recordCase(ScenarioContext ctx, String caseName, boolean isRainingAfter,
                                   boolean overworldInOverworld, boolean netherInNether,
                                   List<String> overworldPackets, List<String> netherPackets) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("isRainingAfter", isRainingAfter);
        out.addProperty("overworldInOverworld", overworldInOverworld);
        out.addProperty("netherInNether", netherInNether);
        out.add("overworldPackets", toArray(overworldPackets));
        out.add("netherPackets", toArray(netherPackets));
        ctx.recordReturn("ServerLevel.advanceWeatherCycle", out);
    }

    private static JsonArray toArray(List<String> items) {
        JsonArray arr = new JsonArray();
        for (String item : items) {
            arr.add(item);
        }
        return arr;
    }
}
