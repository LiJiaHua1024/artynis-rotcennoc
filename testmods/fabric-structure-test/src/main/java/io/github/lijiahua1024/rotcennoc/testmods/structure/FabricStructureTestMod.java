package io.github.lijiahua1024.rotcennoc.testmods.structure;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.DoubleTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.phys.AABB;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

public final class FabricStructureTestMod implements ModInitializer {
    public static final String MOD_ID = "artynis_fabric_structure";
    private static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);
    private static final BlockPos TARGET = new BlockPos(1300, 120, 1310);
    private static final AABB BOX = new AABB(1299.0, 119.0, 1309.0, 1302.0, 123.0, 1312.0);
    private static final int PROBE_TICK = 20;

    private int ticks;
    private boolean done;

    @Override
    public void onInitialize() {
        String outProp = System.getProperty("artynis.t23.out");
        if (outProp == null || outProp.isBlank()) {
            return;
        }
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            ServerLevel level = server.overworld();
            int cx = TARGET.getX() >> 4;
            int cz = TARGET.getZ() >> 4;
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    level.setChunkForced(cx + dx, cz + dz, true);
                }
            }
            level.getChunk(cx, cz);
        });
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
        ServerLevel level = server.overworld();
        try {
            level.setBlock(TARGET, Blocks.AIR.defaultBlockState(), 2);
            clearEntities(level);
            StructureTemplate template = buildTemplate(level);
            StructurePlaceSettings settings = new StructurePlaceSettings();
            StructureProbeState.reset();
            boolean placed = template.placeInWorld(level, TARGET, TARGET, settings, RandomSource.create(1L), 2);
            boolean stateGold = level.getBlockState(TARGET).is(Blocks.GOLD_BLOCK);
            root.addProperty("probe_hits", StructureProbeState.hits);
            root.addProperty("placed", placed);
            root.addProperty("state_gold", stateGold);
            boolean ok = StructureProbeState.hits >= 1 && placed && stateGold;
            root.addProperty("ok", ok);
            write(outProp, root);
            LOGGER.info("[STRUCTURE-FABRIC] Wrote report -> {}", outProp);
        } catch (Throwable t) {
            LOGGER.error("[STRUCTURE-FABRIC] Failed executing Fabric structure test", t);
            writeError(outProp, t);
        } finally {
            StructureProbeState.reset();
            clearEntities(level);
            level.setBlock(TARGET, Blocks.AIR.defaultBlockState(), 2);
            if ("true".equalsIgnoreCase(System.getProperty("artynis.t23.halt", "true"))) {
                server.halt(false);
            }
        }
    }

    private static void clearEntities(ServerLevel level) {
        for (Entity e : level.getEntitiesOfClass(Entity.class, BOX)) {
            e.discard();
        }
    }

    private static StructureTemplate buildTemplate(ServerLevel level) {
        CompoundTag tag = new CompoundTag();
        ListTag size = new ListTag();
        size.add(IntTag.valueOf(1));
        size.add(IntTag.valueOf(1));
        size.add(IntTag.valueOf(1));
        tag.put("size", size);

        CompoundTag paletteEntry = new CompoundTag();
        paletteEntry.putString("Name", "minecraft:gold_block");
        ListTag palette = new ListTag();
        palette.add(paletteEntry);
        tag.put("palette", palette);

        CompoundTag block = new CompoundTag();
        ListTag blockPos = new ListTag();
        blockPos.add(IntTag.valueOf(0));
        blockPos.add(IntTag.valueOf(0));
        blockPos.add(IntTag.valueOf(0));
        block.put("pos", blockPos);
        block.putInt("state", 0);
        block.put("nbt", new CompoundTag());
        ListTag blocks = new ListTag();
        blocks.add(block);
        tag.put("blocks", blocks);

        CompoundTag entity = new CompoundTag();
        ListTag entityPos = new ListTag();
        entityPos.add(DoubleTag.valueOf(0.5D));
        entityPos.add(DoubleTag.valueOf(0.0D));
        entityPos.add(DoubleTag.valueOf(0.5D));
        entity.put("pos", entityPos);
        ListTag entityBlockPos = new ListTag();
        entityBlockPos.add(IntTag.valueOf(0));
        entityBlockPos.add(IntTag.valueOf(0));
        entityBlockPos.add(IntTag.valueOf(0));
        entity.put("blockPos", entityBlockPos);
        CompoundTag entityNbt = new CompoundTag();
        entityNbt.putString("id", "minecraft:pig");
        entityNbt.putBoolean("NoAI", false);
        entity.put("nbt", entityNbt);
        ListTag entities = new ListTag();
        entities.add(entity);
        tag.put("entities", entities);

        StructureTemplate template = new StructureTemplate();
        template.load(level.registryAccess().registryOrThrow(Registries.BLOCK), tag);
        return template;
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
