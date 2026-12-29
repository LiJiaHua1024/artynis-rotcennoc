package io.github.lijiahua1024.rotcennoc.testmods.reach.client;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Client-side probe for the BlockColors/ItemColors conflict group. Runs at the title
 * screen because both color registries are constructed during Minecraft startup.
 * Asserts the probe colors registered through fabric-api-style shadow injections are
 * visible through the public getColor paths.
 */
public final class FabricColorsClientTest implements ClientModInitializer {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis_fabric_colors_client");
    private static final int EXPECTED_BLOCK_TINT0 = 0x334450;
    private static final int EXPECTED_BLOCK_TINT2 = 0x334452;
    private static final int EXPECTED_ITEM_TINT0 = 0x778890;
    private static final int EXPECTED_ITEM_TINT2 = 0x778892;

    private int titleTicks;
    private boolean finished;

    @Override
    public void onInitializeClient() {
        String outProp = System.getProperty("artynis.reach.out");
        if (outProp == null || outProp.isBlank() || !parseGroups().contains("ccolors")) {
            return;
        }
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            if (!finished) {
                tickSafely(mc, outProp);
            }
        });
    }

    private void tickSafely(Minecraft mc, String outProp) {
        try {
            tick(mc, outProp);
        } catch (Throwable t) {
            LOGGER.error("[COLORS-FABRIC-CLIENT] failed", t);
            writeReport(outProp, errorReport(t));
            finished = true;
            mc.stop();
        }
    }

    private void tick(Minecraft mc, String outProp) {
        if (!(mc.screen instanceof TitleScreen)) {
            return;
        }
        titleTicks++;
        if (titleTicks < 5) {
            return;
        }

        int blockTint0 = mc.getBlockColors().getColor(Blocks.BEDROCK.defaultBlockState(), null, null, 0);
        int blockTint2 = mc.getBlockColors().getColor(Blocks.BEDROCK.defaultBlockState(), null, null, 2);
        int blockControl = mc.getBlockColors().getColor(Blocks.STONE.defaultBlockState(), null, null, 0);
        net.minecraft.client.color.item.ItemColors itemColors =
                io.github.lijiahua1024.rotcennoc.testmods.reach.mixin.client.ItemColorsProbeMixin.artynis$lastCreated;
        if (itemColors == null) {
            JsonObject early = new JsonObject();
            early.addProperty("error", "ItemColors instance never captured");
            early.addProperty("ok", false);
            writeReport(outProp, early);
            finished = true;
            ProbeCoordinator.titleProbeFinished(mc, "ccolors");
            return;
        }
        ItemStack bedrockStack = new ItemStack(Items.BEDROCK);
        int itemTint0 = itemColors.getColor(bedrockStack, 0);
        int itemTint2 = itemColors.getColor(bedrockStack, 2);
        int itemControl = itemColors.getColor(new ItemStack(Items.STONE), 0);

        JsonObject group = new JsonObject();
        group.addProperty("blockTint0", blockTint0);
        group.addProperty("blockTint2", blockTint2);
        group.addProperty("blockControl", blockControl);
        group.addProperty("itemTint0", itemTint0);
        group.addProperty("itemTint2", itemTint2);
        group.addProperty("itemControl", itemControl);
        boolean ok = blockTint0 == EXPECTED_BLOCK_TINT0
                && blockTint2 == EXPECTED_BLOCK_TINT2
                && itemTint0 == EXPECTED_ITEM_TINT0
                && itemTint2 == EXPECTED_ITEM_TINT2
                && blockControl == -1
                && itemControl == -1;
        group.addProperty("ok", ok);
        writeReport(outProp, group);
        LOGGER.info("[COLORS-FABRIC-CLIENT] probe done ok={}", ok);
        finished = true;
        ProbeCoordinator.titleProbeFinished(mc, "ccolors");
    }

    private static JsonObject errorReport(Throwable t) {
        JsonObject group = new JsonObject();
        group.addProperty("error", t.getClass().getName() + ": " + t.getMessage());
        group.addProperty("ok", false);
        return group;
    }

    private static void writeReport(String outProp, JsonObject group) {
        try {
            Path outPath = Path.of(outProp);
            if (outPath.getParent() != null) {
                Files.createDirectories(outPath.getParent());
            }
            JsonObject root = new JsonObject();
            if (Files.isRegularFile(outPath)) {
                try {
                    JsonObject existing = JsonParser.parseString(
                            Files.readString(outPath, StandardCharsets.UTF_8)).getAsJsonObject();
                    for (String key : existing.keySet()) {
                        root.add(key, existing.get(key));
                    }
                } catch (Throwable ignored) {
                    // unreadable partial report: overwrite below
                }
            }
            root.add("ccolors", group);
            Files.writeString(outPath,
                    new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(root),
                    StandardCharsets.UTF_8);
        } catch (Throwable t) {
            throw new RuntimeException("failed to write colors client report", t);
        }
    }

    private static Set<String> parseGroups() {
        String csv = System.getProperty("artynis.reach.groups", "all");
        Set<String> groups = new LinkedHashSet<>(Arrays.asList(csv.split(",")));
        return groups.contains("all") ? Set.of("all", "rserver", "rclient", "ccolors") : groups;
    }
}
