package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkStatus;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.server.level.WorldGenRegion;

import java.util.List;

/**
 * Q0601: {@code net/minecraft/server/level/WorldGenRegion#addFreshEntity}.
 *
 * <p>Covers {@code WorldGenRegion.java.patch#1.1}: returning {@code false} when
 * {@code entity instanceof Mob mob && mob.isSpawnCancelled()}.
 */
public final class Q0601Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0601";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        BlockPos pos = QuestionArena.ORIGIN.above();
        LevelChunk chunk = level.getChunkAt(pos);
        List<ChunkAccess> cache = List.of(chunk);
        WorldGenRegion region = new WorldGenRegion(level, cache, ChunkStatus.FULL, 0);

        Zombie cancelledMob = EntityType.ZOMBIE.create(level);
        Zombie normalMob = EntityType.ZOMBIE.create(level);
        ItemEntity nonMob = new ItemEntity(level, pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, new ItemStack(Items.APPLE));
        if (cancelledMob == null || normalMob == null) {
            throw new IllegalStateException("Failed to create Zombies for Q0601");
        }
        try {
            cancelledMob.setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
            cancelledMob.setSpawnCancelled(true);
            boolean cancelledAdded = region.addFreshEntity(cancelledMob);

            normalMob.setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
            normalMob.setSpawnCancelled(false);
            boolean normalAdded = region.addFreshEntity(normalMob);

            boolean nonMobAdded = region.addFreshEntity(nonMob);

            JsonObject out = new JsonObject();
            out.addProperty("cancelledAdded", cancelledAdded);
            out.addProperty("normalAdded", normalAdded);
            out.addProperty("nonMobAdded", nonMobAdded);
            ctx.recordReturn("WorldGenRegion.addFreshEntity", out);
        } finally {
            cancelledMob.discard();
            normalMob.discard();
            nonMob.discard();
        }
    }
}
