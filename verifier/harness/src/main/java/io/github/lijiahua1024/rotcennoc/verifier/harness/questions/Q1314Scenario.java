package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BaseSpawner;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.SpawnerBlockEntity;

/**
 * Q1314: {@code net/minecraft/world/level/block/entity/SpawnerBlockEntity#<init>}.
 *
 * <p>Covers {@code SpawnerBlockEntity.java.patch#1.1}: the anonymous {@link BaseSpawner}
 * field overrides {@code getSpawnerBlockEntity()} to return {@code SpawnerBlockEntity.this}.
 */
public final class Q1314Scenario implements QuestionScenario {
    private static final BlockPos SPAWNER_POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1314";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        // Case 1: Directly constructed SpawnerBlockEntity.
        SpawnerBlockEntity direct = new SpawnerBlockEntity(SPAWNER_POS, Blocks.SPAWNER.defaultBlockState());
        recordOwner(ctx, "direct_ctor", direct);

        // Case 2: Placed spawner block in world.
        try {
            level.setBlock(SPAWNER_POS, Blocks.SPAWNER.defaultBlockState(), 3);
            BlockEntity be = level.getBlockEntity(SPAWNER_POS);
            if (be instanceof SpawnerBlockEntity worldSpawner) {
                recordOwner(ctx, "world_placed", worldSpawner);
            } else {
                JsonObject missing = new JsonObject();
                missing.addProperty("case", "world_placed");
                missing.addProperty("foundSpawnerBe", false);
                ctx.recordReturn("SpawnerBlockEntity.getSpawnerBlockEntity", missing);
            }
        } finally {
            level.setBlock(SPAWNER_POS, Blocks.AIR.defaultBlockState(), 3);
        }
    }

    private static void recordOwner(ScenarioContext ctx, String caseName, SpawnerBlockEntity spawnerBe) {
        BaseSpawner spawner = spawnerBe.getSpawner();
        BlockEntity owner = spawner.getSpawnerBlockEntity();
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("ownerNull", owner == null);
        out.addProperty("sameAsSpawnerBe", owner == spawnerBe);
        if (owner != null) {
            out.add("ownerPos", NbtJson.pos(owner.getBlockPos()));
            out.addProperty("ownerType", BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(owner.getType()).toString());
        } else {
            out.add("ownerPos", JsonNull.INSTANCE);
            out.add("ownerType", JsonNull.INSTANCE);
        }
        ctx.recordReturn("SpawnerBlockEntity.getSpawnerBlockEntity", out);
    }
}
