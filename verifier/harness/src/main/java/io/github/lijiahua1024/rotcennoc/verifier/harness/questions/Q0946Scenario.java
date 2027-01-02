package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Cow;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Q0946: {@code net/minecraft/world/entity/projectile/ProjectileUtil#m_37287_} (getEntityHitResult).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/projectile/ProjectileUtil.java.patch#1.1}:
 * {@code && !entity1.canRiderInteract()} when skipping entities sharing the shooter's root vehicle.
 */
public final class Q0946Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0946";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        QuestionArena.clearArena(level);
        runCase(level, "passenger_can_interact", true, ctx);
        runCase(level, "passenger_cannot_interact", false, ctx);
    }

    private static void runCase(ServerLevel level, String caseName, boolean allowRiderInteract, ScenarioContext ctx) {
        Pig vehicle = new Pig(EntityType.PIG, level);
        Cow passenger = allowRiderInteract ? new Cow(EntityType.COW, level) {
            @Override
            public boolean canRiderInteract() {
                return true;
            }
        } : new Cow(EntityType.COW, level);

        try {
            Vec3 origin = Vec3.atCenterOf(QuestionArena.ORIGIN);
            vehicle.setPos(origin.x, origin.y, origin.z);
            passenger.setPos(origin.x, origin.y + 0.5, origin.z);
            level.addFreshEntity(vehicle);
            level.addFreshEntity(passenger);
            passenger.startRiding(vehicle, true);

            AABB pBox = passenger.getBoundingBox();
            Vec3 center = pBox.getCenter();
            Vec3 start = center.add(-3.0, 0.0, 0.0);
            Vec3 end = center.add(3.0, 0.0, 0.0);
            AABB searchBox = pBox.inflate(4.0);

            EntityHitResult hit = ProjectileUtil.getEntityHitResult(
                    vehicle, start, end, searchBox, e -> e == passenger, 100.0);
            JsonObject out = new JsonObject();
            out.addProperty("case", caseName);
            out.addProperty("hitPassenger", hit != null && hit.getEntity() == passenger);
            ctx.recordReturn("ProjectileUtil.getEntityHitResult", out);
        } finally {
            passenger.discard();
            vehicle.discard();
            QuestionArena.clearArena(level);
        }
    }
}
