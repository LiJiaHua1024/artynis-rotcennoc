package io.github.lijiahua1024.rotcennoc.verifier;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Writes one trace as JSON lines: a header, the entries, then a footer.
 *
 * <p>Every line is flushed. If the game dies, the footer is missing and the reader rejects the trace.
 */
public final class TraceWriter implements AutoCloseable {
    private static final Gson GSON = new GsonBuilder().serializeNulls().disableHtmlEscaping().create();

    private final BufferedWriter out;
    private int count;
    private boolean finished;

    public TraceWriter(Path file, String scenario, long seed, String side) throws IOException {
        Files.createDirectories(file.toAbsolutePath().getParent());
        out = Files.newBufferedWriter(file, StandardCharsets.UTF_8);
        JsonObject header = new JsonObject();
        header.addProperty("format", Trace.FORMAT);
        header.addProperty("scenario", scenario);
        header.addProperty("seed", seed);
        header.addProperty("side", side);
        writeLine(header);
    }

    public synchronized void record(String channel, long tick, String kind, String name, JsonObject data) {
        if (finished) {
            throw new IllegalStateException("Trace already finished, late entry " + kind + ":" + name);
        }
        JsonObject line = new JsonObject();
        line.addProperty("i", count);
        line.addProperty("ch", channel);
        line.addProperty("tick", tick);
        line.addProperty("kind", kind);
        line.addProperty("name", name);
        line.add("data", data);
        try {
            writeLine(line);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        count++;
    }

    public void complete() throws IOException {
        finish(Trace.Status.COMPLETED, null);
    }

    public void crash(Throwable error) throws IOException {
        finish(Trace.Status.CRASHED, error.toString());
    }

    private synchronized void finish(Trace.Status status, String error) throws IOException {
        if (finished) {
            throw new IllegalStateException("Trace already finished");
        }
        finished = true;
        JsonObject footer = new JsonObject();
        footer.addProperty("end", true);
        footer.addProperty("entries", count);
        footer.addProperty("status", status.name());
        footer.addProperty("error", error);
        writeLine(footer);
    }

    private void writeLine(JsonObject line) throws IOException {
        out.write(GSON.toJson(line));
        out.write('\n');
        out.flush();
    }

    /** Closes the file. Without a prior {@link #complete()} or {@link #crash} the trace stays unfinished. */
    @Override
    public synchronized void close() throws IOException {
        finished = true;
        out.close();
    }
}
