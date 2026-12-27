package io.github.lijiahua1024.rotcennoc.verifier.harness;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.lijiahua1024.rotcennoc.verifier.TraceWriter;
import net.minecraft.server.MinecraftServer;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Active recording context for one scenario execution.
 * Routes server-thread calls onto channel "server" and non-server-thread calls onto "network"/"async".
 */
public final class ScenarioContext implements AutoCloseable, TraceLogAppender.LogTraceSink {
    private static final Gson GSON = new GsonBuilder().serializeNulls().disableHtmlEscaping().create();

    private final MinecraftServer server;
    private final long startTick;
    private final long tickOffset;
    private final TraceWriter writer;
    private final BufferedWriter stageOut;

    private ScenarioContext(MinecraftServer server, long startTick, long tickOffset,
                            TraceWriter writer, BufferedWriter stageOut) {
        this.server = server;
        this.startTick = startTick;
        this.tickOffset = tickOffset;
        this.writer = writer;
        this.stageOut = stageOut;
    }

    public static ScenarioContext openTrace(MinecraftServer server, Path file, String scenario, long seed, String side)
            throws IOException {
        return new ScenarioContext(server, server.getTickCount(), 0L,
                new TraceWriter(file, scenario, seed, side), null);
    }

    public static ScenarioContext openStage(MinecraftServer server, Path stageFile) throws IOException {
        Files.createDirectories(stageFile.toAbsolutePath().getParent());
        return new ScenarioContext(server, server.getTickCount(), 0L, null,
                Files.newBufferedWriter(stageFile, StandardCharsets.UTF_8));
    }

    public static ScenarioContext openReloadTrace(MinecraftServer server, Path stageFile, Path outFile,
                                                  String scenario, long seed, String side, long reloadTickOffset)
            throws IOException {
        TraceWriter writer = new TraceWriter(outFile, scenario, seed, side);
        if (Files.exists(stageFile)) {
            List<String> lines = Files.readAllLines(stageFile, StandardCharsets.UTF_8);
            for (String line : lines) {
                if (line.isBlank()) {
                    continue;
                }
                JsonObject obj = JsonParser.parseString(line).getAsJsonObject();
                writer.record(
                        obj.get("ch").getAsString(),
                        obj.get("tick").getAsLong(),
                        obj.get("kind").getAsString(),
                        obj.get("name").getAsString(),
                        obj.getAsJsonObject("data")
                );
            }
        }
        return new ScenarioContext(server, server.getTickCount(), reloadTickOffset, writer, null);
    }

    public long relativeTick() {
        return tickOffset + (server.getTickCount() - startTick);
    }

    public String currentChannel() {
        if (server.isSameThread()) {
            return "server";
        }
        String threadName = Thread.currentThread().getName();
        if (threadName.contains("Netty")) {
            return "network";
        }
        return "async";
    }

    public synchronized void record(String channel, String kind, String name, JsonObject data) {
        long tick = relativeTick();
        if (writer != null) {
            writer.record(channel, tick, kind, name, data);
        } else if (stageOut != null) {
            JsonObject line = new JsonObject();
            line.addProperty("ch", channel);
            line.addProperty("tick", tick);
            line.addProperty("kind", kind);
            line.addProperty("name", name);
            line.add("data", data);
            try {
                stageOut.write(GSON.toJson(line));
                stageOut.write('\n');
                stageOut.flush();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }

    public void recordEvent(String name, JsonObject data) {
        record(currentChannel(), "event", name, data);
    }

    public void recordReturn(String name, JsonObject data) {
        record(currentChannel(), "return", name, data);
    }

    public void recordRegistry(String name, JsonObject data) {
        record(currentChannel(), "registry", name, data);
    }

    public void recordBlockNbt(String name, JsonObject data) {
        record(currentChannel(), "block_nbt", name, data);
    }

    public void recordEntityNbt(String name, JsonObject data) {
        record(currentChannel(), "entity_nbt", name, data);
    }

    public void recordItemNbt(String name, JsonObject data) {
        record(currentChannel(), "item_nbt", name, data);
    }

    public void recordPacket(String name, JsonObject data) {
        record(currentChannel(), "packet", name, data);
    }

    public void recordLog(String levelName, JsonObject data) {
        record(currentChannel(), "log", levelName, data);
    }

    public void complete() throws IOException {
        if (writer != null) {
            writer.complete();
        }
    }

    public void crash(Throwable t) throws IOException {
        if (writer != null) {
            writer.crash(t);
        }
    }

    @Override
    public void close() throws IOException {
        if (writer != null) {
            writer.close();
        }
        if (stageOut != null) {
            stageOut.close();
        }
    }
}
