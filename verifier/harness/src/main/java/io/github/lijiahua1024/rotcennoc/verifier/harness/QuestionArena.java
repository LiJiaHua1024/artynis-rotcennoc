package io.github.lijiahua1024.rotcennoc.verifier.harness;

import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import io.github.lijiahua1024.rotcennoc.testmod.TestHooks;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.core.BlockPos;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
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
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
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
    private static volatile AtomicInteger entityIdCounter;

    private QuestionArena() {
    }

    /**
     * Resets Minecraft's global {@code Entity.ENTITY_COUNTER} to a deterministic, disjoint block
     * derived from {@code questionId} before running a {@link QuestionScenario}. Prevents entity
     * creation in earlier scenarios of a batch from shifting entity IDs (and entity {@code toString}
     * messages such as {@code Marker['Marker'/35, ...]}) relative to solo {@code --per-spec-scenario}
     * control and auto-revert runs.
     */
    static void resetEntityIdCounterForQuestion(String questionId) {
        AtomicInteger counter = locateEntityIdCounter();
        int block = 0;
        if (questionId != null && questionId.length() >= 2
                && (questionId.charAt(0) == 'Q' || questionId.charAt(0) == 'q')) {
            try {
                block = Math.abs(Integer.parseInt(questionId.substring(1)));
            } catch (NumberFormatException ignored) {
                block = Math.abs(questionId.hashCode()) % 10_000;
            }
        } else if (questionId != null) {
            block = Math.abs(questionId.hashCode()) % 10_000;
        }
        counter.set(100_000 + block * 1_000);
    }

    private static AtomicInteger locateEntityIdCounter() {
        AtomicInteger cached = entityIdCounter;
        if (cached != null) {
            return cached;
        }
        Field found = null;
        for (Field f : Entity.class.getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers()) && f.getType() == AtomicInteger.class) {
                if (found != null) {
                    throw new IllegalStateException("Ambiguous static AtomicInteger fields on Entity: "
                            + found.getName() + " and " + f.getName());
                }
                found = f;
            }
        }
        if (found == null) {
            throw new IllegalStateException("Could not locate Entity.ENTITY_COUNTER (static AtomicInteger)");
        }
        try {
            found.setAccessible(true);
            AtomicInteger val = (AtomicInteger) found.get(null);
            if (val == null) {
                throw new IllegalStateException("Entity.ENTITY_COUNTER is null");
            }
            entityIdCounter = val;
            return val;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Failed to access Entity.ENTITY_COUNTER", e);
        }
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

    /**
     * Creates an in-memory {@link Connection} backed by a live Netty {@code EmbeddedChannel}
     * without exposing {@code io.netty.channel.*} types to question scenarios.
     */
    public static ConnectedConnection createConnection() {
        return createConnection(null);
    }

    public static ConnectedConnection createConnection(@Nullable Consumer<Packet<?>> packetListener) {
        ConnectedConnection conn = new ConnectedConnection(packetListener);
        conn.activate();
        return conn;
    }

    /**
     * Creates a deterministic {@link ServerPlayer} backed by a live in-memory {@link Connection}
     * and joins them into {@code server.getPlayerList()} via {@code placeNewPlayer}.
     *
     * <p>Always use inside {@code try}-with-resources so the player is removed from
     * {@code PlayerList} and the underlying channel is closed when the scenario ends.
     */
    public static ConnectedPlayer joinPlayer(
            MinecraftServer server,
            ServerLevel level,
            String name,
            BlockPos pos,
            GameType gameType,
            ScenarioContext ctx
    ) {
        return joinPlayer(server, level, name, pos, gameType, ctx, null);
    }

    public static ConnectedPlayer joinPlayer(
            MinecraftServer server,
            ServerLevel level,
            String name,
            BlockPos pos,
            GameType gameType,
            ScenarioContext ctx,
            @Nullable Consumer<Packet<?>> packetListener
    ) {
        UUID uuid = UUID.nameUUIDFromBytes(("artynis-question-player:" + name).getBytes(StandardCharsets.UTF_8));
        ServerPlayer existing = server.getPlayerList().getPlayer(uuid);
        if (existing != null) {
            server.getPlayerList().remove(existing);
        }
        ServerPlayer player = new ServerPlayer(server, level, new GameProfile(uuid, name));
        player.setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
        ConnectedConnection conn = createConnection(packetListener);
        try {
            server.getPlayerList().placeNewPlayer(conn, player);
            if (player.level() != level) {
                player.teleportTo(level, pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, 0.0f, 0.0f);
            } else {
                player.teleportTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
            }
            player.gameMode.changeGameModeForPlayer(gameType);
            return new ConnectedPlayer(server, player, conn);
        } catch (Throwable t) {
            if (server.getPlayerList().getPlayers().contains(player)) {
                server.getPlayerList().remove(player);
            }
            conn.close();
            throw t;
        }
    }

    /**
     * In-memory {@link Connection} backed by an internal Netty {@code EmbeddedChannel}.
     * Public signatures expose only allowed Minecraft and JDK types so scenarios remain within
     * the anti-cheat allowlist.
     */
    public static final class ConnectedConnection extends Connection implements AutoCloseable {
        private EmbeddedChannel embeddedChannel;
        private volatile Consumer<Packet<?>> packetListener;
        private volatile boolean disconnected;
        private volatile Component disconnectReason;

        private ConnectedConnection(@Nullable Consumer<Packet<?>> packetListener) {
            super(PacketFlow.SERVERBOUND);
            this.packetListener = packetListener;
        }

        private void activate() {
            this.embeddedChannel = new EmbeddedChannel(this);
        }

        public void setPacketListener(@Nullable Consumer<Packet<?>> packetListener) {
            this.packetListener = packetListener;
        }

        public boolean wasDisconnected() {
            return disconnected;
        }

        @Nullable
        public Component disconnectReason() {
            return disconnectReason;
        }

        @Override
        public boolean isConnected() {
            return !disconnected && embeddedChannel != null && embeddedChannel.isOpen();
        }

        @Override
        public void send(Packet<?> packet) {
            send(packet, null);
        }

        @Override
        public void send(Packet<?> packet, @Nullable PacketSendListener listener) {
            Consumer<Packet<?>> sink = this.packetListener;
            if (sink != null && packet != null) {
                sink.accept(packet);
            }
        }

        @Override
        public void disconnect(Component reason) {
            this.disconnected = true;
            this.disconnectReason = reason;
            if (embeddedChannel != null && embeddedChannel.isOpen()) {
                embeddedChannel.close();
            }
        }

        @Override
        public void close() {
            this.packetListener = null;
            this.disconnected = true;
            if (embeddedChannel != null) {
                embeddedChannel.finishAndReleaseAll();
            }
        }
    }

    /** Auto-closing handle for a connected {@link ServerPlayer} registered in {@code PlayerList}. */
    public static final class ConnectedPlayer implements AutoCloseable {
        private final MinecraftServer server;
        private final ServerPlayer player;
        private final ConnectedConnection connection;
        private boolean closed;

        private ConnectedPlayer(MinecraftServer server, ServerPlayer player, ConnectedConnection connection) {
            this.server = server;
            this.player = player;
            this.connection = connection;
        }

        public ServerPlayer player() {
            return player;
        }

        public ConnectedConnection connection() {
            return connection;
        }

        public void setPacketListener(@Nullable Consumer<Packet<?>> packetListener) {
            connection.setPacketListener(packetListener);
        }

        @Override
        public void close() {
            if (closed) {
                return;
            }
            closed = true;
            connection.setPacketListener(null);
            try {
                if (server.getPlayerList().getPlayers().contains(player)) {
                    server.getPlayerList().remove(player);
                }
            } finally {
                connection.close();
            }
        }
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
