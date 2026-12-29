package io.github.lijiahua1024.rotcennoc.testmods.pickup;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

/**
 * Fabric-side test mod for the Task 23 item pickup conflict group.
 * Its mixin mimics architectury-api's MixinItemEntity injections at ItemStack.getCount() and
 * Player.take(Entity, int) inside ItemEntity.playerTouch.
 */
public final class FabricPickupTestMod implements ModInitializer {
    public static final String MOD_ID = "artynis_fabric_pickup";
    private static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    @Override
    public void onInitialize() {
        String outProp = System.getProperty("artynis.t23.out");
        if (outProp == null || outProp.isBlank()) {
            return;
        }
        ServerLifecycleEvents.SERVER_STARTED.register(this::onServerStarted);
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

    private void onServerStarted(MinecraftServer server) {
        String outProp = System.getProperty("artynis.t23.out");
        JsonObject root = new JsonObject();
        ServerPlayer player = null;
        try {
            ServerLevel level = server.overworld();
            player = new ServerPlayer(server, level,
                    new GameProfile(UUID.fromString("00000000-0000-4000-8000-000000000025"), "FabricPickupPlayer"));
            attachStub(server, player);
            player.setPos(1400.5, 100.0, 1400.5);

            // Case A: normal pickup
            player.getInventory().clearContent();
            PickupProbeState.reset();
            ItemEntity a = new ItemEntity(level, 1400.5, 100.0, 1400.5, new ItemStack(Items.DIAMOND, 3));
            a.setPickupDelay(0);
            a.playerTouch(player);
            root.add("case_pickup", describe(player, a));
            a.discard();

            // Case B: mimic cancels at the getCount injection point
            player.getInventory().clearContent();
            PickupProbeState.reset();
            PickupProbeState.cancel = true;
            ItemEntity b = new ItemEntity(level, 1400.5, 100.0, 1400.5, new ItemStack(Items.DIAMOND, 2));
            b.setPickupDelay(0);
            b.playerTouch(player);
            root.add("case_cancel", describe(player, b));
            b.discard();

            boolean ok = "3".equals(root.getAsJsonObject("case_pickup").get("invDiamonds").getAsString())
                    && root.getAsJsonObject("case_pickup").get("removed").getAsBoolean()
                    && root.getAsJsonObject("case_pickup").get("preCalls").getAsInt() == 1
                    && root.getAsJsonObject("case_pickup").get("postCalls").getAsInt() == 1
                    && root.getAsJsonObject("case_pickup").get("lastCacheCount").getAsInt() == 3
                    && "0".equals(root.getAsJsonObject("case_cancel").get("invDiamonds").getAsString())
                    && !root.getAsJsonObject("case_cancel").get("removed").getAsBoolean()
                    && root.getAsJsonObject("case_cancel").get("preCalls").getAsInt() == 1
                    && root.getAsJsonObject("case_cancel").get("postCalls").getAsInt() == 0;
            root.addProperty("ok", ok);
            write(outProp, root);
            LOGGER.info("[PICKUP-FABRIC] Wrote report -> {}", outProp);
        } catch (Throwable t) {
            LOGGER.error("[PICKUP-FABRIC] Failed executing Fabric pickup test", t);
            writeError(outProp, t);
        } finally {
            PickupProbeState.reset();
            if (player != null) {
                player.discard();
            }
            if ("true".equalsIgnoreCase(System.getProperty("artynis.t23.halt", "true"))) {
                server.halt(false);
            }
        }
    }

    private static JsonObject describe(ServerPlayer player, ItemEntity item) {
        JsonObject obj = new JsonObject();
        obj.addProperty("invDiamonds", Integer.toString(countItem(player, Items.DIAMOND)));
        obj.addProperty("removed", item.isRemoved());
        obj.addProperty("preCalls", PickupProbeState.preCalls);
        obj.addProperty("postCalls", PickupProbeState.postCalls);
        obj.addProperty("lastCacheCount", PickupProbeState.lastCacheCount);
        return obj;
    }

    private static int countItem(ServerPlayer player, Item item) {
        int total = 0;
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            ItemStack stack = player.getInventory().getItem(i);
            if (stack.is(item)) {
                total += stack.getCount();
            }
        }
        return total;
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
