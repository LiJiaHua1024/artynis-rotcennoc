package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.worldgen.features.TreeFeatures;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.grower.OakTreeGrower;
import net.minecraft.world.level.levelgen.feature.ConfiguredFeature;
import net.minecraftforge.event.level.SaplingGrowTreeEvent;
import net.minecraftforge.eventbus.api.Event;

/**
 * Q1316: {@code net/minecraft/world/level/block/grower/AbstractTreeGrower#m_213817_} (growTree).
 *
 * <p>Covers {@code AbstractTreeGrower.java.patch#1.1}: firing {@link SaplingGrowTreeEvent},
 * replacing the configured feature, and aborting growth when denied.
 */
public final class Q1316Scenario implements QuestionScenario {
    private static final BlockPos POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1316";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        OakTreeGrower grower = new OakTreeGrower();
        Holder<ConfiguredFeature<?, ?>> spruceHolder = level.registryAccess()
                .registryOrThrow(Registries.CONFIGURED_FEATURE)
                .getHolderOrThrow(TreeFeatures.SPRUCE);

        final String[] mode = new String[]{"allow"};
        final int[] eventCount = new int[]{0};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((SaplingGrowTreeEvent event) -> {
                if (!POS.equals(event.getPos())) {
                    return;
                }
                eventCount[0]++;
                if ("deny".equals(mode[0])) {
                    event.setResult(Event.Result.DENY);
                } else if ("replace_spruce".equals(mode[0])) {
                    event.setFeature(spruceHolder);
                }
            });

            runCase(ctx, level, grower, mode, eventCount, "allow");
            runCase(ctx, level, grower, mode, eventCount, "deny");
            runCase(ctx, level, grower, mode, eventCount, "replace_spruce");
        } finally {
            clearTreeArea(level);
            level.setBlock(POS.below(), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    private static void runCase(ScenarioContext ctx, ServerLevel level, OakTreeGrower grower,
                                String[] mode, int[] eventCount, String caseName) {
        clearTreeArea(level);
        level.setBlock(POS.below(), Blocks.GRASS_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS);
        level.setBlock(POS, Blocks.OAK_SAPLING.defaultBlockState(), Block.UPDATE_CLIENTS);
        mode[0] = caseName;
        eventCount[0] = 0;

        boolean grew = grower.growTree(level, level.getChunkSource().getGenerator(), POS,
                Blocks.OAK_SAPLING.defaultBlockState(), RandomSource.create(1316L));

        int oakLogs = countBlock(level, Blocks.OAK_LOG);
        int spruceLogs = countBlock(level, Blocks.SPRUCE_LOG);

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("grew", grew);
        out.addProperty("eventCount", eventCount[0]);
        out.addProperty("oakLogs", oakLogs);
        out.addProperty("spruceLogs", spruceLogs);
        ctx.recordReturn("AbstractTreeGrower.growTree", out);
    }

    private static void clearTreeArea(ServerLevel level) {
        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                for (int dy = 0; dy <= 14; dy++) {
                    BlockPos p = POS.offset(dx, dy, dz);
                    if (!level.getBlockState(p).isAir()) {
                        level.setBlock(p, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                    }
                }
            }
        }
    }

    private static int countBlock(ServerLevel level, Block block) {
        int count = 0;
        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                for (int dy = 0; dy <= 14; dy++) {
                    if (level.getBlockState(POS.offset(dx, dy, dz)).is(block)) {
                        count++;
                    }
                }
            }
        }
        return count;
    }
}
