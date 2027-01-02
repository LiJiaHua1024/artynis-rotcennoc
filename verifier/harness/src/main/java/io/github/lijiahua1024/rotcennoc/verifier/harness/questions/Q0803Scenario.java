package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.entity.animal.Cow;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.Path;

import java.util.List;

/**
 * Q0803: {@code net/minecraft/world/entity/ai/navigation/PathNavigation#m_7636_} (followThePath).
 *
 * <p>Covers {@code #1.1} and {@code #1.2} (MC-94054 waypoint center offset and {@code <=} comparison).
 */
public final class Q0803Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0803";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Zombie zombie = EntityType.ZOMBIE.create(level);
        Cow cow = EntityType.COW.create(level);
        if (zombie == null || cow == null) {
            throw new IllegalStateException("Failed to create Zombie or Cow");
        }
        try {
            double x0 = QuestionArena.ORIGIN.getX();
            double y0 = QuestionArena.ORIGIN.getY();
            double z0 = QuestionArena.ORIGIN.getZ();

            double zCenter = (zombie.getBbWidth() + 1.0) / 2.0;
            float zMaxDist = zombie.getBbWidth() > 0.75f
                    ? zombie.getBbWidth() / 2.0f
                    : 0.75f - zombie.getBbWidth() / 2.0f;

            runCase(ctx, level, zombie, "zombie_offset_x", x0 + zCenter + 0.35, y0, z0 + zCenter);
            runCase(ctx, level, zombie, "zombie_offset_z", x0 + zCenter, y0, z0 + zCenter + 0.35);
            runCase(ctx, level, zombie, "zombie_exact_eq_x", x0 + zCenter + zMaxDist, y0, z0 + zCenter);
            runCase(ctx, level, zombie, "zombie_exact_eq_z", x0 + zCenter, y0, z0 + zCenter + zMaxDist);
            runCase(ctx, level, zombie, "zombie_outside", x0 + 5.0, y0, z0 + 5.0);
            // Keeps d0 within maxDist while pushing d2 past maxDist (covers branch#2 IFGT line 235 taken).
            runCase(ctx, level, zombie, "zombie_outside_z", x0 + zCenter, y0, z0 + 5.0);

            double cCenter = (cow.getBbWidth() + 1.0) / 2.0;
            runCase(ctx, level, cow, "cow_wide_center", x0 + cCenter + 0.2, y0, z0 + cCenter);
        } finally {
            zombie.discard();
            cow.discard();
        }
    }

    private static void runCase(ScenarioContext ctx, ServerLevel level, Mob mob,
                                String caseName, double x, double y, double z) {
        mob.setPos(x, y, z);
        var nav = new GroundPathNavigation(mob, level) {
            @Override
            public void followThePath() {
                super.followThePath();
            }
        };
        int bx = QuestionArena.ORIGIN.getX();
        int by = QuestionArena.ORIGIN.getY();
        int bz = QuestionArena.ORIGIN.getZ();
        // Single-node path prevents shouldTargetNextNodeInDirection from skipping ahead past node 0.
        Path path = new Path(List.of(new Node(bx, by, bz)), QuestionArena.ORIGIN, true);
        nav.moveTo(path, 1.0);
        int beforeIdx = path.getNextNodeIndex();
        nav.followThePath();
        int afterIdx = path.getNextNodeIndex();
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("beforeIdx", beforeIdx);
        out.addProperty("afterIdx", afterIdx);
        ctx.recordReturn("PathNavigation.followThePath", out);
    }
}
