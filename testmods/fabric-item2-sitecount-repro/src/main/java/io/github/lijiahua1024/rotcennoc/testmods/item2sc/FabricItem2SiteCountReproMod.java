package io.github.lijiahua1024.rotcennoc.testmods.item2sc;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

public final class FabricItem2SiteCountReproMod implements ModInitializer {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis-item2-sitecount-repro");
    private static final String OUT_PATH = System.getProperty("artynis.item2.sitecount.out", "");

    private static volatile int ticks = 0;
    private static final AtomicBoolean EXECUTED = new AtomicBoolean(false);
    private static final AtomicBoolean WRITTEN = new AtomicBoolean(false);
    private static volatile String mainAfter = "";
    private static volatile String offAfter = "";
    private static volatile String failureReason = "";

    @Override
    public void onInitialize() {
        ServerTickEvents.END_SERVER_TICK.register(this::onEndServerTick);
        Runtime.getRuntime().addShutdownHook(new Thread(FabricItem2SiteCountReproMod::writeReportOnce, "artynis-item2-sc-report"));
    }

    private void onEndServerTick(MinecraftServer server) {
        if (EXECUTED.get()) return;
        ticks++;
        if (ticks < 2) return;
        if (!EXECUTED.compareAndSet(false, true)) return;
        try {
            ServerLevel level = server.overworld();
            ServerPlayer player = new ServerPlayer(
                    server, level,
                    new GameProfile(UUID.fromString("00000000-0000-0000-0000-000000000215"), "Item2SwapTester")
            );
            Connection conn = new Connection(PacketFlow.SERVERBOUND) {
                @Override
                public void send(Packet<?> packet) {}

                @Override
                public void send(Packet<?> packet, @Nullable PacketSendListener listener) {}
            };
            player.connection = new ServerGamePacketListenerImpl(server, conn, player);
            player.setGameMode(GameType.SURVIVAL);
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STICK));
            player.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.SHIELD));

            Item2SiteCountState.ACTIVE.set(true);
            player.connection.handlePlayerAction(new ServerboundPlayerActionPacket(
                    ServerboundPlayerActionPacket.Action.SWAP_ITEM_WITH_OFFHAND,
                    BlockPos.ZERO,
                    Direction.DOWN
            ));
            Item2SiteCountState.ACTIVE.set(false);

            mainAfter = BuiltInRegistries.ITEM.getKey(player.getItemInHand(InteractionHand.MAIN_HAND).getItem()).toString();
            offAfter = BuiltInRegistries.ITEM.getKey(player.getItemInHand(InteractionHand.OFF_HAND).getItem()).toString();
            LOGGER.info("[ITEM2-SITECOUNT] hits={} main={} off={}", Item2SiteCountState.HITS.get(), mainAfter, offAfter);
        } catch (Throwable t) {
            Item2SiteCountState.ACTIVE.set(false);
            failureReason = t.getClass().getName() + ": " + t.getMessage();
            LOGGER.error("[ITEM2-SITECOUNT] Scenario failed", t);
        } finally {
            writeReportOnce();
            server.halt(false);
        }
    }

    private static void writeReportOnce() {
        if (OUT_PATH.isBlank() || !WRITTEN.compareAndSet(false, true)) return;
        int hits = Item2SiteCountState.HITS.get();
        boolean passed = failureReason.isEmpty()
                && hits == 2
                && "minecraft:shield".equals(mainAfter)
                && "minecraft:diamond_sword".equals(offAfter);
        JsonObject obj = new JsonObject();
        obj.addProperty("passed", passed);
        obj.addProperty("hits", hits);
        obj.addProperty("main_hand_after", mainAfter);
        obj.addProperty("off_hand_after", offAfter);
        obj.addProperty("failure_reason", failureReason);
        String json = new GsonBuilder().setPrettyPrinting().create().toJson(obj) + "\n";
        try {
            Path p = Path.of(OUT_PATH);
            if (p.getParent() != null) Files.createDirectories(p.getParent());
            Files.writeString(p, json, StandardCharsets.UTF_8);
        } catch (IOException e) {
            LOGGER.error("[ITEM2-SITECOUNT] Failed writing report", e);
        }
    }
}
