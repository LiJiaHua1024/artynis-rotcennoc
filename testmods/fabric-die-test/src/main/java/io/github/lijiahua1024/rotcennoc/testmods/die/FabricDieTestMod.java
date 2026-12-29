package io.github.lijiahua1024.rotcennoc.testmods.die;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.animal.Sheep;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

/**
 * Fabric-side test mod for the Task 23 living drops conflict group.
 * Its mixin mimics puzzles-lib's @ModifyVariable(method="dropAllDeathLoot", at=@At("STORE"), ordinal=0)
 * handler on LivingEntity.dropAllDeathLoot.
 */
public final class FabricDieTestMod implements ModInitializer {
    public static final String MOD_ID = "artynis_fabric_die";
    private static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);
    private static final BlockPos BASE = new BlockPos(1400, 100, 1400);
    private static final AABB BOX = new AABB(1399.0, 99.0, 1399.0, 1403.0, 104.0, 1403.0);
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
            int cx = BASE.getX() >> 4;
            int cz = BASE.getZ() >> 4;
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

    private static void attachStub(MinecraftServer server, ServerPlayer player) {
        Connection conn = new Connection(PacketFlow.SERVERBOUND) {
            @Override
            public boolean isConnected() {
                return true;
            }

            @Override
            public void send(Packet<?> packet) {
            }

            @Override
            public void send(Packet<?> packet, PacketSendListener listener) {
            }
        };
        player.connection = new ServerGamePacketListenerImpl(server, conn, player) {
            @Override
            public void send(Packet<?> packet) {
            }

            @Override
            public void send(Packet<?> packet, PacketSendListener listener) {
            }
        };
    }

    private void runProbe(MinecraftServer server, String outProp) {
        JsonObject root = new JsonObject();
        ServerPlayer player = null;
        try {
            ServerLevel level = server.overworld();
            level.getChunk(BASE.getX() >> 4, BASE.getZ() >> 4);
            player = new ServerPlayer(server, level,
                    new GameProfile(UUID.fromString("00000000-0000-4000-8000-000000000027"), "FabricDiePlayer"));
            attachStub(server, player);
            player.setPos(BASE.getX() + 0.5, BASE.getY(), BASE.getZ() + 0.5);
            DamageSource source = level.damageSources().playerAttack(player);

            // Case A: no probe boost
            clearDrops(level);
            DieProbeState.reset();
            root.add("case_plain", killSheep(level, source));

            // Case B: mimic boosts looting level
            clearDrops(level);
            DieProbeState.reset();
            DieProbeState.boost = true;
            root.add("case_boost", killSheep(level, source));

            JsonObject a = root.getAsJsonObject("case_plain");
            JsonObject b = root.getAsJsonObject("case_boost");
            boolean ok = a.get("storeCalls").getAsInt() >= 1
                    && a.get("received").getAsInt() == 0
                    && a.get("returned").getAsInt() == 0
                    && a.get("itemEntities").getAsInt() == 2
                    && a.get("wool").getAsBoolean()
                    && b.get("storeCalls").getAsInt() >= 1
                    && b.get("received").getAsInt() == 0
                    && b.get("returned").getAsInt() == 2
                    && b.get("itemEntities").getAsInt() == 2
                    && b.get("wool").getAsBoolean();
            root.addProperty("ok", ok);
            clearDrops(level);
            write(outProp, root);
            LOGGER.info("[DIE-FABRIC] Wrote report -> {}", outProp);
        } catch (Throwable t) {
            LOGGER.error("[DIE-FABRIC] Failed executing Fabric die test", t);
            writeError(outProp, t);
        } finally {
            DieProbeState.reset();
            if (player != null) {
                player.discard();
            }
            if ("true".equalsIgnoreCase(System.getProperty("artynis.t23.halt", "true"))) {
                server.halt(false);
            }
        }
    }

    private static JsonObject killSheep(ServerLevel level, DamageSource source) {
        Sheep sheep = EntityType.SHEEP.create(level);
        if (sheep == null) {
            throw new IllegalStateException("failed to create sheep");
        }
        sheep.setPos(BASE.getX() + 0.5, BASE.getY(), BASE.getZ() + 0.5);
        sheep.setNoAi(true);
        level.addFreshEntity(sheep);
        sheep.hurt(source, 1000.0F);
        if (!sheep.isRemoved()) {
            sheep.discard();
        }
        List<ItemEntity> drops = level.getEntitiesOfClass(ItemEntity.class, BOX);
        boolean wool = false;
        for (ItemEntity item : drops) {
            if (item.getItem().is(Items.WHITE_WOOL)) {
                wool = true;
            }
        }
        JsonObject obj = new JsonObject();
        obj.addProperty("storeCalls", DieProbeState.storeCalls);
        obj.addProperty("received", DieProbeState.lastReceived);
        obj.addProperty("returned", DieProbeState.lastReturned);
        obj.addProperty("itemEntities", drops.size());
        obj.addProperty("wool", wool);
        return obj;
    }

    private static void clearDrops(ServerLevel level) {
        for (Entity entity : level.getEntities((Entity) null, BOX, e -> e instanceof ItemEntity || e instanceof ExperienceOrb)) {
            entity.discard();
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
            // Best-effort error file write before halt.
        }
    }
}
