package io.github.lijiahua1024.rotcennoc.verifier.harness;

import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import io.github.lijiahua1024.rotcennoc.testmod.TestHooks;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.eventbus.api.EventPriority;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Isolated, deterministic arena and helper utilities for per-question {@link QuestionScenario}
 * implementations (D35).
 *
 * <p>Uses coordinates centered at {@code (2000, 100, 2000)}, separated from all legacy s01-s48
 * arenas, and provides auto-closing Forge event-bus scopes and fake {@link ServerPlayer} creation.
 */
public final class QuestionArena {
    public static final BlockPos ORIGIN = new BlockPos(2000, 100, 2000);
    public static final AABB ARENA_BOX = new AABB(1984.0, 90.0, 1984.0, 2016.0, 120.0, 2016.0);

    private QuestionArena() {
    }

    /**
     * Force-loads the 3x3 chunk region around each requested position and synchronously generates
     * its 5x5 neighborhood so entity sections reach {@code ENTITY_TICKING} before scenarios run.
     */
    public static void ensureArenaLoaded(ServerLevel level, List<BlockPos> positions) {
        List<BlockPos> targets = (positions == null || positions.isEmpty()) ? List.of(ORIGIN) : positions;
        boolean anyPending = false;
        for (BlockPos p : targets) {
            int cx = p.getX() >> 4;
            int cz = p.getZ() >> 4;
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    level.setChunkForced(cx + dx, cz + dz, true);
                }
            }
            if (!level.isPositionEntityTicking(p)) {
                anyPending = true;
                for (int dx = -2; dx <= 2; dx++) {
                    for (int dz = -2; dz <= 2; dz++) {
                        level.getChunk(cx + dx, cz + dz);
                    }
                }
            }
        }
        if (anyPending) {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
            while (!allEntityTicking(level, targets) && System.nanoTime() < deadline) {
                level.getChunkSource().tick(() -> true, false);
                if (!(level.getChunkSource().pollTask() | level.getServer().pollTask())) {
                    LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(1));
                }
            }
        }
    }

    private static boolean allEntityTicking(ServerLevel level, List<BlockPos> targets) {
        for (BlockPos p : targets) {
            if (!level.isPositionEntityTicking(p)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Discards all non-player entities inside {@link #ARENA_BOX} and restores a flat 9x9 stone
     * floor at {@code y = 99} with clear air at {@code y = 100..104}.
     */
    public static void clearArena(ServerLevel level) {
        for (Entity e : level.getEntities((Entity) null, ARENA_BOX, ent -> !(ent instanceof Player))) {
            e.discard();
        }
        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                int x = ORIGIN.getX() + dx;
                int z = ORIGIN.getZ() + dz;
                level.setBlock(new BlockPos(x, ORIGIN.getY() - 1, z), Blocks.STONE.defaultBlockState(), 3);
                for (int dy = 0; dy <= 4; dy++) {
                    BlockPos p = new BlockPos(x, ORIGIN.getY() + dy, z);
                    if (!level.getBlockState(p).isAir()) {
                        level.setBlock(p, Blocks.AIR.defaultBlockState(), 3);
                    }
                }
            }
        }
    }

    /**
     * Creates a deterministic fake {@link ServerPlayer} with an attached {@link RecordingPacketListener}.
     */
    public static ServerPlayer createFakePlayer(
            MinecraftServer server,
            ServerLevel level,
            String name,
            BlockPos pos,
            GameType gameType,
            ScenarioContext ctx
    ) {
        return createFakePlayer(server, level, name, pos, gameType, ctx, false);
    }

    public static ServerPlayer createFakePlayer(
            MinecraftServer server,
            ServerLevel level,
            String name,
            BlockPos pos,
            GameType gameType,
            ScenarioContext ctx,
            boolean recordPackets
    ) {
        UUID uuid = UUID.nameUUIDFromBytes(("artynis-question-player:" + name).getBytes(StandardCharsets.UTF_8));
        ServerPlayer player = new ServerPlayer(server, level, new GameProfile(uuid, name));
        RecordingPacketListener.attach(server, player, ctx, recordPackets);
        player.setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
        player.gameMode.changeGameModeForPlayer(gameType);
        return player;
    }

    /** Opens an auto-closing Forge {@code EVENT_BUS} scope that unregisters every listener on close. */
    public static EventScope events() {
        return new EventScope();
    }

    /** Opens an auto-closing {@link TestHooks} sink bound to {@code ctx.recordEvent(...)}. */
    public static TestHookScope testHooks(ScenarioContext ctx, Supplier<String> caseNameSupplier) {
        return new TestHookScope(ctx, caseNameSupplier);
    }

    public static final class EventScope implements AutoCloseable {
        private final List<Object> listeners = new ArrayList<>();

        public <T extends Event> void on(Consumer<T> listener) {
            MinecraftForge.EVENT_BUS.addListener(listener);
            listeners.add(listener);
        }

        public <T extends Event> void on(EventPriority priority, Consumer<T> listener) {
            MinecraftForge.EVENT_BUS.addListener(priority, listener);
            listeners.add(listener);
        }

        public <T extends Event> void on(EventPriority priority, boolean receiveCanceled,
                                         Class<T> eventType, Consumer<T> listener) {
            MinecraftForge.EVENT_BUS.addListener(priority, receiveCanceled, eventType, listener);
            listeners.add(listener);
        }

        @Override
        public void close() {
            for (int i = listeners.size() - 1; i >= 0; i--) {
                MinecraftForge.EVENT_BUS.unregister(listeners.get(i));
            }
            listeners.clear();
        }
    }

    public static final class TestHookScope implements AutoCloseable {
        public TestHookScope(ScenarioContext ctx, Supplier<String> caseNameSupplier) {
            TestHooks.reset();
            TestHooks.setSink((hookName, fields) -> {
                JsonObject data = NbtJson.fromMap(fields);
                if (caseNameSupplier != null) {
                    String caseName = caseNameSupplier.get();
                    if (caseName != null) {
                        data.addProperty("case", caseName);
                    }
                }
                ctx.recordEvent(hookName, data);
            });
        }

        @Override
        public void close() {
            TestHooks.reset();
        }
    }
}
