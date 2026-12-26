package io.github.lijiahua1024.rotcennoc.verifier;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public final class TraceReader {
    private TraceReader() {
    }

    public static Trace read(Path file) throws IOException, TraceFormatException {
        return parse(Files.readAllLines(file, StandardCharsets.UTF_8));
    }

    static Trace parse(List<String> lines) throws TraceFormatException {
        if (lines.size() < 2) {
            throw new TraceFormatException("Trace needs a header and a footer, found " + lines.size() + " lines");
        }
        JsonObject header = object(lines, 0);
        if (integer(header, "format", 0) != Trace.FORMAT) {
            throw new TraceFormatException("Unsupported trace format " + header.get("format"));
        }
        int last = lines.size() - 1;
        JsonObject footer = object(lines, last);
        if (!footer.has("end")) {
            throw new TraceFormatException("Trace has no footer; the run stopped after line " + (last + 1));
        }

        List<Trace.Entry> entries = new ArrayList<>(last - 1);
        for (int line = 1; line < last; line++) {
            JsonObject json = object(lines, line);
            int index = (int) integer(json, "i", line);
            if (index != line - 1) {
                throw new TraceFormatException("Line " + (line + 1) + " has index " + index + ", expected " + (line - 1));
            }
            if (!(json.get("data") instanceof JsonObject data)) {
                throw new TraceFormatException("Line " + (line + 1) + " has no data object");
            }
            entries.add(new Trace.Entry(index, string(json, "ch", line), integer(json, "tick", line),
                    string(json, "kind", line), string(json, "name", line), data));
        }
        if (integer(footer, "entries", last) != entries.size()) {
            throw new TraceFormatException("Footer counts " + footer.get("entries") + " entries, found " + entries.size());
        }

        Trace.Status status;
        try {
            status = Trace.Status.valueOf(string(footer, "status", last));
        } catch (IllegalArgumentException e) {
            throw new TraceFormatException("Unknown status " + footer.get("status"), e);
        }
        JsonElement error = footer.get("error");
        return new Trace(string(header, "scenario", 0), integer(header, "seed", 0), string(header, "side", 0),
                List.copyOf(entries), status, error == null || error.isJsonNull() ? null : error.getAsString());
    }

    private static JsonObject object(List<String> lines, int line) throws TraceFormatException {
        try {
            return JsonParser.parseString(lines.get(line)).getAsJsonObject();
        } catch (JsonParseException | IllegalStateException e) {
            throw new TraceFormatException("Line " + (line + 1) + " is not a JSON object", e);
        }
    }

    private static String string(JsonObject json, String key, int line) throws TraceFormatException {
        JsonElement value = json.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
            throw new TraceFormatException("Line " + (line + 1) + " has no text field '" + key + "'");
        }
        return value.getAsString();
    }

    private static long integer(JsonObject json, String key, int line) throws TraceFormatException {
        JsonElement value = json.get(key);
        try {
            if (value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()) {
                return Long.parseLong(value.getAsString());
            }
        } catch (NumberFormatException e) {
            throw new TraceFormatException("Line " + (line + 1) + " field '" + key + "' is not an integer: " + value, e);
        }
        throw new TraceFormatException("Line " + (line + 1) + " has no integer field '" + key + "'");
    }
}
