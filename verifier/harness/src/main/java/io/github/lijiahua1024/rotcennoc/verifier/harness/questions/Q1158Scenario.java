package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.boss.EnderDragonPart;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.phys.AABB;

import java.util.List;

/**
 * Q1158: {@code net/minecraft/world/level/Level#getEntities(Entity, AABB, Predicate)}.
 *
 * <p>Covers {@code Level.java.patch#11.1} (disabling the vanilla EnderDragon branch with
 * {@code if (false)}) and {@code #12.1} (iterating {@code getPartEntities()}).
 */
public final class Q1158Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1158";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        BlockPos pos = QuestionArena.ORIGIN.above(10);
        EnderDragon dragon = EntityType.ENDER_DRAGON.create(level);
        if (dragon == null) {
            throw new IllegalStateException("Failed to create EnderDragon for Q1158");
        }
        try {
            dragon.setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
            level.addFreshEntity(dragon);
            EnderDragonPart[] parts = dragon.getSubEntities();
            EnderDragonPart head = parts[0];
            // Offset head away from dragon body so vanilla body-AABB check diverges cleanly from Forge PartEntity loop.
            head.setPos(pos.getX() + 8.0, pos.getY(), pos.getZ() + 0.5);
            AABB headBox = head.getBoundingBox().inflate(0.5);

            // Case 1: except == dragon (catches #11.1 AND #12.1: vanilla skips dragon parts when except == dragon).
            List<Entity> exclDragon = level.getEntities(dragon, headBox, e -> true);
            record(ctx, "exclude_dragon", exclDragon, head);

            // Case 2: except == null (matches head via getPartEntities on Forge).
            List<Entity> exclNull = level.getEntities((Entity) null, headBox, e -> true);
            record(ctx, "exclude_null", exclNull, head);

            // Case 3: except == head (must exclude head).
            List<Entity> exclHead = level.getEntities(head, headBox, e -> true);
            record(ctx, "exclude_head", exclHead, head);

            // Case 4: predicate == false (must return empty).
            List<Entity> predFalse = level.getEntities((Entity) null, headBox, e -> false);
            record(ctx, "pred_false", predFalse, head);

            // Case 5: empty distant AABB (intersects == false).
            List<Entity> missBox = level.getEntities((Entity) null, headBox.move(50.0, 0.0, 50.0), e -> true);
            record(ctx, "miss_box", missBox, head);
        } finally {
            dragon.discard();
        }
    }

    private static void record(ScenarioContext ctx, String caseName, List<Entity> found, EnderDragonPart head) {
        boolean containsHead = false;
        int partCount = 0;
        for (Entity e : found) {
            if (e == head) {
                containsHead = true;
            }
            if (e instanceof EnderDragonPart) {
                partCount++;
            }
        }
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("containsHead", containsHead);
        out.addProperty("partCount", partCount);
        out.addProperty("totalCount", found.size());
        ctx.recordReturn("Level.getEntities", out);
    }
}
