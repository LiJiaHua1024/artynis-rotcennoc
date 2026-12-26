package io.github.lijiahua1024.rotcennoc.verifier;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Relaxes the comparison of one field that differs between two runs of the same Forge.
 *
 * <p>A rule always names one kind, one entry name and one field. It cannot drop whole entries, and the field must
 * still be present with the same JSON type on both sides.
 *
 * @param mode   {@code ALIAS} for random identities such as UUIDs: values are numbered by first appearance, so "the
 *               same entity again" is still checked. {@code IGNORE} for values with no such structure.
 * @param domain aliases with the same domain share one numbering; required for {@code ALIAS}
 * @param path   field names separated by '/', where '*' matches one array index or one field name
 */
public record Rule(String kind, String name, String path, Mode mode, String domain, String reason) {
    public enum Mode {
        ALIAS, IGNORE
    }

    public Rule {
        requireExact("kind", kind);
        requireExact("name", name);
        requireText("path", path);
        requireText("reason", reason);
        if (mode == null) {
            throw new IllegalArgumentException("Rule needs a mode: " + kind + ":" + name + " " + path);
        }
        if (mode == Mode.ALIAS) {
            requireText("domain", domain);
        }
        if (path.replace("*", "").replace("/", "").isEmpty()) {
            throw new IllegalArgumentException("Rule path must name a field: " + path);
        }
    }

    boolean matches(Trace.Entry entry, List<String> fieldPath) {
        if (!kind.equals(entry.kind()) || !name.equals(entry.name())) {
            return false;
        }
        String[] parts = path.split("/", -1);
        if (parts.length != fieldPath.size()) {
            return false;
        }
        for (int i = 0; i < parts.length; i++) {
            if (!parts[i].equals("*") && !parts[i].equals(fieldPath.get(i))) {
                return false;
            }
        }
        return true;
    }

    public static List<Rule> load(Path file) throws IOException {
        try {
            Rule[] rules = new Gson().fromJson(Files.readString(file, StandardCharsets.UTF_8), Rule[].class);
            if (rules == null) {
                throw new IllegalArgumentException("Rule file is empty: " + file);
            }
            return List.of(rules);
        } catch (JsonParseException e) {
            throw new IllegalArgumentException("Cannot read rules from " + file, e);
        }
    }

    private static void requireText(String field, String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Rule needs a " + field);
        }
    }

    private static void requireExact(String field, String value) {
        requireText(field, value);
        if (value.contains("*")) {
            throw new IllegalArgumentException("Rule " + field + " cannot use a wildcard: " + value);
        }
    }
}
