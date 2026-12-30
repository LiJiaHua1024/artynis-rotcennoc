package io.github.lijiahua1024.rotcennoc.testmods.basespawner;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import io.netty.channel.Channel;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.DoubleTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.level.BaseSpawner;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.SpawnData;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

public final class FabricBaseSpawnerTestMod implements ModInitializer {
    public static final String MOD_ID = "artynis_fabric_basespawner";
    private static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);
    private static final BlockPos POS = new BlockPos(1400, 120, 1400);
    private static final AABB BOX = new AABB(1390.0, 110.0, 1390.0, 1410.0, 135.0, 1410.0);
    private static final int PROBE_TICK = 20;

    private int ticks;
    private boolean done;

    @Override
    public void onInitialize() {
        String outProp = System.getProperty("artynis.t23.out");
        if (outProp == null || outProp.isBlank()) {
            return;
        }
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            ServerLevel level = server.overworld();
            int cx = POS.getX() >> 4;
            int cz = POS.getZ() >> 4;
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    level.setChunkForced(cx + dx, cz + dz, true);
                }
            }
            level.getChunk(cx, cz);
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (done) {
                return;
            }
            ticks++;
            if (ticks < PROBE_TICK) {
                return;
            }
            done = true;
            runProbe(server, outProp);
        });
    }

    private void runProbe(MinecraftServer server, String outProp) {
        JsonObject root = new JsonObject();
        ServerLevel level = server.overworld();
        ServerPlayer player = null;
        try {
            clearPigs(level);
            level.setBlock(POS.below(), Blocks.GRASS_BLOCK.defaultBlockState(), 2);
            level.setBlock(POS, Blocks.AIR.defaultBlockState(), 2);
            level.setBlock(POS.above(), Blocks.AIR.defaultBlockState(), 2);
            player = new ServerPlayer(server, level,
                    new GameProfile(UUID.fromString("00000000-0000-4000-8000-000000000046"), "VerifierBaseSpawner46"));
            player.setPos(1402.5, 120.0, 1400.5);
            Connection conn = new Connection(PacketFlow.SERVERBOUND);
            Field channelField = null;
            for (Field f : Connection.class.getDeclaredFields()) {
                if (Channel.class.isAssignableFrom(f.getType())) {
                    channelField = f;
                    break;
                }
            }
            if (channelField == null) {
                throw new IllegalStateException("No Channel field on Connection");
            }
            channelField.setAccessible(true);
            channelField.set(conn, new EmbeddedChannel());
            server.getPlayerList().placeNewPlayer(conn, player);
            player.setPos(1402.5, 120.0, 1400.5);
            if (!level.players().contains(player)) {
                level.players().add(player);
            }
            BaseSpawner spawner = new BaseSpawner() {
                @Override
                public void broadcastEvent(Level pLevel, BlockPos pPos, int pId) {
                }
            };
            CompoundTag spawnData = new CompoundTag();
            spawnData.putString("id", "minecraft:pig");
            ListTag posList = new ListTag();
            posList.add(DoubleTag.valueOf(POS.getX() + 0.5D));
            posList.add(DoubleTag.valueOf(POS.getY()));
            posList.add(DoubleTag.valueOf(POS.getZ() + 0.5D));
            spawnData.put("Pos", posList);
            CompoundTag wrapped = new CompoundTag();
            wrapped.put("entity", spawnData);
            CompoundTag nbt = new CompoundTag();
            nbt.putShort("Delay", (short) 0);
            nbt.putShort("MinSpawnDelay", (short) 0);
            nbt.putShort("MaxSpawnDelay", (short) 0);
            nbt.putShort("SpawnCount", (short) 1);
            nbt.putShort("MaxNearbyEntities", (short) 10);
            nbt.putShort("RequiredPlayerRange", (short) 16);
            nbt.putShort("SpawnRange", (short) 0);
            nbt.put("SpawnData", wrapped);
            spawner.load(level, POS, nbt);
            BaseSpawnerProbeState.reset();
            level.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(true, server);
            spawner.serverTick(level, POS);
            for (Field f : BaseSpawner.class.getDeclaredFields()) {
                f.setAccessible(true);
                if (f.getType() == int.class) {
                    root.addProperty("f_" + f.getName(), f.getInt(spawner));
                } else if (f.getType() == SpawnData.class) {
                    Object v = f.get(spawner);
                    root.addProperty("sd_" + f.getName(), String.valueOf(v));
                }
            }
            root.addProperty("players_size", level.players().size());
            root.addProperty("near", level.getNearestPlayer(1400.5, 120.5, 1400.5, 16.0, false) != null);
            root.addProperty("do_mob_spawning", level.getGameRules().getBoolean(GameRules.RULE_DOMOBSPAWNING));
            List<Pig> pigs = level.getEntitiesOfClass(Pig.class, BOX);
            root.addProperty("rules_redirects", BaseSpawnerProbeState.rulesRedirects);
            root.addProperty("obstruction_redirects", BaseSpawnerProbeState.obstructionRedirects);
            root.addProperty("collective_hits", BaseSpawnerProbeState.collectiveHits);
            root.addProperty("pigs", pigs.size());
            boolean ok = BaseSpawnerProbeState.rulesRedirects >= 1
                    && BaseSpawnerProbeState.obstructionRedirects >= 1
                    && BaseSpawnerProbeState.collectiveHits >= 1
                    && pigs.size() == 1;
            root.addProperty("ok", ok);
            write(outProp, root);
            LOGGER.info("[BASESPAWNER-FABRIC] Wrote report -> {}", outProp);
        } catch (Throwable t) {
            LOGGER.error("[BASESPAWNER-FABRIC] Failed executing Fabric basespawner test", t);
            writeError(outProp, t);
        } finally {
            if (player != null) {
                level.players().remove(player);
                if (server.getPlayerList().getPlayers().contains(player)) {
                    server.getPlayerList().remove(player);
                }
            }
            clearPigs(level);
            BaseSpawnerProbeState.reset();
            if ("true".equalsIgnoreCase(System.getProperty("artynis.t23.halt", "true"))) {
                server.halt(false);
            }
        }
    }

    private static void clearPigs(ServerLevel level) {
        for (Pig pig : level.getEntitiesOfClass(Pig.class, BOX)) {
            pig.discard();
        }
    }

    private static void write(String outProp, JsonObject root) throws Exception {
        Path outPath = Path.of(outProp);
        if (outPath.getParent() != null) {
            Files.createDirectories(outPath.getParent());
        }
        Files.writeString(outPath,
                new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(root),
                StandardCharsets.UTF_8);
    }

    private static void writeError(String outProp, Throwable t) {
        try {
            JsonObject err = new JsonObject();
            err.addProperty("error", t.getClass().getName() + ": " + t.getMessage());
            Path outPath = Path.of(outProp);
            if (outPath.getParent() != null) {
                Files.createDirectories(outPath.getParent());
            }
            Files.writeString(outPath, err.toString(), StandardCharsets.UTF_8);
        } catch (Throwable ignored) {
        }
    }
}
