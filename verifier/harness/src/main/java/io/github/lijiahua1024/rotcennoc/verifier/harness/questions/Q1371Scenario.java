package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;
import net.minecraftforge.common.ForgeMod;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * Q1371: {@code net/minecraft/world/level/pathfinder/WalkNodeEvaluator#m_6065_} (getNeighbors).
 *
 * <p>Covers {@code WalkNodeEvaluator.java.patch#1.1}: using {@code this.mob.getStepHeight()}
 * instead of {@code this.mob.maxUpStep()}.
 */
public final class Q1371Scenario implements QuestionScenario {
    private static final BlockPos BASE = QuestionArena.ORIGIN;
    private static final UUID PIG_UUID = UUID.fromString("00000000-0000-4000-8000-000000001371");
    private static final UUID STEP_MOD_UUID = UUID.fromString("00000000-0000-4000-8000-000000001372");

    @Override
    public String questionId() {
        return "Q1371";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        // Build a 2-block-high step at BASE.east() so maxUpStep=0.6 (j=1) cannot climb it
        // while STEP_HEIGHT_ADDITION=+2.0 (stepHeight=2.6, j=2) can.
        for (int dx = -2; dx <= 3; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                level.setBlock(BASE.offset(dx, -1, dz), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
                for (int dy = 0; dy <= 3; dy++) {
                    level.setBlock(BASE.offset(dx, dy, dz), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                }
            }
        }
        level.setBlock(BASE.east(), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
        level.setBlock(BASE.east().above(), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);

        Pig pig = EntityType.PIG.create(level);
        pig.setUUID(PIG_UUID);
        pig.setNoAi(true);
        pig.setNoGravity(true);
        pig.setMaxUpStep(0.6F);
        pig.moveTo(BASE.getX() + 0.5, BASE.getY(), BASE.getZ() + 0.5, 0.0F, 0.0F);
        level.addFreshEntity(pig);

        try {
            AttributeInstance stepAttr = pig.getAttribute(ForgeMod.STEP_HEIGHT_ADDITION.get());
            stepAttr.addPermanentModifier(new AttributeModifier(
                    STEP_MOD_UUID, "q1371_step_boost", 2.0, AttributeModifier.Operation.ADDITION));
            recordNeighbors(ctx, level, pig, "with_step_height_bonus");

            stepAttr.removeModifier(STEP_MOD_UUID);
            recordNeighbors(ctx, level, pig, "default_step_height");
        } finally {
            pig.discard();
            level.setBlock(BASE.east(), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(BASE.east().above(), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    private static void recordNeighbors(ScenarioContext ctx, ServerLevel level, Pig pig, String caseName) {
        WalkNodeEvaluator eval = new WalkNodeEvaluator();
        PathNavigationRegion region = new PathNavigationRegion(
                level, BASE.offset(-3, -2, -3), BASE.offset(4, 4, 3));
        eval.prepare(region, pig);
        Node start = eval.getStart();
        Node[] buf = new Node[32];
        int count = eval.getNeighbors(buf, start);
        eval.done();

        List<String> coords = new ArrayList<>();
        boolean reachedHighStep = false;
        for (int i = 0; i < count; i++) {
            Node n = buf[i];
            int dx = n.x - BASE.getX();
            int dy = n.y - BASE.getY();
            int dz = n.z - BASE.getZ();
            coords.add(dx + "," + dy + "," + dz);
            if (dx == 1 && dy == 2 && dz == 0) {
                reachedHighStep = true;
            }
        }
        Collections.sort(coords);
        JsonArray arr = new JsonArray();
        for (String c : coords) {
            arr.add(c);
        }
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("count", count);
        out.addProperty("reachedHighStep", reachedHighStep);
        out.add("neighbors", arr);
        ctx.recordReturn("WalkNodeEvaluator.getNeighbors", out);
    }
}
