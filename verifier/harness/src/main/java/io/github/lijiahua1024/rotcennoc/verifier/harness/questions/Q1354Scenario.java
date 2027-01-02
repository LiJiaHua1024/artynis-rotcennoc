package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.feature.stateproviders.BlockStateProvider;
import net.minecraft.world.level.levelgen.feature.treedecorators.AlterGroundDecorator;
import net.minecraft.world.level.levelgen.feature.treedecorators.TreeDecorator;
import net.minecraftforge.event.level.AlterGroundEvent;

import java.util.Comparator;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Q1354: {@code net/minecraft/world/level/levelgen/feature/treedecorators/AlterGroundDecorator#m_225973_}
 * (placeBlockAt).
 *
 * <p>Covers {@code AlterGroundDecorator.java.patch#1.1}: firing {@link AlterGroundEvent} via
 * {@code ForgeEventFactory.alterGround} and placing the possibly overridden block state.
 */
public final class Q1354Scenario implements QuestionScenario {
    private static final BlockPos TRUNK_BASE = QuestionArena.ORIGIN;
    private static final long FIXED_RNG_SEED = 1354L;

    @Override
    public String questionId() {
        return "Q1354";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        AlterGroundDecorator decorator = new AlterGroundDecorator(BlockStateProvider.simple(Blocks.PODZOL));
        final String[] currentCase = new String[]{""};
        final boolean[] overrideState = new boolean[]{false};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((AlterGroundEvent event) -> {
                if (overrideState[0]) {
                    event.setNewAlteredState(Blocks.GOLD_BLOCK.defaultBlockState());
                }
                JsonObject data = new JsonObject();
                data.addProperty("case", currentCase[0]);
                data.add("pos", NbtJson.pos(event.getPos()));
                data.addProperty("originalBlock", BuiltInRegistries.BLOCK.getKey(event.getOriginalAlteredState().getBlock()).toString());
                data.addProperty("newBlock", BuiltInRegistries.BLOCK.getKey(event.getNewAlteredState().getBlock()).toString());
                ctx.recordEvent("AlterGroundEvent", data);
            });

            prepareFloor(level, Blocks.GRASS_BLOCK.defaultBlockState());
            runCase(level, ctx, decorator, currentCase, overrideState, "default_podzol", false);

            prepareFloor(level, Blocks.GRASS_BLOCK.defaultBlockState());
            runCase(level, ctx, decorator, currentCase, overrideState, "override_gold_block", true);
        } finally {
            prepareFloor(level, Blocks.STONE.defaultBlockState());
        }
    }

    private static void runCase(ServerLevel level, ScenarioContext ctx, AlterGroundDecorator decorator,
                                String[] currentCase, boolean[] overrideState,
                                String caseName, boolean override) {
        currentCase[0] = caseName;
        overrideState[0] = override;

        Map<BlockPos, String> placed = new TreeMap<>(Comparator
                .comparingInt((BlockPos p) -> p.getX())
                .thenComparingInt(p -> p.getY())
                .thenComparingInt(p -> p.getZ()));

        TreeDecorator.Context context = new TreeDecorator.Context(
                level,
                (pos, state) -> placed.put(pos.immutable(), BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString()),
                RandomSource.create(FIXED_RNG_SEED),
                Set.of(TRUNK_BASE),
                Set.of(),
                Set.of()
        );
        decorator.place(context);

        JsonArray entries = new JsonArray();
        for (Map.Entry<BlockPos, String> e : placed.entrySet()) {
            JsonObject row = new JsonObject();
            row.add("pos", NbtJson.pos(e.getKey()));
            row.addProperty("block", e.getValue());
            entries.add(row);
        }
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("placedCount", placed.size());
        out.add("placed", entries);
        ctx.recordReturn("AlterGroundDecorator.placeBlockAt", out);
    }

    private static void prepareFloor(ServerLevel level, BlockState state) {
        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                level.setBlock(TRUNK_BASE.offset(dx, -1, dz), state, Block.UPDATE_CLIENTS);
            }
        }
    }
}
