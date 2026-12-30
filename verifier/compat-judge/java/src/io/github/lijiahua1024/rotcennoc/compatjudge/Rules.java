package io.github.lijiahua1024.rotcennoc.compatjudge;

import com.google.gson.Gson;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** verifier/compat-judge/rules.json. */
final class Rules {
    List<String> allowedOwnerPrefixes = new ArrayList<>();
    List<String> generatedAllowedOwnerPrefixes = new ArrayList<>();
    List<String> bannedOwners = new ArrayList<>();
    List<String> clientOnlyPrefixes = new ArrayList<>();
    List<String> sensitiveMojOwners = new ArrayList<>();
    List<String> sensitiveMojMembers = new ArrayList<>();
    List<String> allowedSystemMembers = new ArrayList<>();
    List<String> bannedMembers = new ArrayList<>();
    List<String> bannedStringPackages = new ArrayList<>();
    List<String> bannedStrings = new ArrayList<>();
    List<String> harnessMarkers = new ArrayList<>();

    static Rules load(Path file) throws IOException {
        Rules rules = new Gson().fromJson(Files.readString(file, StandardCharsets.UTF_8), Rules.class);
        if (rules == null || rules.allowedOwnerPrefixes.isEmpty()) {
            throw new IllegalArgumentException("Empty compat rules: " + file);
        }
        return rules;
    }

    boolean bannedOwner(String owner) {
        for (String pattern : bannedOwners) {
            if (pattern.endsWith("*") ? owner.startsWith(pattern.substring(0, pattern.length() - 1))
                    : owner.equals(pattern)) {
                return true;
            }
        }
        return false;
    }

    boolean allowedOwner(String owner) {
        return allowedOwnerPrefixes.stream().anyMatch(owner::startsWith);
    }

    boolean generatedAllowedOwner(String owner) {
        List<String> prefixes = generatedAllowedOwnerPrefixes.isEmpty()
                ? allowedOwnerPrefixes
                : generatedAllowedOwnerPrefixes;
        return prefixes.stream().anyMatch(owner::startsWith);
    }

    /** Null when the string is harmless, otherwise the rule it breaks. */
    String stringRule(String value) {
        String lower = value.toLowerCase(Locale.ROOT);
        for (String marker : harnessMarkers) {
            if (lower.contains(marker.toLowerCase(Locale.ROOT))) {
                return "harness_marker:" + marker;
            }
        }
        if (bannedStrings.contains(value)) {
            return "banned_string:" + value;
        }
        for (String token : value.replace('/', '.').split("[;()<>\\[\\s,]+")) {
            String name = token.startsWith("L") && token.indexOf('.') > 0 ? token.substring(1) : token;
            for (String pkg : bannedStringPackages) {
                if (name.startsWith(pkg)) {
                    return "banned_package_string:" + pkg;
                }
            }
        }
        return null;
    }
}
