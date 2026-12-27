package io.github.lijiahua1024.rotcennoc.verifier;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Pixel-level RGBA comparator for {@code kind="screenshot"} entries produced by client scenarios.
 *
 * <p>Used alongside {@link TraceComparator} to measure exact pixel error between two real Forge runs
 * (to establish empirical tolerance) and to report quantitative pixel differences on visual checks.
 */
public final class ScreenshotComparator {
    private ScreenshotComparator() {
    }

    public record ImageDiff(
            String scenario,
            String name,
            String relativeFile,
            int width,
            int height,
            long totalPixels,
            long differingPixels,
            double pixelDiffRatio,
            int maxChannelDiff,
            double meanAbsChannelError,
            boolean exactMatch,
            String error
    ) {
    }

    public record DirectoryDiffReport(
            int totalScreenshots,
            int exactMatches,
            int maxChannelDiff,
            double maxPixelDiffRatio,
            double maxMeanAbsChannelError,
            boolean allExact,
            List<ImageDiff> diffs
    ) {
    }

    public static ImageDiff compareImages(String scenario, String name, String relativeFile,
                                          Path forgePng, Path actualPng) throws IOException {
        if (!Files.exists(forgePng)) {
            return new ImageDiff(scenario, name, relativeFile, 0, 0, 0, 0, 1.0, 255, 255.0, false,
                    "Missing forge screenshot: " + forgePng);
        }
        if (!Files.exists(actualPng)) {
            return new ImageDiff(scenario, name, relativeFile, 0, 0, 0, 0, 1.0, 255, 255.0, false,
                    "Missing actual screenshot: " + actualPng);
        }
        BufferedImage imgA = ImageIO.read(forgePng.toFile());
        BufferedImage imgB = ImageIO.read(actualPng.toFile());
        if (imgA == null) {
            return new ImageDiff(scenario, name, relativeFile, 0, 0, 0, 0, 1.0, 255, 255.0, false,
                    "Unreadable forge screenshot: " + forgePng);
        }
        if (imgB == null) {
            return new ImageDiff(scenario, name, relativeFile, 0, 0, 0, 0, 1.0, 255, 255.0, false,
                    "Unreadable actual screenshot: " + actualPng);
        }
        int w = imgA.getWidth();
        int h = imgA.getHeight();
        if (w != imgB.getWidth() || h != imgB.getHeight()) {
            return new ImageDiff(scenario, name, relativeFile, w, h, (long) w * h, (long) w * h, 1.0, 255, 255.0, false,
                    "Dimension mismatch: forge=" + w + "x" + h + " actual=" + imgB.getWidth() + "x" + imgB.getHeight());
        }

        long totalPixels = (long) w * h;
        long differing = 0;
        int maxCh = 0;
        long sumAbsCh = 0;

        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int p1 = imgA.getRGB(x, y);
                int p2 = imgB.getRGB(x, y);
                if (p1 == p2) {
                    continue;
                }
                int da = Math.abs(((p1 >>> 24) & 0xFF) - ((p2 >>> 24) & 0xFF));
                int dr = Math.abs(((p1 >>> 16) & 0xFF) - ((p2 >>> 16) & 0xFF));
                int dg = Math.abs(((p1 >>> 8) & 0xFF) - ((p2 >>> 8) & 0xFF));
                int db = Math.abs((p1 & 0xFF) - (p2 & 0xFF));
                int pMax = Math.max(Math.max(da, dr), Math.max(dg, db));
                if (pMax > 0) {
                    differing++;
                    if (pMax > maxCh) {
                        maxCh = pMax;
                    }
                    sumAbsCh += da + dr + dg + db;
                }
            }
        }

        double ratio = totalPixels > 0 ? (double) differing / totalPixels : 0.0;
        double meanErr = totalPixels > 0 ? (double) sumAbsCh / (totalPixels * 4.0) : 0.0;
        return new ImageDiff(scenario, name, relativeFile, w, h, totalPixels, differing, ratio, maxCh, meanErr,
                differing == 0, "");
    }

    /**
     * Scans all {@code kind="screenshot"} trace entries across {@code scenarios} in {@code forgeDir} and
     * {@code actualDir} and measures exact pixel error for every screenshot pair.
     */
    public static DirectoryDiffReport compareTraceDirectories(List<String> scenarios, Path forgeDir, Path actualDir)
            throws IOException {
        List<ImageDiff> diffs = new ArrayList<>();
        int exact = 0;
        int maxCh = 0;
        double maxRatio = 0.0;
        double maxMean = 0.0;

        for (String scenario : scenarios) {
            Path forgeTraceFile = forgeDir.resolve(scenario + ".jsonl");
            Path actualTraceFile = actualDir.resolve(scenario + ".jsonl");
            if (!Files.exists(forgeTraceFile)) {
                continue;
            }
            Map<String, String> forgeShots = readScreenshotRefs(forgeTraceFile);
            Map<String, String> actualShots = Files.exists(actualTraceFile) ? readScreenshotRefs(actualTraceFile) : Map.of();

            for (Map.Entry<String, String> e : forgeShots.entrySet()) {
                String shotName = e.getKey();
                String forgeRel = e.getValue();
                String actualRel = actualShots.get(shotName);
                ImageDiff d;
                if (actualRel == null) {
                    d = new ImageDiff(scenario, shotName, forgeRel, 0, 0, 0, 0, 1.0, 255, 255.0, false,
                            "Missing screenshot trace entry '" + shotName + "' in actual trace");
                } else {
                    d = compareImages(scenario, shotName, forgeRel,
                            forgeDir.resolve(forgeRel), actualDir.resolve(actualRel));
                }
                diffs.add(d);
                if (d.exactMatch()) {
                    exact++;
                }
                if (d.maxChannelDiff() > maxCh) {
                    maxCh = d.maxChannelDiff();
                }
                if (d.pixelDiffRatio() > maxRatio) {
                    maxRatio = d.pixelDiffRatio();
                }
                if (d.meanAbsChannelError() > maxMean) {
                    maxMean = d.meanAbsChannelError();
                }
            }
            for (Map.Entry<String, String> e : actualShots.entrySet()) {
                if (!forgeShots.containsKey(e.getKey())) {
                    ImageDiff d = new ImageDiff(scenario, e.getKey(), e.getValue(), 0, 0, 0, 0, 1.0, 255, 255.0, false,
                            "Extra screenshot trace entry '" + e.getKey() + "' not present in Forge trace");
                    diffs.add(d);
                    maxCh = 255;
                    maxRatio = 1.0;
                    maxMean = 255.0;
                }
            }
        }

        boolean allExact = exact == diffs.size();
        return new DirectoryDiffReport(diffs.size(), exact, maxCh, maxRatio, maxMean, allExact, diffs);
    }

    private static Map<String, String> readScreenshotRefs(Path traceFile) throws IOException {
        Map<String, String> refs = new LinkedHashMap<>();
        Trace trace;
        try {
            trace = TraceReader.read(traceFile);
        } catch (TraceFormatException e) {
            return refs;
        }
        for (Trace.Entry entry : trace.entries()) {
            if (!"screenshot".equals(entry.kind())) {
                continue;
            }
            JsonObject data = entry.data();
            if (data != null && data.has("file")) {
                JsonElement f = data.get("file");
                if (f.isJsonPrimitive() && f.getAsJsonPrimitive().isString()) {
                    refs.put(entry.name(), f.getAsString());
                }
            }
        }
        return refs;
    }
}
