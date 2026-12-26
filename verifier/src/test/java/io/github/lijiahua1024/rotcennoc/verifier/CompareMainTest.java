package io.github.lijiahua1024.rotcennoc.verifier;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CompareMainTest {
    @TempDir
    Path dir;
    Path forge;
    Path actual;

    @BeforeEach
    void setUp() throws IOException {
        forge = Files.createDirectory(dir.resolve("forge"));
        actual = Files.createDirectory(dir.resolve("actual"));
        Files.writeString(dir.resolve("rules.json"), "[]");
        Files.writeString(dir.resolve("scenarios.txt"), "# comment\nhurt\n");
    }

    private static void write(Path side, String file, String scenario, int entries, boolean complete) throws IOException {
        try (TraceWriter writer = new TraceWriter(side.resolve(file + ".jsonl"), scenario, 7, side.getFileName().toString())) {
            for (int i = 0; i < entries; i++) {
                JsonObject data = new JsonObject();
                data.addProperty("text", "line\nbreak <&> 中文");
                data.add("nothing", null);
                writer.record("server", i, "event", "Hurt", data);
            }
            if (complete) {
                writer.complete();
            }
        }
    }

    private List<Verdict> run() throws IOException {
        return CompareMain.run(dir.resolve("scenarios.txt"), forge, actual, dir.resolve("rules.json"));
    }

    private void assertResult(int exitCode, Verdict.Cause cause) throws IOException {
        List<Verdict> verdicts = run();
        assertEquals(exitCode, CompareMain.exitCode(verdicts));
        assertEquals(cause, verdicts.get(verdicts.size() - 1).cause());
    }

    @Test
    void writtenTracesRoundTrip() throws IOException {
        write(forge, "hurt", "hurt", 3, true);
        write(actual, "hurt", "hurt", 3, true);
        assertResult(0, Verdict.Cause.NONE);
    }

    @Test
    void runThatStoppedEarlyFails() throws IOException {
        write(forge, "hurt", "hurt", 3, true);
        write(actual, "hurt", "hurt", 3, false);
        assertResult(1, Verdict.Cause.INCOMPLETE);
    }

    @Test
    void unfinishedForgeRunIsInvalid() throws IOException {
        write(forge, "hurt", "hurt", 3, false);
        write(actual, "hurt", "hurt", 3, false);
        assertResult(2, Verdict.Cause.INCOMPLETE);
    }

    @Test
    void missingTraces() throws IOException {
        assertResult(2, Verdict.Cause.NO_TRACE);
        write(forge, "hurt", "hurt", 1, true);
        assertResult(1, Verdict.Cause.NO_TRACE);
    }

    @Test
    void unlistedAndMislabelledTracesAreInvalid() throws IOException {
        write(forge, "hurt", "hurt", 1, true);
        write(actual, "hurt", "hurt", 1, true);
        write(actual, "other", "other", 1, true);
        assertResult(2, Verdict.Cause.HEADER);
        Files.delete(actual.resolve("other.jsonl"));
        write(forge, "hurt", "other", 1, true);
        assertResult(2, Verdict.Cause.HEADER);
    }

    @Test
    void removedLineIsRejected() throws IOException {
        write(forge, "hurt", "hurt", 3, true);
        write(actual, "hurt", "hurt", 3, true);
        List<String> lines = Files.readAllLines(actual.resolve("hurt.jsonl"));
        lines.remove(2);
        Files.write(actual.resolve("hurt.jsonl"), lines);
        assertResult(1, Verdict.Cause.INCOMPLETE);
    }

    @Test
    void uselessInputIsRejected() throws IOException {
        write(forge, "hurt", "hurt", 1, true);
        assertThrows(IllegalArgumentException.class,
                () -> CompareMain.run(dir.resolve("scenarios.txt"), forge, forge, dir.resolve("rules.json")));
        Files.writeString(dir.resolve("scenarios.txt"), "# nothing\n");
        assertThrows(IllegalArgumentException.class, this::run);
    }
}
