package io.github.lijiahua1024.rotcennoc.verifier.harness;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.NativeImage;
import io.github.lijiahua1024.rotcennoc.verifier.TraceWriter;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Set;

/**
 * Active recording context for one client-side verifier scenario.
 *
 * <p>Uses explicit logical step ticks so asynchronous resource reloads and local network round-trips
 * cannot cause wall-clock tick jitter across repeated runs.
 */
public final class ClientScenarioContext implements AutoCloseable, TraceLogAppender.LogTraceSink {
    private final Minecraft mc;
    private final Path outDir;
    private final TraceWriter writer;
    private long logicalTick = 0L;
    private boolean finished = false;

    private ClientScenarioContext(Minecraft mc, Path outDir, TraceWriter writer) {
        this.mc = mc;
        this.outDir = outDir;
        this.writer = writer;
    }

    public static ClientScenarioContext openTrace(Minecraft mc, Path outDir, String scenario, long seed, String side)
            throws IOException {
        Path file = outDir.resolve(scenario + ".jsonl");
        return new ClientScenarioContext(mc, outDir, new TraceWriter(file, scenario, seed, side));
    }

    public synchronized void advanceTick() {
        this.logicalTick++;
    }

    public synchronized long logicalTick() {
        return this.logicalTick;
    }

    public String currentChannel() {
        if (mc.isSameThread()) {
            return "client";
        }
        String name = Thread.currentThread().getName();
        if (name.contains("Netty") || name.contains("Server")) {
            return "network";
        }
        if (name.contains("Sound")) {
            return "sound";
        }
        return "async";
    }

    public synchronized void record(String channel, String kind, String name, JsonObject data) {
        if (finished) {
            return;
        }
        writer.record(channel, logicalTick, kind, name, data);
    }

    public void recordEvent(String name, JsonObject data) {
        record(currentChannel(), "event", name, data);
    }

    public void recordReturn(String name, JsonObject data) {
        record(currentChannel(), "return", name, data);
    }

    public void recordScreen(String name, JsonObject data) {
        record(currentChannel(), "screen", name, data);
    }

    public void recordKeybind(String name, JsonObject data) {
        record(currentChannel(), "keybind", name, data);
    }

    public void recordModel(String name, JsonObject data) {
        record(currentChannel(), "model", name, data);
    }

    public void recordRenderHook(String name, JsonObject data) {
        record(currentChannel(), "render_hook", name, data);
    }

    public void recordPacket(String name, JsonObject data) {
        record(currentChannel(), "packet", name, data);
    }

    public void recordSound(String name, JsonObject data) {
        record(currentChannel(), "sound", name, data);
    }

    @Override
    public void recordLog(String levelName, JsonObject data) {
        record(currentChannel(), "log", levelName, data);
    }

    /**
     * Captures the given offscreen {@link RenderTarget}, writes it as a PNG under {@code <outDir>/screenshots/},
     * and records exact RGBA digest and summary metrics into the trace as {@code kind="screenshot"}.
     */
    public void recordScreenshot(String name, RenderTarget target, String pngBaseName) throws Exception {
        Path shotsDir = outDir.resolve("screenshots");
        Files.createDirectories(shotsDir);
        String relPath = "screenshots/" + pngBaseName + ".png";
        Path pngFile = outDir.resolve(relPath);

        try (NativeImage img = Screenshot.takeScreenshot(target)) {
            img.writeToFile(pngFile);
            JsonObject data = summarizeImage(img, relPath);
            record("client", "screenshot", name, data);
        }
    }

    public static JsonObject summarizeImage(NativeImage img, String relPath) throws Exception {
        int w = img.getWidth();
        int h = img.getHeight();
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        Set<Integer> distinct = new HashSet<>();
        byte[] rowBuf = new byte[w * 4];
        long rSum = 0;
        long gSum = 0;
        long bSum = 0;
        long aSum = 0;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int abgr = img.getPixelRGBA(x, y);
                int r = abgr & 0xFF;
                int g = (abgr >>> 8) & 0xFF;
                int b = (abgr >>> 16) & 0xFF;
                int a = (abgr >>> 24) & 0xFF;
                rSum += r;
                gSum += g;
                bSum += b;
                aSum += a;
                if (distinct.size() < 1024) {
                    distinct.add(abgr);
                }
                int off = x * 4;
                rowBuf[off] = (byte) r;
                rowBuf[off + 1] = (byte) g;
                rowBuf[off + 2] = (byte) b;
                rowBuf[off + 3] = (byte) a;
            }
            md.update(rowBuf);
        }

        JsonObject out = new JsonObject();
        out.addProperty("file", relPath);
        out.addProperty("width", w);
        out.addProperty("height", h);
        out.addProperty("sha256", HexFormat.of().formatHex(md.digest()));
        out.addProperty("distinctColors", distinct.size());
        out.addProperty("rSum", rSum);
        out.addProperty("gSum", gSum);
        out.addProperty("bSum", bSum);
        out.addProperty("aSum", aSum);

        JsonArray samples = new JsonArray();
        int[][] pts = {
                {0, 0},
                {w / 4, h / 4},
                {w / 2, h / 2},
                {3 * w / 4, 3 * h / 4},
                {w / 2, h / 6},
                {w / 2, 5 * h / 6},
                {w / 8, h / 2},
                {7 * w / 8, h / 2}
        };
        for (int[] pt : pts) {
            int px = Math.min(w - 1, Math.max(0, pt[0]));
            int py = Math.min(h - 1, Math.max(0, pt[1]));
            int abgr = img.getPixelRGBA(px, py);
            samples.add(String.format("(%d,%d)=#%02X%02X%02X%02X",
                    px, py, abgr & 0xFF, (abgr >>> 8) & 0xFF, (abgr >>> 16) & 0xFF, (abgr >>> 24) & 0xFF));
        }
        out.add("samplePixels", samples);
        return out;
    }

    public synchronized boolean isFinished() {
        return finished;
    }

    public synchronized void complete() throws IOException {
        if (!finished) {
            finished = true;
            writer.complete();
        }
    }

    public synchronized void crash(Throwable t) throws IOException {
        if (!finished) {
            finished = true;
            writer.crash(t);
        }
    }

    @Override
    public synchronized void close() throws IOException {
        finished = true;
        writer.close();
    }
}
