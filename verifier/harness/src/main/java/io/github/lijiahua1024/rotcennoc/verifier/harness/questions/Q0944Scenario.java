package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.projectile.LlamaSpit;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.event.entity.ProjectileImpactEvent;

/**
 * Q0944: {@code net/minecraft/world/entity/projectile/LlamaSpit#m_8119_} (tick).
 *
 * <p>Covers {@code LlamaSpit.java.patch#1.1}:
 * {@code if (hitresult.getType() != HitResult.Type.MISS && !ForgeEventFactory.onProjectileImpact(this, hitresult)) this.hitTargetOrDeflectSelf(hitresult);}.
 */
public final class Q0944Scenario implements QuestionScenario {
    private static final BlockPos WALL_POS = QuestionArena.ORIGIN.offset(0, 0, 2);

    @Override
    public String questionId() {
        return "Q0944";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        final String[] currentCase = new String[]{""};
        final boolean[] cancelImpact = new boolean[]{false};
        final LlamaSpit[] activeSpit = new LlamaSpit[]{null};
        final int[] impactCount = new int[]{0};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((ProjectileImpactEvent event) -> {
                if (activeSpit[0] == null || event.getProjectile() != activeSpit[0]) {
                    return;
                }
                impactCount[0]++;
                if (cancelImpact[0]) {
                    event.setCanceled(true);
                }
                JsonObject data = new JsonObject();
                data.addProperty("case", currentCase[0]);
                data.addProperty("hitType", event.getRayTraceResult().getType().name());
                data.addProperty("canceled", event.isCanceled());
                ctx.recordEvent("ProjectileImpactEvent", data);
            });

            // Case 1: Block hit with event allowed -> hits wall and gets removed.
            level.setBlock(WALL_POS, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
            runCase(level, ctx, currentCase, cancelImpact, activeSpit, impactCount, "wall_allowed", false);

            // Case 2: Block hit with event canceled -> Forge skips onHit so spit survives; vanilla removes it.
            level.setBlock(WALL_POS, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
            runCase(level, ctx, currentCase, cancelImpact, activeSpit, impactCount, "wall_canceled", true);

            // Case 3: Open air miss -> no event, spit survives.
            level.setBlock(WALL_POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            runCase(level, ctx, currentCase, cancelImpact, activeSpit, impactCount, "air_miss", false);
        } finally {
            activeSpit[0] = null;
            level.setBlock(WALL_POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    private static void runCase(ServerLevel level, ScenarioContext ctx,
                                String[] currentCase, boolean[] cancelImpact,
                                LlamaSpit[] activeSpit, int[] impactCount,
                                String caseName, boolean cancel) {
        LlamaSpit spit = EntityType.LLAMA_SPIT.create(level);
        if (spit == null) {
            throw new IllegalStateException("Failed to create LlamaSpit");
        }
        spit.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY() + 0.5, QuestionArena.ORIGIN.getZ() + 0.5);
        spit.setNoGravity(true);
        spit.setDeltaMovement(0.0, 0.0, 0.8);
        level.addFreshEntity(spit);

        currentCase[0] = caseName;
        cancelImpact[0] = cancel;
        activeSpit[0] = spit;
        impactCount[0] = 0;
        try {
            for (int i = 0; i < 6 && !spit.isRemoved(); i++) {
                spit.tick();
            }
            JsonObject out = new JsonObject();
            out.addProperty("case", caseName);
            out.addProperty("removed", spit.isRemoved());
            out.addProperty("impactEvents", impactCount[0]);
            ctx.recordReturn("LlamaSpit.tick", out);
        } finally {
            activeSpit[0] = null;
            if (!spit.isRemoved()) {
                spit.discard();
            }
        }
    }
}
