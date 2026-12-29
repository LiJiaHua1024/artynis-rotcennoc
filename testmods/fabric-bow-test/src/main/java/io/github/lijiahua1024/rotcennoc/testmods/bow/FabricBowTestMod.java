package io.github.lijiahua1024.rotcennoc.testmods.bow;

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
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * Fabric-side test mod for the Task 23 bow conflict group.
 * Its mixin mimics puzzles-lib's BowItemFabricMixin (inject before the first ItemStack.isEmpty()
 * call plus @ModifyVariable(method="releaseUsing", at=@At("STORE"), ordinal=1)).
 */
public final class FabricBowTestMod implements ModInitializer {
    public static final String MOD_ID = "artynis_fabric_bow";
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
                    new GameProfile(UUID.fromString("00000000-0000-4000-8000-000000000024"), "FabricBowPlayer"));
            attachStub(server, player);
            player.setPos(BASE.getX() + 0.5, BASE.getY(), BASE.getZ() + 0.5);
            BowItem bowItem = (BowItem) Items.BOW;

            // Case A: full charge, 1 arrow, no probe overrides
            clearArrows(level);
            player.getInventory().clearContent();
            player.getInventory().add(new ItemStack(Items.ARROW, 1));
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.BOW));
            BowProbeState.reset();
            bowItem.releaseUsing(player.getItemInHand(InteractionHand.MAIN_HAND), level, player, 72000 - 20);
            List<AbstractArrow> arrowsA = level.getEntitiesOfClass(AbstractArrow.class, BOX);
            JsonObject a = describeArrows(arrowsA, player, BowProbeState.preIsEmptyCalls, BowProbeState.chargeStores);
            root.add("case_full", a);

            // Case B: mimic overrides stored charge to 10 while vanilla charge is 2
            clearArrows(level);
            player.getInventory().clearContent();
            player.getInventory().add(new ItemStack(Items.ARROW, 1));
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.BOW));
            BowProbeState.reset();
            BowProbeState.chargeOverride = 10;
            bowItem.releaseUsing(player.getItemInHand(InteractionHand.MAIN_HAND), level, player, 72000 - 2);
            List<AbstractArrow> arrowsB = level.getEntitiesOfClass(AbstractArrow.class, BOX);
            JsonObject b = describeArrows(arrowsB, player, BowProbeState.preIsEmptyCalls, BowProbeState.chargeStores);
            root.add("case_charge_override", b);

            // Case C: mimic cancels at the isEmpty injection point
            clearArrows(level);
            player.getInventory().clearContent();
            player.getInventory().add(new ItemStack(Items.ARROW, 1));
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.BOW));
            BowProbeState.reset();
            BowProbeState.interrupt = true;
            bowItem.releaseUsing(player.getItemInHand(InteractionHand.MAIN_HAND), level, player, 72000 - 20);
            List<AbstractArrow> arrowsC = level.getEntitiesOfClass(AbstractArrow.class, BOX);
            JsonObject c = describeArrows(arrowsC, player, BowProbeState.preIsEmptyCalls, BowProbeState.chargeStores);
            root.add("case_interrupt", c);

            boolean ok = a.get("arrows").getAsInt() == 1
                    && a.get("arrowsLeft").getAsInt() == 0
                    && a.get("preCalls").getAsInt() == 1
                    && a.get("chargeStores").getAsInt() == 1
                    && b.get("arrows").getAsInt() == 1
                    && b.get("velocity").getAsFloat() < a.get("velocity").getAsFloat()
                    && c.get("arrows").getAsInt() == 0
                    && c.get("arrowsLeft").getAsInt() == 1
                    && c.get("preCalls").getAsInt() == 1
                    && c.get("chargeStores").getAsInt() == 0;
            root.addProperty("ok", ok);
            clearArrows(level);
            write(outProp, root);
            LOGGER.info("[BOW-FABRIC] Wrote report -> {}", outProp);
        } catch (Throwable t) {
            LOGGER.error("[BOW-FABRIC] Failed executing Fabric bow test", t);
            writeError(outProp, t);
        } finally {
            BowProbeState.reset();
            if (player != null) {
                player.discard();
            }
            if ("true".equalsIgnoreCase(System.getProperty("artynis.t23.halt", "true"))) {
                server.halt(false);
            }
        }
    }

    private static JsonObject describeArrows(List<AbstractArrow> arrows, ServerPlayer player, int preCalls, int chargeStores) {
        arrows.sort(Comparator.<AbstractArrow>comparingDouble(Entity::getX).thenComparingDouble(Entity::getZ));
        JsonObject obj = new JsonObject();
        obj.addProperty("arrows", arrows.size());
        if (!arrows.isEmpty()) {
            AbstractArrow arrow = arrows.get(0);
            double dx = arrow.getDeltaMovement().x;
            double dy = arrow.getDeltaMovement().y;
            double dz = arrow.getDeltaMovement().z;
            obj.addProperty("velocity", (float) Math.sqrt(dx * dx + dy * dy + dz * dz));
            obj.addProperty("pickup", arrow.pickup.name());
        } else {
            obj.addProperty("velocity", -1.0F);
            obj.addProperty("pickup", "NONE");
        }
        obj.addProperty("arrowsLeft", countItem(player, Items.ARROW));
        obj.addProperty("preCalls", preCalls);
        obj.addProperty("chargeStores", chargeStores);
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

    private static void clearArrows(ServerLevel level) {
        for (AbstractArrow arrow : level.getEntitiesOfClass(AbstractArrow.class, BOX)) {
            arrow.discard();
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
