package io.github.lijiahua1024.rotcennoc.testmods.b1;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

public final class FabricB1ReproClientMod implements ClientModInitializer {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis-b1-repro");
    private static final String OUT_PATH = System.getProperty("artynis.b1.out", "");
    private static final boolean PURE_FABRIC_EXIT = Boolean.getBoolean("artynis.b1.pureFabricExit");

    private static final AtomicBoolean EXECUTED = new AtomicBoolean(false);
    private static final AtomicBoolean WRITTEN = new AtomicBoolean(false);

    private static volatile int readyTicks = 0;
    private static volatile int bakedQuadsChecked = 0;
    private static volatile int bakedQuadsInitialized = 0;
    private static volatile int bakedQuadsExactSingleHit = 0;
    private static volatile boolean npeOnBakedQuad = false;
    private static volatile String npeMessage = "";
    private static volatile int fiveArgReturnHits = -1;
    private static volatile int fiveArgTailHits = -1;
    private static volatile String fiveArgTailTag = "";
    private static volatile String error = "";

    @Override
    public void onInitializeClient() {
        if (OUT_PATH.isBlank()) {
            return;
        }
        Runtime.getRuntime().addShutdownHook(new Thread(FabricB1ReproClientMod::writeReportOnce, "artynis-b1-report"));
        ClientTickEvents.END_CLIENT_TICK.register(this::onEndClientTick);
    }

    private void onEndClientTick(Minecraft mc) {
        if (EXECUTED.get()) {
            return;
        }
        boolean ready = PURE_FABRIC_EXIT
                ? (mc.getOverlay() == null && mc.screen instanceof TitleScreen)
                : (mc.level != null && mc.player != null);
        if (!ready) {
            return;
        }
        readyTicks++;
        if (readyTicks < 4) {
            return;
        }
        if (!EXECUTED.compareAndSet(false, true)) {
            return;
        }
        try {
            BlockState stone = Blocks.STONE.defaultBlockState();
            BakedModel model = mc.getBlockRenderer().getBlockModel(stone);
            List<BakedQuad> quads = new ArrayList<>();
            for (Direction dir : Direction.values()) {
                quads.addAll(model.getQuads(stone, dir, RandomSource.create(42L)));
            }
            quads.addAll(model.getQuads(stone, null, RandomSource.create(42L)));
            bakedQuadsChecked = quads.size();

            for (BakedQuad quad : quads) {
                B1QuadAccess acc = (B1QuadAccess) quad;
                try {
                    String rTag = acc.artynisB1$getReturnTag().toString();
                    String tTag = acc.artynisB1$getTailParamTag().toString();
                    if ("RETURN_INITIALIZED".equals(rTag) && !tTag.isEmpty()) {
                        bakedQuadsInitialized++;
                    }
                    if (acc.artynisB1$getReturnHits() == 1 && acc.artynisB1$getTailParamHits() == 1) {
                        bakedQuadsExactSingleHit++;
                    }
                } catch (NullPointerException npe) {
                    npeOnBakedQuad = true;
                    if (npeMessage.isEmpty()) {
                        npeMessage = npe.toString();
                    }
                }
            }

            TextureAtlasSprite sprite = model.getParticleIcon();
            BakedQuad fiveArgQuad = new BakedQuad(new int[32], -1, Direction.UP, sprite, true);
            B1QuadAccess fiveAcc = (B1QuadAccess) fiveArgQuad;
            fiveArgReturnHits = fiveAcc.artynisB1$getReturnHits();
            fiveArgTailHits = fiveAcc.artynisB1$getTailParamHits();
            fiveArgTailTag = String.valueOf(fiveAcc.artynisB1$getTailParamTag());

            LOGGER.info(
                    "[B1-REPRO] checked={} initialized={} singleHit={} npe={} fiveArgHits={}/{} tag={}",
                    bakedQuadsChecked, bakedQuadsInitialized, bakedQuadsExactSingleHit,
                    npeOnBakedQuad, fiveArgReturnHits, fiveArgTailHits, fiveArgTailTag
            );
        } catch (Throwable t) {
            error = t.getClass().getName() + ": " + t.getMessage();
            LOGGER.error("[B1-REPRO] Unexpected error", t);
        } finally {
            writeReportOnce();
            if (PURE_FABRIC_EXIT) {
                mc.execute(mc::stop);
            }
        }
    }

    private static void writeReportOnce() {
        if (OUT_PATH.isBlank() || !WRITTEN.compareAndSet(false, true)) {
            return;
        }
        boolean passed = error.isEmpty()
                && !npeOnBakedQuad
                && bakedQuadsChecked >= 6
                && bakedQuadsInitialized == bakedQuadsChecked
                && bakedQuadsExactSingleHit == bakedQuadsChecked
                && fiveArgReturnHits == 1
                && fiveArgTailHits == 1
                && "up".equals(fiveArgTailTag);

        JsonObject obj = new JsonObject();
        obj.addProperty("passed", passed);
        obj.addProperty("executed", EXECUTED.get());
        obj.addProperty("baked_quads_checked", bakedQuadsChecked);
        obj.addProperty("baked_quads_initialized", bakedQuadsInitialized);
        obj.addProperty("baked_quads_exact_single_hit", bakedQuadsExactSingleHit);
        obj.addProperty("npe_on_baked_quad", npeOnBakedQuad);
        obj.addProperty("npe_message", npeMessage);
        obj.addProperty("five_arg_return_hits", fiveArgReturnHits);
        obj.addProperty("five_arg_tail_hits", fiveArgTailHits);
        obj.addProperty("five_arg_tail_tag", fiveArgTailTag);
        obj.addProperty("error", error);

        try {
            Path p = Path.of(OUT_PATH);
            if (p.getParent() != null) {
                Files.createDirectories(p.getParent());
            }
            Files.writeString(p, new GsonBuilder().setPrettyPrinting().create().toJson(obj) + "\n", StandardCharsets.UTF_8);
        } catch (IOException e) {
            LOGGER.error("[B1-REPRO] Failed to write report", e);
        }
    }
}
