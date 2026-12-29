package io.github.lijiahua1024.rotcennoc.kernel.bridge;

import java.util.function.IntSupplier;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * Experimental Task 14 helper for two-way Window.<init> bridging: adapts Forge mod @Redirect
 * handlers targeting ImmediateWindowHandler.setupMinecraftWindow(IntSupplier, IntSupplier,
 * Supplier, LongSupplier) to vanilla GLFW.glfwCreateWindow(int, int, CharSequence, long, long)
 * so Fabric (Sodium/Iris) and Forge (Embeddium) window mixins can coexist on vanilla Window.<init>.
 */
public final class ArtynisWindowBridge {
    private ArtynisWindowBridge() {}

    public static IntSupplier intSup(int v) {
        return () -> v;
    }

    public static Supplier<String> strSup(CharSequence cs) {
        String s = cs != null ? cs.toString() : "";
        return () -> s;
    }

    public static LongSupplier longSup(long v) {
        return () -> v;
    }
}
