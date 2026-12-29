package io.github.lijiahua1024.rotcennoc.testmods.crop;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.FarmBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Fabric-side test mod for the Task 23 crop conflict group.
 * Its mixin mimics balm's FabricCropBlockMixin handlers on CropBlock.getGrowthSpeed.
 */
public final class FabricCropTestMod implements ModInitializer {
    public static final String MOD_ID = "artynis_fabric_crop";
    private static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    @Override
    public void onInitialize() {
        String outProp = System.getProperty("artynis.t23.out");
        if (outProp == null || outProp.isBlank()) {
            return;
        }
        ServerLifecycleEvents.SERVER_STARTED.register(this::onServerStarted);
    }

    private void onServerStarted(MinecraftServer server) {
        String outProp = System.getProperty("artynis.t23.out");
        JsonObject root = new JsonObject();
        try {
            BlockPos pos = new BlockPos(0, 1, 0);
            BlockPos below = pos.below();
            CropProbeState.ProbeBlock sustainFertile = new CropProbeState.ProbeBlock(true, true);
            CropProbeState.ProbeBlock sustainOnly = new CropProbeState.ProbeBlock(true, false);
            CropProbeState.ProbeBlock fertileOnly = new CropProbeState.ProbeBlock(false, true);

            CropProbeState.reset();
            float probeTt = growth(pos, below, sustainFertile.defaultBlockState(), sustainFertile.defaultBlockState());
            root.addProperty("probe_sustain_fertile", Float.toString(probeTt));
            float probeTf = growth(pos, below, sustainOnly.defaultBlockState(), sustainOnly.defaultBlockState());
            root.addProperty("probe_sustain_only", Float.toString(probeTf));
            float probeFt = growth(pos, below, fertileOnly.defaultBlockState(), fertileOnly.defaultBlockState());
            root.addProperty("probe_fertile_only", Float.toString(probeFt));
            BlockState dry = Blocks.FARMLAND.defaultBlockState().setValue(FarmBlock.MOISTURE, 0);
            BlockState wet = Blocks.FARMLAND.defaultBlockState().setValue(FarmBlock.MOISTURE, 7);
            float farmland0 = growth(pos, below, dry, dry);
            root.addProperty("farmland_dry", Float.toString(farmland0));
            float farmland7 = growth(pos, below, wet, wet);
            root.addProperty("farmland_wet", Float.toString(farmland7));
            BlockState stone = Blocks.STONE.defaultBlockState();
            float stoneSpeed = growth(pos, below, stone, stone);
            root.addProperty("stone", Float.toString(stoneSpeed));
            root.addProperty("capture_calls", CropProbeState.captureCalls);
            root.addProperty("modify_calls", CropProbeState.modifyCalls);
            boolean ok = probeTt > 1.5F && probeTf > 1.0F && Math.abs(probeFt - 1.0F) < 1.0e-4F
                    && farmland0 > 1.0F && farmland7 > farmland0
                    && CropProbeState.captureCalls > 0 && CropProbeState.modifyCalls > 0;
            root.addProperty("ok", ok);
            write(outProp, root);
            LOGGER.info("[CROP-FABRIC] Wrote report -> {}", outProp);
        } catch (Throwable t) {
            LOGGER.error("[CROP-FABRIC] Failed executing Fabric crop test", t);
            writeError(outProp, t);
        } finally {
            if ("true".equalsIgnoreCase(System.getProperty("artynis.t23.halt", "true"))) {
                server.halt(false);
            }
        }
    }

    private static float growth(BlockPos pos, BlockPos below, BlockState center, BlockState surround) {
        return CropAccess.growth(Blocks.WHEAT, new FakeGetter(below, center, surround), pos);
    }

    private static final class CropAccess extends CropBlock {
        private CropAccess(BlockBehaviour.Properties properties) {
            super(properties);
        }

        static float growth(Block block, BlockGetter getter, BlockPos pos) {
            return getGrowthSpeed(block, getter, pos);
        }
    }

    private static final class FakeGetter implements BlockGetter {
        private final BlockPos below;
        private final BlockState center;
        private final BlockState surround;

        private FakeGetter(BlockPos below, BlockState center, BlockState surround) {
            this.below = below;
            this.center = center;
            this.surround = surround;
        }

        @Override
        public BlockEntity getBlockEntity(BlockPos pos) {
            return null;
        }

        @Override
        public BlockState getBlockState(BlockPos pos) {
            if (pos.getY() == below.getY()) {
                return pos.equals(below) ? center : surround;
            }
            return Blocks.AIR.defaultBlockState();
        }

        @Override
        public FluidState getFluidState(BlockPos pos) {
            return Fluids.EMPTY.defaultFluidState();
        }

        @Override
        public int getHeight() {
            return 384;
        }

        @Override
        public int getMinBuildHeight() {
            return -64;
        }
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
            // Best-effort error file write before halt.
        }
    }
}
