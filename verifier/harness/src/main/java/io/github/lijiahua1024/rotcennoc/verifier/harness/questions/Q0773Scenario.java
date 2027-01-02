package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.SpawnPlacements;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.event.entity.living.MobSpawnEvent;
import net.minecraftforge.eventbus.api.Event;

/**
 * Q0773: {@code net/minecraft/world/entity/SpawnPlacements#m_217074_} (checkSpawnRules).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/SpawnPlacements.java.patch#2.1}:
 * {@code return ForgeEventFactory.checkSpawnPlacements(..., vanillaResult);}.
 */
public final class Q0773Scenario implements QuestionScenario {
    private static final BlockPos GRASS_POS = QuestionArena.ORIGIN;
    private static final BlockPos STONE_POS = QuestionArena.ORIGIN.offset(2, 0, 0);

    @Override
    public String questionId() {
        return "Q0773";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        final Event.Result[] desired = new Event.Result[]{Event.Result.DEFAULT};
        final String[] currentCase = new String[]{""};
        RandomSource random = RandomSource.create(773L);

        level.setBlock(GRASS_POS.below(), Blocks.GRASS_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS);
        level.setBlock(GRASS_POS.east(), Blocks.GLOWSTONE.defaultBlockState(), Block.UPDATE_CLIENTS);
        level.setBlock(STONE_POS.below(), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((MobSpawnEvent.SpawnPlacementCheck event) -> {
                if (currentCase[0].isEmpty()) {
                    return;
                }
                event.setResult(desired[0]);
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("entityType", BuiltInRegistries.ENTITY_TYPE.getKey(event.getEntityType()).toString());
                ev.addProperty("spawnType", event.getSpawnType().name());
                ev.addProperty("defaultResult", event.getDefaultResult());
                ev.addProperty("resultSet", desired[0].name());
                ctx.recordEvent("SpawnPlacementCheck", ev);
            });

            runCase(level, ctx, currentCase, desired, random, "null_data_default",
                    EntityType.ARMOR_STAND, GRASS_POS, Event.Result.DEFAULT);
            runCase(level, ctx, currentCase, desired, random, "null_data_deny",
                    EntityType.ARMOR_STAND, GRASS_POS, Event.Result.DENY);
            runCase(level, ctx, currentCase, desired, random, "pig_grass_default",
                    EntityType.PIG, GRASS_POS, Event.Result.DEFAULT);
            runCase(level, ctx, currentCase, desired, random, "pig_grass_deny",
                    EntityType.PIG, GRASS_POS, Event.Result.DENY);
            runCase(level, ctx, currentCase, desired, random, "pig_stone_default",
                    EntityType.PIG, STONE_POS, Event.Result.DEFAULT);
            runCase(level, ctx, currentCase, desired, random, "pig_stone_allow",
                    EntityType.PIG, STONE_POS, Event.Result.ALLOW);
        } finally {
            level.setBlock(GRASS_POS.below(), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(GRASS_POS.east(), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(STONE_POS.below(), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    private static void runCase(ServerLevel level, ScenarioContext ctx, String[] currentCase,
                                Event.Result[] desired, RandomSource random, String caseName,
                                EntityType<?> entityType, BlockPos pos, Event.Result result) {
        currentCase[0] = caseName;
        desired[0] = result;
        boolean allowed = SpawnPlacements.checkSpawnRules(entityType, level, MobSpawnType.NATURAL, pos, random);
        currentCase[0] = "";

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("allowed", allowed);
        ctx.recordReturn("SpawnPlacements.checkSpawnRules", out);
    }
}
