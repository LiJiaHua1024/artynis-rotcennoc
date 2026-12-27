package io.github.lijiahua1024.rotcennoc.verifier;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ScreenshotComparatorTest {

    @Test
    void identicalImagesReportZeroError(@TempDir Path dir) throws Exception {
        Path a = dir.resolve("a.png");
        Path b = dir.resolve("b.png");
        writeSolidPng(a, 16, 12, 0xFF336699);
        writeSolidPng(b, 16, 12, 0xFF336699);

        ScreenshotComparator.ImageDiff diff = ScreenshotComparator.compareImages("c06", "bg", "a.png", a, b);
        assertTrue(diff.exactMatch());
        assertEquals(0, diff.differingPixels());
        assertEquals(0, diff.maxChannelDiff());
        assertEquals(0.0, diff.meanAbsChannelError(), 1e-9);
        assertEquals(192, diff.totalPixels());
    }

    @Test
    void singlePixelChannelDiffMeasuredAccurately(@TempDir Path dir) throws Exception {
        Path a = dir.resolve("a.png");
        Path b = dir.resolve("b.png");
        BufferedImage imgA = solidImage(10, 10, 0xFF405060);
        BufferedImage imgB = solidImage(10, 10, 0xFF405060);
        // Modify 1 pixel: R +4, alpha -2
        imgB.setRGB(3, 4, 0xFD445060);
        ImageIO.write(imgA, "PNG", a.toFile());
        ImageIO.write(imgB, "PNG", b.toFile());

        ScreenshotComparator.ImageDiff diff = ScreenshotComparator.compareImages("c06", "bg", "a.png", a, b);
        assertFalse(diff.exactMatch());
        assertEquals(1, diff.differingPixels());
        assertEquals(0.01, diff.pixelDiffRatio(), 1e-9);
        assertEquals(4, diff.maxChannelDiff());
        // total channel diff = 4 + 2 = 6 across 100 * 4 = 400 channels
        assertEquals(6.0 / 400.0, diff.meanAbsChannelError(), 1e-9);
    }

    @Test
    void dimensionMismatchAndMissingFileReported(@TempDir Path dir) throws Exception {
        Path a = dir.resolve("a.png");
        Path b = dir.resolve("b.png");
        writeSolidPng(a, 10, 10, 0xFFFFFFFF);
        writeSolidPng(b, 20, 10, 0xFFFFFFFF);

        ScreenshotComparator.ImageDiff dim = ScreenshotComparator.compareImages("c06", "bg", "a.png", a, b);
        assertFalse(dim.exactMatch());
        assertTrue(dim.error().contains("Dimension mismatch"));

        ScreenshotComparator.ImageDiff miss = ScreenshotComparator.compareImages("c06", "bg", "a.png", a, dir.resolve("none.png"));
        assertFalse(miss.exactMatch());
        assertTrue(miss.error().contains("Missing actual screenshot"));
    }

    @Test
    void compareTraceDirectoriesReadsScreenshotEntries(@TempDir Path dir) throws Exception {
        Path forgeDir = dir.resolve("forge");
        Path actualDir = dir.resolve("actual");
        Files.createDirectories(forgeDir.resolve("screenshots"));
        Files.createDirectories(actualDir.resolve("screenshots"));

        writeSolidPng(forgeDir.resolve("screenshots/shot.png"), 8, 8, 0xFF102030);
        writeSolidPng(actualDir.resolve("screenshots/shot.png"), 8, 8, 0xFF102030);

        writeScreenshotTrace(forgeDir.resolve("c06_tooltip_render_color.jsonl"), "c06_tooltip_render_color",
                "bg", "screenshots/shot.png");
        writeScreenshotTrace(actualDir.resolve("c06_tooltip_render_color.jsonl"), "c06_tooltip_render_color",
                "bg", "screenshots/shot.png");

        ScreenshotComparator.DirectoryDiffReport rep = ScreenshotComparator.compareTraceDirectories(
                List.of("c06_tooltip_render_color"), forgeDir, actualDir);
        assertTrue(rep.allExact());
        assertEquals(1, rep.totalScreenshots());
        assertEquals(1, rep.exactMatches());
        assertEquals(0, rep.maxChannelDiff());
    }

    private static BufferedImage solidImage(int w, int h, int argb) {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                img.setRGB(x, y, argb);
            }
        }
        return img;
    }

    private static void writeSolidPng(Path out, int w, int h, int argb) throws Exception {
        ImageIO.write(solidImage(w, h, argb), "PNG", out.toFile());
    }

    private static void writeScreenshotTrace(Path traceFile, String scenario, String shotName, String relFile)
            throws Exception {
        try (TraceWriter w = new TraceWriter(traceFile, scenario, 20261226L, "forge-client")) {
            JsonObject data = new JsonObject();
            data.addProperty("file", relFile);
            data.addProperty("width", 8);
            data.addProperty("height", 8);
            data.addProperty("sha256", "dummy");
            w.record("client", 0L, "screenshot", shotName, data);
            w.complete();
        }
    }
}
