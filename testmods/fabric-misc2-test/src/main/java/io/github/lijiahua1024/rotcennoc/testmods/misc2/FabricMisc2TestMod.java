package io.github.lijiahua1024.rotcennoc.testmods.misc2;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

/**
 * Fabric-side test mod for the Task 23 misc2 group (Player.getProjectile and Level.explode).
 */
public final class FabricMisc2TestMod implements ModInitializer {
    public static final String MOD_ID = "artynis_fabric_misc2";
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
                    new GameProfile(UUID.fromString("00000000-0000-4000-8000-000000000030"), "FabricMisc2Player"));
            attachStub(server, player);
            player.setPos(BASE.getX() + 0.5, BASE.getY(), BASE.getZ() + 0.5);
            ItemStack bow = new ItemStack(Items.BOW);

            // Case A: arrow in inventory
            player.getInventory().clearContent();
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.BOW));
            player.getInventory().add(new ItemStack(Items.ARROW, 1));
            Misc2ProbeState.resetProjectile();
            ItemStack resA = player.getProjectile(bow);
            root.add("projectile_arrow", describeProjectile(resA));

            // Case B: mimic overrides result to spectral arrow
            player.getInventory().clearContent();
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.BOW));
            player.getInventory().add(new ItemStack(Items.ARROW, 1));
            Misc2ProbeState.resetProjectile();
            Misc2ProbeState.projectileOverride = true;
            ItemStack resB = player.getProjectile(bow);
            root.add("projectile_override", describeProjectile(resB));

            // Case C: no arrows
            player.getInventory().clearContent();
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.BOW));
            Misc2ProbeState.resetProjectile();
            ItemStack resC = player.getProjectile(bow);
            root.add("projectile_empty", describeProjectile(resC));

            root.add("explode_normal", runExplode(level, false));
            root.add("explode_cancel", runExplode(level, true));

            JsonObject pa = root.getAsJsonObject("projectile_arrow");
            JsonObject pb = root.getAsJsonObject("projectile_override");
            JsonObject pc = root.getAsJsonObject("projectile_empty");
            JsonObject en = root.getAsJsonObject("explode_normal");
            JsonObject ec = root.getAsJsonObject("explode_cancel");
            boolean ok = "minecraft:arrow".equals(pa.get("item").getAsString())
                    && pa.get("count").getAsInt() == 1
                    && pa.get("injects").getAsInt() == 2
                    && "minecraft:spectral_arrow".equals(pb.get("item").getAsString())
                    && pb.get("injects").getAsInt() == 1
                    && "EMPTY".equals(pc.get("item").getAsString())
                    && pc.get("injects").getAsInt() > 0
                    && en.get("storeCalls").getAsInt() == 1
                    && en.get("invokeCalls").getAsInt() == 1
                    && !en.get("dirtRemains").getAsBoolean()
                    && ec.get("storeCalls").getAsInt() == 1
                    && ec.get("invokeCalls").getAsInt() == 1
                    && ec.get("dirtRemains").getAsBoolean();
            root.addProperty("ok", ok);
            clearDrops(level);
            write(outProp, root);
            LOGGER.info("[MISC2-FABRIC] Wrote report -> {}", outProp);
        } catch (Throwable t) {
            LOGGER.error("[MISC2-FABRIC] Failed executing Fabric misc2 test", t);
            writeError(outProp, t);
        } finally {
            Misc2ProbeState.resetProjectile();
            Misc2ProbeState.resetExplode();
            if (player != null) {
                player.discard();
            }
            if ("true".equalsIgnoreCase(System.getProperty("artynis.t23.halt", "true"))) {
                server.halt(false);
            }
        }
    }

    private static JsonObject describeProjectile(ItemStack stack) {
        JsonObject obj = new JsonObject();
        obj.addProperty("item", stack.isEmpty() ? "EMPTY" : BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
        obj.addProperty("count", stack.getCount());
        obj.addProperty("injects", Misc2ProbeState.projectileInjects);
        obj.addProperty("lastSlot", Misc2ProbeState.projectileLastSlot);
        return obj;
    }

    private static JsonObject runExplode(ServerLevel level, boolean cancel) {
        level.setBlock(BASE, Blocks.DIRT.defaultBlockState(), 3);
        Misc2ProbeState.resetExplode();
        Misc2ProbeState.explodeCancel = cancel;
        Explosion explosion = level.explode(null, BASE.getX() + 0.5, BASE.getY(), BASE.getZ() + 0.5, 1.5F, false, Level.ExplosionInteraction.BLOCK);
        boolean dirtRemains = !level.getBlockState(BASE).isAir();
        JsonObject obj = new JsonObject();
        obj.addProperty("explosionPresent", explosion != null);
        obj.addProperty("storeCalls", Misc2ProbeState.explodeStoreCalls);
        obj.addProperty("invokeCalls", Misc2ProbeState.explodeInvokeCalls);
        obj.addProperty("dirtRemains", dirtRemains);
        level.setBlock(BASE, Blocks.AIR.defaultBlockState(), 3);
        clearDrops(level);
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
