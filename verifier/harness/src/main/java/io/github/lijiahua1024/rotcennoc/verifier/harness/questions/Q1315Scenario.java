package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.grower.SpruceTreeGrower;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.event.level.SaplingGrowTreeEvent;
import net.minecraftforge.eventbus.api.Event;

/**
 * Q1315: {@code net/minecraft/world/level/block/grower/AbstractMegaTreeGrower#m_222896_} (placeMega).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/grower/AbstractMegaTreeGrower.java.patch#1.1}:
 * firing {@code ForgeEventFactory.blockGrowFeature} and returning {@code false} on {@code DENY}.
 */
public final class Q1315Scenario implements QuestionScenario {
    private static final BlockPos BASE_POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1315";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        SpruceTreeGrower grower = new SpruceTreeGrower();
        final Event.Result[] forcedResult = new Event.Result[]{Event.Result.DEFAULT};
        final String[] currentCase = new String[]{""};
        final boolean[] listening = new boolean[]{false};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((SaplingGrowTreeEvent event) -> {
                if (!listening[0] || !BASE_POS.equals(event.getPos())) {
                    return;
                }
                event.setResult(forcedResult[0]);
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("result", event.getResult().name());
                ev.addProperty("hasFeature", event.getFeature() != null);
                ctx.recordEvent("SaplingGrowTreeEvent", ev);
            });

            // Case 1: DENY -> returns false and sapling remains.
            prepareSaplings(level);
            currentCase[0] = "deny_mega";
            forcedResult[0] = Event.Result.DENY;
            listening[0] = true;
            boolean deniedPlaced = grower.placeMega(
                    level, level.getChunkSource().getGenerator(), BASE_POS,
                    Blocks.SPRUCE_SAPLING.defaultBlockState(), RandomSource.create(20270102L), 0, 0);
            listening[0] = false;
            record(ctx, currentCase[0], deniedPlaced, level.getBlockState(BASE_POS).is(Blocks.SPRUCE_SAPLING));
            clearTreeArea(level);

            // Case 2: DEFAULT -> grows mega spruce tree.
            prepareSaplings(level);
            currentCase[0] = "allow_mega";
            forcedResult[0] = Event.Result.DEFAULT;
            listening[0] = true;
            boolean allowedPlaced = grower.placeMega(
                    level, level.getChunkSource().getGenerator(), BASE_POS,
                    Blocks.SPRUCE_SAPLING.defaultBlockState(), RandomSource.create(20270102L), 0, 0);
            listening[0] = false;
            record(ctx, currentCase[0], allowedPlaced, level.getBlockState(BASE_POS).is(Blocks.SPRUCE_SAPLING));
            clearTreeArea(level);
        } finally {
            listening[0] = false;
            clearTreeArea(level);
            for (int dx = -2; dx <= 3; dx++) {
                for (int dz = -2; dz <= 3; dz++) {
                    level.setBlock(BASE_POS.offset(dx, -1, dz), Blocks.STONE.defaultBlockState(), 3);
                }
            }
        }
    }

    private static void prepareSaplings(ServerLevel level) {
        clearTreeArea(level);
        for (int dx = -2; dx <= 3; dx++) {
            for (int dz = -2; dz <= 3; dz++) {
                level.setBlock(BASE_POS.offset(dx, -1, dz), Blocks.GRASS_BLOCK.defaultBlockState(), 3);
            }
        }
        BlockState sapling = Blocks.SPRUCE_SAPLING.defaultBlockState();
        level.setBlock(BASE_POS, sapling, 3);
        level.setBlock(BASE_POS.offset(1, 0, 0), sapling, 3);
        level.setBlock(BASE_POS.offset(0, 0, 1), sapling, 3);
        level.setBlock(BASE_POS.offset(1, 0, 1), sapling, 3);
    }

    private static void clearTreeArea(ServerLevel level) {
        for (int dx = -4; dx <= 5; dx++) {
            for (int dz = -4; dz <= 5; dz++) {
                for (int dy = 0; dy <= 34; dy++) {
                    BlockPos p = BASE_POS.offset(dx, dy, dz);
                    if (!level.getBlockState(p).isAir()) {
                        level.setBlock(p, Blocks.AIR.defaultBlockState(), 3);
                    }
                }
            }
        }
    }

    private static void record(ScenarioContext ctx, String caseName, boolean placed, boolean stillSapling) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("placed", placed);
        out.addProperty("stillSapling", stillSapling);
        ctx.recordReturn("AbstractMegaTreeGrower.placeMega", out);
    }
}
