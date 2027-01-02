package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.event.level.ChunkEvent;

import java.util.ArrayList;
import java.util.List;

/**
 * Q1204: {@code net/minecraft/world/level/block/CactusBlock#m_213897_} (tick).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/CactusBlock.java.patch#2.1}:
 * {@code if (!level.isAreaLoaded(pos, 1)) return;}.
 */
public final class Q1204Scenario implements QuestionScenario {
    private static final ChunkPos UNLOADED_CHUNK = new ChunkPos(5100, 5100);
    private static final BlockPos UNLOADED_POS =
            new BlockPos(UNLOADED_CHUNK.getMinBlockX() + 8, 100, UNLOADED_CHUNK.getMinBlockZ() + 8);
    private static final BlockPos LOADED_POS = QuestionArena.ORIGIN.above();

    @Override
    public String questionId() {
        return "Q1204";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        final List<String> loadedChunks = new ArrayList<>();
        final String[] currentCase = new String[]{""};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((ChunkEvent.Load event) -> {
                if (currentCase[0].isEmpty() || event.getLevel() != level) {
                    return;
                }
                ChunkPos cp = event.getChunk().getPos();
                loadedChunks.add(cp.x + "," + cp.z);
            });

            // Case 1: unloaded chunk -> Forge returns immediately without loading the chunk.
            loadedChunks.clear();
            boolean beforeUnloaded = level.getChunkSource().getChunkNow(UNLOADED_CHUNK.x, UNLOADED_CHUNK.z) != null;
            currentCase[0] = "unloaded_area";
            Blocks.CACTUS.defaultBlockState().tick(level, UNLOADED_POS, RandomSource.create(0L));
            currentCase[0] = "";
            boolean afterUnloaded = level.getChunkSource().getChunkNow(UNLOADED_CHUNK.x, UNLOADED_CHUNK.z) != null;
            JsonObject unloadedOut = new JsonObject();
            unloadedOut.addProperty("case", "unloaded_area");
            unloadedOut.addProperty("loadedBefore", beforeUnloaded);
            unloadedOut.addProperty("loadedAfter", afterUnloaded);
            JsonArray arr = new JsonArray();
            for (String s : loadedChunks) {
                arr.add(s);
            }
            unloadedOut.add("loadedChunks", arr);
            ctx.recordReturn("CactusBlock.tick", unloadedOut);

            // Case 2: loaded area, cactus on sand -> survives.
            level.setBlock(LOADED_POS.below(), Blocks.SAND.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(LOADED_POS, Blocks.CACTUS.defaultBlockState(), Block.UPDATE_CLIENTS);
            BlockState onSand = level.getBlockState(LOADED_POS);
            onSand.tick(level, LOADED_POS, RandomSource.create(0L));
            recordLoadedCase(ctx, "loaded_on_sand", level.getBlockState(LOADED_POS));

            // Case 3: loaded area, cactus on air -> breaks.
            level.setBlock(LOADED_POS.below(), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(LOADED_POS, Blocks.CACTUS.defaultBlockState(), Block.UPDATE_CLIENTS);
            BlockState onAir = level.getBlockState(LOADED_POS);
            onAir.tick(level, LOADED_POS, RandomSource.create(0L));
            recordLoadedCase(ctx, "loaded_on_air", level.getBlockState(LOADED_POS));
        } finally {
            level.setBlock(LOADED_POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(LOADED_POS.below(), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    private static void recordLoadedCase(ScenarioContext ctx, String caseName, BlockState after) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("blockAfter", BuiltInRegistries.BLOCK.getKey(after.getBlock()).toString());
        ctx.recordReturn("CactusBlock.tick", out);
    }
}
