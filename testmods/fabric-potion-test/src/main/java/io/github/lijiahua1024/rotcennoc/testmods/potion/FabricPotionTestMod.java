package io.github.lijiahua1024.rotcennoc.testmods.potion;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmods.potion.mixin.MixAccessor;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionBrewing;
import net.minecraft.world.item.crafting.Ingredient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

public final class FabricPotionTestMod implements ModInitializer {
    public static final String MOD_ID = "artynis_fabric_potion";
    private static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);
    private static final int PROBE_TICK = 20;

    private int ticks;
    private boolean done;

    @Override
    public void onInitialize() {
        String outProp = System.getProperty("artynis.t23.out");
        if (outProp == null || outProp.isBlank()) {
            return;
        }
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (done) {
                return;
            }
            ticks++;
            if (ticks < PROBE_TICK) {
                return;
            }
            done = true;
            runProbe(server, outProp);
        });
    }

    private void runProbe(MinecraftServer server, String outProp) {
        JsonObject root = new JsonObject();
        try {
            PotionBrewing.Mix<Item> mix = new PotionBrewing.Mix<>(Items.POTION, Ingredient.of(Items.NETHER_WART), Items.SPLASH_POTION);
            MixAccessor accessor = (MixAccessor) (Object) mix;
            Object input = accessor.getInput();
            Object output = accessor.getOutput();
            Ingredient ingredient = accessor.getIngredient();
            String inputKey = input instanceof Item item ? BuiltInRegistries.ITEM.getKey(item).toString() : String.valueOf(input);
            String outputKey = output instanceof Item item ? BuiltInRegistries.ITEM.getKey(item).toString() : String.valueOf(output);
            boolean acceptsNetherWart = ingredient.test(new net.minecraft.world.item.ItemStack(Items.NETHER_WART));
            boolean acceptsStone = ingredient.test(new net.minecraft.world.item.ItemStack(Items.STONE));
            root.addProperty("input_key", inputKey);
            root.addProperty("output_key", outputKey);
            root.addProperty("accepts_nether_wart", acceptsNetherWart);
            root.addProperty("accepts_stone", acceptsStone);
            boolean ok = "minecraft:potion".equals(inputKey) && "minecraft:splash_potion".equals(outputKey)
                    && acceptsNetherWart && !acceptsStone;
            root.addProperty("ok", ok);
            write(outProp, root);
            LOGGER_INFO(outProp);
        } catch (Throwable t) {
            LOGGER.error("[POTION-FABRIC] Failed executing Fabric potion test", t);
            writeError(outProp, t);
        } finally {
            if ("true".equalsIgnoreCase(System.getProperty("artynis.t23.halt", "true"))) {
                server.halt(false);
            }
        }
    }

    private static void LOGGER_INFO(String outProp) {
        LOGGER.info("[POTION-FABRIC] Wrote report -> {}", outProp);
    }

    private static void write(String outProp, JsonObject root) throws Exception {
        Path outPath = Path.of(outProp);
        if (outPath.getParent() != null) {
            Files.createDirectories(outPath.getParent());
        }
        Files.writeString(outPath,
                new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(root),
                StandardCharsets.UTF_8);
    }

    private static void writeError(String outProp, Throwable t) {
        try {
            JsonObject err = new JsonObject();
            err.addProperty("error", t.getClass().getName() + ": " + t.getMessage());
            Path outPath = Path.of(outProp);
            if (outPath.getParent() != null) {
                Files.createDirectories(outPath.getParent());
            }
            Files.writeString(outPath, err.toString(), StandardCharsets.UTF_8);
        } catch (Throwable ignored) {
        }
    }
}
