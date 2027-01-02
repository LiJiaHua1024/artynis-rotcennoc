package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.projectile.ShulkerBullet;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.event.entity.ProjectileImpactEvent;

/**
 * Q0947: {@code net/minecraft/world/entity/projectile/ShulkerBullet#m_8119_} (tick).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/projectile/ShulkerBullet.java.patch#1.1}:
 * {@code if (hitresult.getType() != HitResult.Type.MISS && !ForgeEventFactory.onProjectileImpact(this, hitresult))}.
 */
public final class Q0947Scenario implements QuestionScenario {
    private static final BlockPos WALL_POS = QuestionArena.ORIGIN.offset(1, 1, 0);

    private static final class ExposedBullet extends ShulkerBullet {
        ExposedBullet(ServerLevel level) {
            super(EntityType.SHULKER_BULLET, level);
        }

        void loadSaveData(CompoundTag nbt) {
            super.readAdditionalSaveData(nbt);
        }
    }

    @Override
    public String questionId() {
        return "Q0947";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        QuestionArena.clearArena(level);
        final String[] currentCase = new String[]{""};
        final boolean[] cancelEvent = new boolean[]{false};
        final boolean[] eventFired = new boolean[]{false};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((ProjectileImpactEvent event) -> {
                if (!(event.getProjectile() instanceof ShulkerBullet)) {
                    return;
                }
                eventFired[0] = true;
                if (cancelEvent[0]) {
                    event.setCanceled(true);
                }
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("hitType", event.getRayTraceResult().getType().name());
                ev.addProperty("canceled", event.isCanceled());
                ctx.recordEvent("ProjectileImpactEvent", ev);
            });

            // Case 1: Hits wall, event allowed -> onHit executes and removes the bullet.
            level.setBlock(WALL_POS, Blocks.STONE.defaultBlockState(), 3);
            runTickCase(level, "hit_wall_allowed", false, currentCase, cancelEvent, eventFired, ctx);

            // Case 2: Hits wall, event canceled -> onHit is skipped and bullet stays alive.
            level.setBlock(WALL_POS, Blocks.STONE.defaultBlockState(), 3);
            runTickCase(level, "hit_wall_canceled", true, currentCase, cancelEvent, eventFired, ctx);

            // Case 3: Open air -> MISS, event does not fire and bullet stays alive.
            level.setBlock(WALL_POS, Blocks.AIR.defaultBlockState(), 3);
            runTickCase(level, "miss_open_air", false, currentCase, cancelEvent, eventFired, ctx);
        } finally {
            level.setBlock(WALL_POS, Blocks.AIR.defaultBlockState(), 3);
            QuestionArena.clearArena(level);
        }
    }

    private static void runTickCase(ServerLevel level, String caseName, boolean cancel,
                                    String[] currentCase, boolean[] cancelEvent, boolean[] eventFired,
                                    ScenarioContext ctx) {
        currentCase[0] = caseName;
        cancelEvent[0] = cancel;
        eventFired[0] = false;

        ExposedBullet bullet = new ExposedBullet(level);
        bullet.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY() + 1.5, QuestionArena.ORIGIN.getZ() + 0.5);
        CompoundTag nbt = new CompoundTag();
        nbt.putInt("Steps", 10);
        nbt.putDouble("TXD", 1.2);
        nbt.putDouble("TYD", 0.0);
        nbt.putDouble("TZD", 0.0);
        nbt.putInt("Dir", Direction.EAST.get3DDataValue());
        bullet.loadSaveData(nbt);
        bullet.setDeltaMovement(1.2, 0.0, 0.0);
        level.addFreshEntity(bullet);

        try {
            bullet.tick();
            JsonObject out = new JsonObject();
            out.addProperty("case", caseName);
            out.addProperty("eventFired", eventFired[0]);
            out.addProperty("bulletRemoved", bullet.isRemoved());
            out.addProperty("bulletAlive", bullet.isAlive());
            ctx.recordReturn("ShulkerBullet.tick", out);
        } finally {
            bullet.discard();
        }
    }
}
