package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.network.protocol.game.ClientboundGameEventPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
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
        float origRainLevel = level.getRainLevel(1.0f);
        float origThunderLevel = level.getThunderLevel(1.0f);

        List<String> overworldPackets = new ArrayList<>();
        List<String> netherPackets = new ArrayList<>();
        final boolean[] capture = new boolean[]{false};

        try (QuestionArena.ConnectedPlayer overworldPlayer = QuestionArena.joinPlayer(
                     server, level, "Q0564Overworld", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
             QuestionArena.ConnectedPlayer netherPlayer = QuestionArena.joinPlayer(
                     server, nether, "Q0564Nether", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx)) {
            overworldPlayer.setPacketListener(pkt -> {
                if (capture[0] && pkt instanceof ClientboundGameEventPacket gameEvent) {
                    overworldPackets.add(formatGameEvent(gameEvent));
                }
            });
            netherPlayer.setPacketListener(pkt -> {
                if (capture[0] && pkt instanceof ClientboundGameEventPacket gameEvent) {
                    netherPackets.add(formatGameEvent(gameEvent));
                }
            });

            rules.getRule(GameRules.RULE_WEATHER_CYCLE).set(true, server);
            rules.getRule(GameRules.RULE_DAYLIGHT).set(false, server);
            rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, server);
            rules.getRule(GameRules.RULE_RANDOMTICKING).set(0, server);

            // Start cleanly below the 0.2f isRaining() threshold.
            level.setRainLevel(0.0f);
            level.setThunderLevel(0.0f);

            // Case 1 (#7.3 + #7.4): clear -> raining crosses rainLevel > 0.2f, firing START_RAINING,
            // RAIN_LEVEL_CHANGE, and THUNDER_LEVEL_CHANGE only to Overworld players.
            level.setWeatherParameters(0, 6000, true, false);
            overworldPackets.clear();
            netherPackets.clear();
            capture[0] = true;
            for (int i = 0; i < 25; i++) {
                level.tick(() -> true);
            }
            capture[0] = false;
            recordCase(ctx, "start_raining", level.isRaining(),
                    overworldPlayer.player().level().dimension() == Level.OVERWORLD,
                    netherPlayer.player().level().dimension() == Level.NETHER,
                    overworldPackets, netherPackets);

            // Case 2 (#7.2 + #7.4): raining -> clear crosses rainLevel <= 0.2f, firing STOP_RAINING,
            // RAIN_LEVEL_CHANGE, and THUNDER_LEVEL_CHANGE only to Overworld players.
            level.setWeatherParameters(6000, 0, false, false);
            overworldPackets.clear();
            netherPackets.clear();
            capture[0] = true;
            for (int i = 0; i < 10; i++) {
                level.tick(() -> true);
            }
            capture[0] = false;
            recordCase(ctx, "stop_raining", level.isRaining(),
                    overworldPlayer.player().level().dimension() == Level.OVERWORLD,
                    netherPlayer.player().level().dimension() == Level.NETHER,
                    overworldPackets, netherPackets);
        } finally {
            capture[0] = false;
            rules.getRule(GameRules.RULE_WEATHER_CYCLE).set(origWeatherCycle, server);
            rules.getRule(GameRules.RULE_DAYLIGHT).set(origDaylight, server);
            rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(origMobSpawning, server);
            rules.getRule(GameRules.RULE_RANDOMTICKING).set(origRandomTick, server);
            level.setWeatherParameters(origRaining ? 0 : 6000, origRaining ? 6000 : 0, origRaining, origThundering);
            level.setRainLevel(origRainLevel);
            level.setThunderLevel(origThunderLevel);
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
