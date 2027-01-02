package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Marker;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LocalMobCapCalculator;
import net.minecraft.world.level.NaturalSpawner;

import java.util.List;
import java.util.UUID;

/**
 * Q1166: {@code net/minecraft/world/level/NaturalSpawner#m_186524_} (createState).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/NaturalSpawner.java.patch#2.1}:
 * {@code MobCategory category = entity.getClassification(true);} instead of {@code entity.getType().getCategory()}.
 */
public final class Q1166Scenario implements QuestionScenario {
    private static final UUID CUSTOM_PIG_UUID = UUID.fromString("00000000-0000-4000-8000-000000001166");
    private static final UUID NORMAL_PIG_UUID = UUID.fromString("00000000-0000-4000-8000-000000001167");
    private static final UUID MARKER_UUID = UUID.fromString("00000000-0000-4000-8000-000000001168");

    @Override
    public String questionId() {
        return "Q1166";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        MonsterClassifiedPig customPig = new MonsterClassifiedPig(level);
        customPig.setUUID(CUSTOM_PIG_UUID);
        customPig.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);

        Pig normalPig = new Pig(EntityType.PIG, level);
        normalPig.setUUID(NORMAL_PIG_UUID);
        normalPig.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);

        Marker marker = new Marker(EntityType.MARKER, level);
        marker.setUUID(MARKER_UUID);
        marker.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);

        try {
            NaturalSpawner.SpawnState state = NaturalSpawner.createState(
                    1,
                    List.of(customPig, normalPig, marker),
                    (posLong, consumer) -> {
                        ChunkPos cp = new ChunkPos(posLong);
                        consumer.accept(level.getChunk(cp.x, cp.z));
                    },
                    new LocalMobCapCalculator(level.getChunkSource().chunkMap)
            );
            Object2IntMap<MobCategory> counts = state.getMobCategoryCounts();
            JsonObject out = new JsonObject();
            out.addProperty("monsterCount", counts.getInt(MobCategory.MONSTER));
            out.addProperty("creatureCount", counts.getInt(MobCategory.CREATURE));
            out.addProperty("miscCount", counts.getInt(MobCategory.MISC));
            ctx.recordReturn("NaturalSpawner.createState", out);
        } finally {
            customPig.discard();
            normalPig.discard();
            marker.discard();
        }
    }

    private static final class MonsterClassifiedPig extends Pig {
        MonsterClassifiedPig(Level level) {
            super(EntityType.PIG, level);
        }

        @Override
        public MobCategory getClassification(boolean forSpawnCount) {
            return forSpawnCount ? MobCategory.MONSTER : MobCategory.CREATURE;
        }
    }
}
