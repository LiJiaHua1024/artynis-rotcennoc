package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.Shulker;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.event.entity.EntityTeleportEvent;

import java.util.function.Consumer;

/**
 * Q0873: {@code net/minecraft/world/entity/monster/Shulker#m_33460_} (teleportSomewhere).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/monster/Shulker.java.patch#1.1}:
 * posts {@link EntityTeleportEvent.EnderEntity} and honors cancellation and target overrides.
 */
public final class Q0873Scenario implements QuestionScenario {
    private static final BlockPos BASE_POS = new BlockPos(2000, 140, 2000);

    @Override
    public String questionId() {
        return "Q0873";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        buildStoneFloor(level, true);
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            final boolean[] cancel = new boolean[]{true};
            final boolean[] fired = new boolean[]{false};
            events.on((Consumer<EntityTeleportEvent.EnderEntity>) event -> {
                if (event.getEntity() instanceof TestableShulker) {
                    fired[0] = true;
                    if (cancel[0]) {
                        event.setCanceled(true);
                    }
                }
            });

            // Case 1: cancel EnderEntity event -> shulker stays at BASE_POS.
            cancel[0] = true;
            fired[0] = false;
            runCase(ctx, level, "cancel_teleport", fired);

            // Case 2: allow EnderEntity event -> shulker teleports away.
            cancel[0] = false;
            fired[0] = false;
            runCase(ctx, level, "allow_teleport", fired);
        } finally {
            buildStoneFloor(level, false);
        }
    }

    private static void runCase(ScenarioContext ctx, ServerLevel level, String caseName, boolean[] fired) {
        TestableShulker shulker = new TestableShulker(level);
        try {
            shulker.setPos(BASE_POS.getX() + 0.5D, BASE_POS.getY(), BASE_POS.getZ() + 0.5D);
            boolean teleported = false;
            for (int i = 0; i < 40 && !fired[0] && !teleported; i++) {
                teleported = shulker.callTeleportSomewhere();
            }
            JsonObject out = new JsonObject();
            out.addProperty("case", caseName);
            out.addProperty("eventFired", fired[0]);
            out.addProperty("teleported", teleported);
            ctx.recordReturn("Shulker.teleportSomewhere", out);
        } finally {
            shulker.discard();
        }
    }

    private static void buildStoneFloor(ServerLevel level, boolean place) {
        for (int dx = -8; dx <= 8; dx++) {
            for (int dz = -8; dz <= 8; dz++) {
                level.setBlock(BASE_POS.offset(dx, -1, dz),
                        (place ? Blocks.STONE : Blocks.AIR).defaultBlockState(), 3);
                for (int dy = 0; dy <= 4; dy++) {
                    level.setBlock(BASE_POS.offset(dx, dy, dz), Blocks.AIR.defaultBlockState(), 3);
                }
            }
        }
    }

    private static final class TestableShulker extends Shulker {
        TestableShulker(ServerLevel level) {
            super(EntityType.SHULKER, level);
        }

        boolean callTeleportSomewhere() {
            return this.teleportSomewhere();
        }
    }
}
