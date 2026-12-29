package io.github.lijiahua1024.rotcennoc.testmods.living2;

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
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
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
import java.util.UUID;

/**
 * Fabric-side test mod for the Task 23 living2 group (LivingEntity causeFallDamage,
 * addEffect and completeUsingItem).
 */
public final class FabricLiving2TestMod implements ModInitializer {
    public static final String MOD_ID = "artynis_fabric_living2";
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

            // ---- Fall damage cases ----
            root.add("fall_observe", runFall(level, false, -1));
            root.add("fall_cancel", runFall(level, true, -1));
            root.add("fall_override", runFall(level, false, 2));

            // ---- Mob effect add cases ----
            Sheep effectSheep = EntityType.SHEEP.create(level);
            if (effectSheep == null) {
                throw new IllegalStateException("failed to create sheep");
            }
            effectSheep.setPos(BASE.getX() + 1.5, BASE.getY(), BASE.getZ() + 0.5);
            effectSheep.setNoAi(true);
            level.addFreshEntity(effectSheep);
            Living2ProbeState.resetEffect();
            boolean e1 = effectSheep.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 200, 0), null);
            JsonObject eff1 = new JsonObject();
            eff1.addProperty("result", e1);
            eff1.addProperty("storeCalls", Living2ProbeState.effectStoreCalls);
            eff1.addProperty("oldPresent", Living2ProbeState.effectLastOldPresent);
            eff1.addProperty("newAmplifier", Living2ProbeState.effectLastNewAmplifier);
            root.add("effect_first", eff1);
            boolean e2 = effectSheep.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 400, 1), null);
            JsonObject eff2 = new JsonObject();
            eff2.addProperty("result", e2);
            eff2.addProperty("storeCalls", Living2ProbeState.effectStoreCalls);
            eff2.addProperty("oldPresent", Living2ProbeState.effectLastOldPresent);
            eff2.addProperty("newAmplifier", Living2ProbeState.effectLastNewAmplifier);
            root.add("effect_second", eff2);
            effectSheep.discard();

            // ---- Item use finish case ----
            player = new ServerPlayer(server, level,
                    new GameProfile(UUID.fromString("00000000-0000-4000-8000-000000000028"), "FabricLiving2Player"));
            attachStub(server, player);
            player.setPos(BASE.getX() + 0.5, BASE.getY(), BASE.getZ() + 0.5);
            player.getInventory().clearContent();
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.POTION));
            player.startUsingItem(InteractionHand.MAIN_HAND);
            Living2ProbeState.resetComplete();
            player.handleEntityEvent((byte) 9);
            JsonObject complete = new JsonObject();
            complete.addProperty("beforeCalls", Living2ProbeState.completeBeforeCalls);
            complete.addProperty("assignCalls", Living2ProbeState.completeAssignCalls);
            complete.addProperty("storeCalls", Living2ProbeState.completeStoreCalls);
            complete.addProperty("lastAssigned", Living2ProbeState.completeLastAssigned);
            complete.addProperty("lastStored", Living2ProbeState.completeLastStored);
            ItemStack hand = player.getItemInHand(InteractionHand.MAIN_HAND);
            complete.addProperty("handItem", hand.isEmpty() ? "EMPTY" : hand.getItem().toString());
            complete.addProperty("handCount", hand.getCount());
            root.add("complete_using", complete);

            JsonObject f1 = root.getAsJsonObject("fall_observe");
            JsonObject f2 = root.getAsJsonObject("fall_cancel");
            JsonObject f3 = root.getAsJsonObject("fall_override");
            boolean ok = f1.get("returned").getAsBoolean()
                    && f1.get("headCalls").getAsInt() == 1
                    && f1.get("storeCalls").getAsInt() == 1
                    && f1.get("received").getAsInt() == 7
                    && f1.get("returnedDamage").getAsInt() == 7
                    && f2.get("returned").getAsBoolean() == false
                    && f2.get("storeCalls").getAsInt() == 0
                    && f3.get("returnedDamage").getAsInt() == 2
                    && eff1.get("result").getAsBoolean()
                    && !eff1.get("oldPresent").getAsBoolean()
                    && eff2.get("oldPresent").getAsBoolean()
                    && eff2.get("newAmplifier").getAsInt() == 1
                    && complete.get("beforeCalls").getAsInt() == 1
                    && complete.get("assignCalls").getAsInt() == 1
                    && complete.get("storeCalls").getAsInt() == 1;
            root.addProperty("ok", ok);
            clearRegionEntities(level);
            write(outProp, root);
            LOGGER.info("[LIVING2-FABRIC] Wrote report -> {}", outProp);
        } catch (Throwable t) {
            LOGGER.error("[LIVING2-FABRIC] Failed executing Fabric living2 test", t);
            writeError(outProp, t);
        } finally {
            Living2ProbeState.resetFall();
            Living2ProbeState.resetEffect();
            Living2ProbeState.resetComplete();
            if (player != null) {
                player.discard();
            }
            if ("true".equalsIgnoreCase(System.getProperty("artynis.t23.halt", "true"))) {
                server.halt(false);
            }
        }
    }

    private static JsonObject runFall(ServerLevel level, boolean cancelHead, int overrideDamage) {
        Sheep sheep = EntityType.SHEEP.create(level);
        if (sheep == null) {
            throw new IllegalStateException("failed to create sheep");
        }
        sheep.setPos(BASE.getX() + 0.5, BASE.getY(), BASE.getZ() + 0.5);
        sheep.setNoAi(true);
        level.addFreshEntity(sheep);
        Living2ProbeState.resetFall();
        Living2ProbeState.fallCancelHead = cancelHead;
        Living2ProbeState.fallOverrideDamage = overrideDamage;
        float healthBefore = sheep.getHealth();
        boolean returned = sheep.causeFallDamage(10.0F, 1.0F, level.damageSources().fall());
        float healthAfter = sheep.getHealth();
        JsonObject obj = new JsonObject();
        obj.addProperty("returned", returned);
        obj.addProperty("headCalls", Living2ProbeState.fallHeadCalls);
        obj.addProperty("storeCalls", Living2ProbeState.fallStoreCalls);
        obj.addProperty("received", Living2ProbeState.fallLastReceived);
        obj.addProperty("returnedDamage", Living2ProbeState.fallLastReturned);
        obj.addProperty("healthDelta", Float.toString(healthBefore - healthAfter));
        sheep.discard();
        clearRegionEntities(level);
        return obj;
    }

    private static void clearRegionEntities(ServerLevel level) {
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
