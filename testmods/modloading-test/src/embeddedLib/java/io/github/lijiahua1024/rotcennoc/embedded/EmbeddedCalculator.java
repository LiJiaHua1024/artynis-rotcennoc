package io.github.lijiahua1024.rotcennoc.embedded;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

public final class EmbeddedCalculator {
    private EmbeddedCalculator() {}

    public static int compute(int a, int b) {
        return a * 31 + b;
    }

    public static String readBundledMarker() {
        try (InputStream is = EmbeddedCalculator.class.getResourceAsStream("/embedded/marker.txt")) {
            if (is == null) {
                return "<missing>";
            }
            return new String(is.readAllBytes(), StandardCharsets.UTF_8).trim();
        } catch (IOException e) {
            throw new RuntimeException("Failed to read /embedded/marker.txt", e);
        }
    }
}
