package io.github.lijiahua1024.rotcennoc.testmods.d32;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Pure Fabric client entrypoint verifying D32 block model loading:
 * - Fabric mod block model carrying Forge-only "loader" must load with parent cube_all (6 quads, not missing)
 * - Vanilla resource pack override carrying "loader": "forge:empty" must be parsed by Forge on Engine (0 quads)
 * - Forge mod block carrying "loader": "forge:empty" must be parsed by Forge on Engine (0 quads)
 */
public final class FabricD32ReproClientMod implements ClientModInitializer {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis-d32-repro-client");
    private static final String CLIENT_OUT = System.getProperty("artynis.d32.client.out", "");
    private static final AtomicBoolean REPORT_WRITTEN = new AtomicBoolean(false);

    @Override
    public void onInitializeClient() {
        if (CLIENT_OUT.isBlank()) {
            return;
        }
        ClientTickEvents.END_CLIENT_TICK.register(this::onEndClientTick);
    }

    private void onEndClientTick(Minecraft client) {
        if (REPORT_WRITTEN.get()) {
            return;
        }
        if (client.getOverlay() != null || !(client.screen instanceof TitleScreen)) {
            return;
        }
        if (!REPORT_WRITTEN.compareAndSet(false, true)) {
            return;
        }
        try {
            BakedModel missing = client.getModelManager().getMissingModel();

            ModelStats fabricModel = inspectBlockModel(client, FabricD32ReproMod.D32_BLOCK, missing);
            ModelStats rpOverrideModel = inspectBlockModel(client, FabricD32ReproMod.D32_RP_OVERRIDE_BLOCK, missing);

            ResourceLocation forgeBlockId = new ResourceLocation("artynis_d32_forge_control", "forge_empty_block");
            Block forgeBlock = BuiltInRegistries.BLOCK.get(forgeBlockId);
            boolean forgeBlockPresent = (forgeBlock != Blocks.AIR && BuiltInRegistries.BLOCK.containsKey(forgeBlockId));
            ModelStats forgeModel = forgeBlockPresent
                    ? inspectBlockModel(client, forgeBlock, missing)
                    : new ModelStats(true, -1, "");

            boolean fabricModelOk = !fabricModel.isMissing
                    && fabricModel.quadCount == 6
                    && "minecraft:block/stone".equals(fabricModel.particleSprite);

            String json = "{\n"
                    + "  \"fabric_model_ok\": " + fabricModelOk + ",\n"
                    + "  \"fabric_block_missing\": " + fabricModel.isMissing + ",\n"
                    + "  \"fabric_block_quad_count\": " + fabricModel.quadCount + ",\n"
                    + "  \"fabric_block_particle\": " + jsonStr(fabricModel.particleSprite) + ",\n"
                    + "  \"rp_override_missing\": " + rpOverrideModel.isMissing + ",\n"
                    + "  \"rp_override_quad_count\": " + rpOverrideModel.quadCount + ",\n"
                    + "  \"rp_override_particle\": " + jsonStr(rpOverrideModel.particleSprite) + ",\n"
                    + "  \"forge_block_present\": " + forgeBlockPresent + ",\n"
                    + "  \"forge_block_missing\": " + forgeModel.isMissing + ",\n"
                    + "  \"forge_block_quad_count\": " + forgeModel.quadCount + ",\n"
                    + "  \"forge_block_particle\": " + jsonStr(forgeModel.particleSprite) + "\n"
                    + "}\n";

            Path outPath = Path.of(CLIENT_OUT);
            if (outPath.getParent() != null) {
                Files.createDirectories(outPath.getParent());
            }
            Files.writeString(outPath, json, StandardCharsets.UTF_8);
            LOGGER.info("[D32-REPRO-CLIENT] Wrote client report (fabric_model_ok={}, fabricQuads={}, rpQuads={}, forgeQuads={}) to {}",
                    fabricModelOk, fabricModel.quadCount, rpOverrideModel.quadCount, forgeModel.quadCount, outPath);
        } catch (IOException e) {
            LOGGER.error("[D32-REPRO-CLIENT] Failed writing client report", e);
        } finally {
            client.stop();
        }
    }

    private record ModelStats(boolean isMissing, int quadCount, String particleSprite) {}

    private static ModelStats inspectBlockModel(Minecraft client, Block block, BakedModel missing) {
        BlockState state = block.defaultBlockState();
        BakedModel model = client.getBlockRenderer().getBlockModel(state);
        int quads = 0;
        if (model != null) {
            RandomSource rand = RandomSource.create(42L);
            List<BakedQuad> unculled = model.getQuads(state, null, rand);
            if (unculled != null) {
                quads += unculled.size();
            }
            for (Direction dir : Direction.values()) {
                List<BakedQuad> faceQuads = model.getQuads(state, dir, rand);
                if (faceQuads != null) {
                    quads += faceQuads.size();
                }
            }
        }
        String particle = "";
        if (model != null && model.getParticleIcon() != null && model.getParticleIcon().contents() != null) {
            particle = String.valueOf(model.getParticleIcon().contents().name());
        }
        boolean isMissing = (model == null || model == missing || (quads > 0 && "minecraft:missingno".equals(particle)));
        return new ModelStats(isMissing, quads, particle);
    }

    private static String jsonStr(String s) {
        if (s == null) return "null";
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }
}
