package io.github.lijiahua1024.rotcennoc.testmods.startattack;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.common.collect.ImmutableList;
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
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.Brain;
import net.minecraft.world.entity.ai.behavior.StartAttacking;
import net.minecraft.world.entity.ai.behavior.declarative.MemoryAccessor;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.level.GameType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Fabric-side test mod for the Task 23 startattack conflict group.
 * Its mixin mimics puzzles-lib's StartAttacking mixin (@ModifyVariable at LOAD ordinal=1 plus
 * @Inject at the MemoryAccessor.set INVOKE on lambda$create$1).
 */
public final class FabricStartAttackTestMod implements ModInitializer {
    public static final String MOD_ID = "artynis_fabric_startattack";
    private static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);
    private static final BlockPos BASE = new BlockPos(1400, 100, 1400);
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

    private static Method findLambda() {
        for (Method m : StartAttacking.class.getDeclaredMethods()) {
            Class<?>[] p = m.getParameterTypes();
            if (p.length == 7 && p[0] == Predicate.class && p[1] == Function.class
                    && p[2] == MemoryAccessor.class && p[3] == MemoryAccessor.class
                    && p[4] == ServerLevel.class && p[5] == Mob.class && p[6] == long.class
                    && m.getReturnType() == boolean.class) {
                m.setAccessible(true);
                return m;
            }
        }
        throw new IllegalStateException("StartAttacking lambda method not found");
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void runProbe(MinecraftServer server, String outProp) {
        JsonObject root = new JsonObject();
        ServerLevel level = server.overworld();
        Mob zombie = null;
        ServerPlayer player = null;
        ServerPlayer other = null;
        try {
            level.getChunk(BASE.getX() >> 4, BASE.getZ() >> 4);
            server.setDifficulty(Difficulty.HARD, true);
            zombie = EntityType.ZOMBIE.create(level);
            if (zombie == null) {
                throw new IllegalStateException("failed to create zombie");
            }
            zombie.setPos(BASE.getX() + 0.5, BASE.getY(), BASE.getZ() + 0.5);
            zombie.setNoAi(true);
            level.addFreshEntity(zombie);
            player = new ServerPlayer(server, level, new GameProfile(UUID.fromString("00000000-0000-4000-8000-000000000035"), "StartAttackPlayer"));
            attachStub(server, player);
            player.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
            player.setPos(BASE.getX() + 0.5, BASE.getY(), BASE.getZ() + 2.5);
            other = new ServerPlayer(server, level, new GameProfile(UUID.fromString("00000000-0000-4000-8000-000000000036"), "StartAttackOther"));
            attachStub(server, other);
            other.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
            other.setPos(BASE.getX() + 0.5, BASE.getY(), BASE.getZ() + 3.5);

            Method lambda = findLambda();
            Brain<LivingEntity> brain = new Brain<>(java.util.List.of(MemoryModuleType.ATTACK_TARGET, MemoryModuleType.CANT_REACH_WALK_TARGET_SINCE), java.util.List.of(), ImmutableList.of(), () -> null);
            MemoryAccessor attack = new MemoryAccessor(brain, MemoryModuleType.ATTACK_TARGET, null);
            MemoryAccessor cantReach = new MemoryAccessor(brain, MemoryModuleType.CANT_REACH_WALK_TARGET_SINCE, null);
            Predicate<Mob> predicate = mob -> true;
            ServerPlayer targetPlayer = player;
            Function<Mob, Optional<? extends LivingEntity>> function = mob -> Optional.of(targetPlayer);

            // Case 1: observe
            StartAttackProbeState.reset();
            brain.eraseMemory(MemoryModuleType.ATTACK_TARGET);
            brain.setMemory(MemoryModuleType.CANT_REACH_WALK_TARGET_SINCE, Optional.of(123L));
            boolean ret1 = (boolean) lambda.invoke(null, predicate, function, attack, cantReach, level, zombie, 0L);
            root.add("case_observe", describe(ret1, brain, player, null));

            // Case 2: replace target through @ModifyVariable
            StartAttackProbeState.reset();
            StartAttackProbeState.replace = true;
            StartAttackProbeState.replacement = other;
            brain.eraseMemory(MemoryModuleType.ATTACK_TARGET);
            brain.setMemory(MemoryModuleType.CANT_REACH_WALK_TARGET_SINCE, Optional.of(123L));
            boolean ret2 = (boolean) lambda.invoke(null, predicate, function, attack, cantReach, level, zombie, 0L);
            root.add("case_replace", describe(ret2, brain, null, other));

            // Case 3: cancel through @Inject after MemoryAccessor.set
            StartAttackProbeState.reset();
            StartAttackProbeState.cancel = true;
            brain.eraseMemory(MemoryModuleType.ATTACK_TARGET);
            brain.setMemory(MemoryModuleType.CANT_REACH_WALK_TARGET_SINCE, Optional.of(123L));
            boolean ret3 = (boolean) lambda.invoke(null, predicate, function, attack, cantReach, level, zombie, 0L);
            root.add("case_cancel", describe(ret3, brain, null, null));

            JsonObject o1 = root.getAsJsonObject("case_observe");
            JsonObject o2 = root.getAsJsonObject("case_replace");
            JsonObject o3 = root.getAsJsonObject("case_cancel");
            boolean ok = o1.get("modifyCalls").getAsInt() == 1
                    && o1.get("afterSetCalls").getAsInt() == 1
                    && o1.get("returned").getAsBoolean()
                    && o1.get("targetIsPlayer").getAsBoolean()
                    && !o1.get("cantReachPresent").getAsBoolean()
                    && o2.get("modifyCalls").getAsInt() == 1
                    && o2.get("afterSetCalls").getAsInt() == 1
                    && o2.get("returned").getAsBoolean()
                    && o2.get("targetIsReplacement").getAsBoolean()
                    && !o2.get("cantReachPresent").getAsBoolean()
                    && o3.get("modifyCalls").getAsInt() == 1
                    && o3.get("afterSetCalls").getAsInt() == 1
                    && !o3.get("returned").getAsBoolean();
            root.addProperty("ok", ok);
            write(outProp, root);
            LOGGER.info("[STARTATTACK-FABRIC] Wrote report -> {}", outProp);
        } catch (Throwable t) {
            LOGGER.error("[STARTATTACK-FABRIC] Failed executing Fabric startattack test", t);
            writeError(outProp, t);
        } finally {
            StartAttackProbeState.reset();
            if (zombie != null) {
                zombie.discard();
            }
            if (player != null) {
                player.discard();
            }
            if (other != null) {
                other.discard();
            }
            if ("true".equalsIgnoreCase(System.getProperty("artynis.t23.halt", "true"))) {
                server.halt(false);
            }
        }
    }

    private static JsonObject describe(boolean returned, Brain<LivingEntity> brain, ServerPlayer player, ServerPlayer other) {
        JsonObject obj = new JsonObject();
        obj.addProperty("modifyCalls", StartAttackProbeState.modifyCalls);
        obj.addProperty("afterSetCalls", StartAttackProbeState.afterSetCalls);
        obj.addProperty("returned", returned);
        Optional<LivingEntity> target = brain.getMemory(MemoryModuleType.ATTACK_TARGET);
        obj.addProperty("targetPresent", target.isPresent());
        obj.addProperty("targetIsPlayer", player != null && target.isPresent() && target.get() == player);
        obj.addProperty("targetIsReplacement", other != null && target.isPresent() && target.get() == other);
        obj.addProperty("cantReachPresent", brain.getMemory(MemoryModuleType.CANT_REACH_WALK_TARGET_SINCE).isPresent());
        return obj;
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
