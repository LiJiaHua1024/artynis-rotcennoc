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

    @Test
    void loadsIntermediaryMappingsForClassesMethodsFieldsAndLeavesDefaultRunUnchanged() throws IOException {
        Path mojMap = dir.resolve("mappings.txt");
        Files.writeString(mojMap, """
                # comment
                net.minecraft.world.item.crafting.RecipeManager -> cfu:
                    org.slf4j.Logger LOGGER -> b
                    10:20:void apply(net.minecraft.world.level.Level,int[]) -> a
                net.minecraft.world.level.Level -> bsu:
                net.minecraft.world.entity.Marker -> bgc:
                """);
        Path interJar = dir.resolve("intermediary.jar");
        try (java.util.jar.JarOutputStream jos = new java.util.jar.JarOutputStream(Files.newOutputStream(interJar))) {
            jos.putNextEntry(new java.util.jar.JarEntry("mappings/mappings.tiny"));
            jos.write(("tiny\t2\t0\tofficial\tintermediary\n"
                    + "c\tcfu\tnet/minecraft/class_1863\n"
                    + "\tf\tLorg/slf4j/Logger;\tb\tfield_44006\n"
                    + "\tm\t(Lbsu;[I)V\ta\tmethod_20705\n"
                    + "c\tbsu\tnet/minecraft/class_1937\n"
                    + "c\tbgc\tnet/minecraft/class_6335\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
            jos.closeEntry();
        }
        IntermediaryClassNames loaded = IntermediaryClassNames.loadFromFiles(mojMap, interJar);
        assertEquals("net.minecraft.world.item.crafting.RecipeManager", loaded.fullDotMap().get("net.minecraft.class_1863"));
        assertEquals("Marker", loaded.simpleClassMap().get("class_6335"));
        assertEquals("apply", loaded.methodMap().get("method_20705"));
        assertEquals("LOGGER", loaded.fieldMap().get("field_44006"));

        try (TraceWriter fw = new TraceWriter(forge.resolve("hurt.jsonl"), "hurt", 7, "forge");
             TraceWriter aw = new TraceWriter(actual.resolve("hurt.jsonl"), "hurt", 7, "actual")) {
            JsonObject fData = new JsonObject();
            fData.addProperty("logger", "net.minecraft.world.item.crafting.RecipeManager");
            fData.addProperty("message", "Duplicate Marker['Marker'/2] in apply via LOGGER");
            fw.record("server", 1, "log", "WARN", fData);
            JsonObject fRet = new JsonObject();
            fRet.addProperty("cls", "net.minecraft.world.level.Level");
            fw.record("server", 1, "return", "check", fRet);
            fw.complete();

            JsonObject aData = new JsonObject();
            aData.addProperty("logger", "net.minecraft.class_1863");
            aData.addProperty("message", "Duplicate class_6335['Marker'/2] in method_20705 via field_44006");
            aw.record("server", 1, "log", "WARN", aData);
            JsonObject aRet = new JsonObject();
            aRet.addProperty("cls", "net.minecraft.class_1937");
            aw.record("server", 1, "return", "check", aRet);
            aw.complete();
        }
        // Default CompareMain.run (used by revert checks) does NOT remap Intermediary names.
        List<Verdict> unmapped = CompareMain.run(dir.resolve("scenarios.txt"), forge, actual, dir.resolve("rules.json"));
        assertEquals(1, CompareMain.exitCode(unmapped));

        // Parity run with loaded mappings succeeds.
        List<Verdict> verdicts = CompareMain.run(dir.resolve("scenarios.txt"), forge, actual, dir.resolve("rules.json"), loaded);
        assertEquals(0, CompareMain.exitCode(verdicts));
    }
}
