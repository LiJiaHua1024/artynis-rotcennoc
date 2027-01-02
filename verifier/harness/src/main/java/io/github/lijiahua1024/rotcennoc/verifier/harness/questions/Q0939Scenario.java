package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.projectile.FireworkRocketEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.entity.ProjectileImpactEvent;

/**
 * Q0939: {@code net/minecraft/world/entity/projectile/FireworkRocketEntity#m_6532_} (onHit).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/projectile/FireworkRocketEntity.java.patch#1.1}:
 * {@code if (result.getType() == HitResult.Type.MISS || !ForgeEventFactory.onProjectileImpact(this, result))}.
 */
public final class Q0939Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0939";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        QuestionArena.clearArena(level);
        BlockPos pos = QuestionArena.ORIGIN;
        BlockHitResult blockHit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
        BlockHitResult missHit = BlockHitResult.miss(Vec3.atCenterOf(pos), Direction.UP, pos);

        runCase(level, "block_allow", blockHit, false, ctx);
        runCase(level, "block_cancel", blockHit, true, ctx);
        runCase(level, "miss_no_event", missHit, true, ctx);
    }

    private static void runCase(ServerLevel level, String caseName, HitResult hit,
                                boolean cancelEvent, ScenarioContext ctx) {
        ExposedRocket rocket = new ExposedRocket(level, QuestionArena.ORIGIN.getX() + 0.5,
                QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5,
                new ItemStack(Items.FIREWORK_ROCKET));
        final boolean[] eventFired = new boolean[]{false};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((ProjectileImpactEvent e) -> {
                if (e.getProjectile() == rocket) {
                    eventFired[0] = true;
                    if (cancelEvent) {
                        e.setImpactResult(ProjectileImpactEvent.ImpactResult.SKIP_ENTITY);
                    }
                }
            });

            rocket.hit(hit);
            JsonObject out = new JsonObject();
            out.addProperty("case", caseName);
            out.addProperty("eventFired", eventFired[0]);
            out.addProperty("removedAfter", rocket.isRemoved());
            ctx.recordReturn("FireworkRocketEntity.onHit", out);
        } finally {
            rocket.discard();
        }
    }

    private static final class ExposedRocket extends FireworkRocketEntity {
        ExposedRocket(Level level, double x, double y, double z, ItemStack stack) {
            super(level, x, y, z, stack);
        }

        void hit(HitResult result) {
            this.onHit(result);
        }
    }
}
