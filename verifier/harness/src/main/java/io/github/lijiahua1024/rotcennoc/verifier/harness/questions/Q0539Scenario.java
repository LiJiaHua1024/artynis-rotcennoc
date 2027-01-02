package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.entity.EntityTeleportEvent;

import java.util.UUID;

/**
 * Q0539: {@code net/minecraft/server/commands/SpreadPlayersCommand#m_138729_} (setPlayerPositions).
 *
 * <p>Covers {@code SpreadPlayersCommand.java.patch#1.1}: posting
 * {@code EntityTeleportEvent.SpreadPlayersCommand}, respecting cancellation, and using
 * overridden target coordinates.
 */
public final class Q0539Scenario implements QuestionScenario {
    private static final UUID PIG_UUID = UUID.fromString("00000000-0000-4000-8000-000000000539");
    private static final BlockPos BASE = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q0539";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                level.setBlock(BASE.offset(dx, -1, dz), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
                for (int dy = 0; dy <= 2; dy++) {
                    level.setBlock(BASE.offset(dx, dy, dz), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                }
            }
        }

        Pig pig = EntityType.PIG.create(level);
        pig.setUUID(PIG_UUID);
        pig.setCustomName(Component.literal("Q0539Pig"));
        pig.setNoAi(true);
        pig.setNoGravity(true);
        pig.moveTo(BASE.getX() + 0.5, BASE.getY(), BASE.getZ() + 0.5, 0.0F, 0.0F);
        level.addFreshEntity(pig);

        CommandSourceStack source = server.createCommandSourceStack()
                .withLevel(level)
                .withPosition(Vec3.atCenterOf(BASE))
                .withRotation(Vec2.ZERO)
                .withSuppressedOutput();

        final String[] currentCase = new String[]{""};
        final boolean[] shouldCancel = new boolean[]{false};
        final boolean[] shouldOverride = new boolean[]{false};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((EntityTeleportEvent.SpreadPlayersCommand event) -> {
                if (event.getEntity() != pig) {
                    return;
                }
                if (shouldOverride[0]) {
                    event.setTargetX(BASE.getX() + 5.5);
                    event.setTargetY(BASE.getY() + 1.0);
                    event.setTargetZ(BASE.getZ() + 4.5);
                }
                if (shouldCancel[0]) {
                    event.setCanceled(true);
                }
                // SpreadPlayersCommand uses an unseeded RNG; avoid recording raw random target coords.
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("canceled", event.isCanceled());
                ev.addProperty("overridden", shouldOverride[0]);
                ctx.recordEvent("EntityTeleportEvent.SpreadPlayersCommand", ev);
            });

            // Case 1: override coords deterministically so position matches Forge and differs from vanilla RNG.
            currentCase[0] = "allow_override";
            shouldOverride[0] = true;
            shouldCancel[0] = false;
            pig.moveTo(BASE.getX() + 0.5, BASE.getY(), BASE.getZ() + 0.5, 0.0F, 0.0F);
            int res1 = server.getCommands().performPrefixedCommand(
                    source,
                    "spreadplayers " + BASE.getX() + " " + BASE.getZ() + " 0 1 false @e[name=Q0539Pig]"
            );
            recordCase(ctx, currentCase[0], res1, pig);

            // Case 2: cancel keeps pig at its starting coordinates deterministically.
            currentCase[0] = "cancel";
            shouldOverride[0] = false;
            shouldCancel[0] = true;
            pig.moveTo(BASE.getX() + 0.5, BASE.getY(), BASE.getZ() + 0.5, 0.0F, 0.0F);
            int res2 = server.getCommands().performPrefixedCommand(
                    source,
                    "spreadplayers " + BASE.getX() + " " + BASE.getZ() + " 0 1 false @e[name=Q0539Pig]"
            );
            recordCase(ctx, currentCase[0], res2, pig);
        } finally {
            pig.discard();
        }
    }

    private static void recordCase(ScenarioContext ctx, String caseName, int cmdResult, Pig pig) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("cmdResult", cmdResult);
        out.addProperty("x", NbtJson.d(pig.getX()));
        out.addProperty("y", NbtJson.d(pig.getY()));
        out.addProperty("z", NbtJson.d(pig.getZ()));
        ctx.recordReturn("SpreadPlayersCommand.setPlayerPositions", out);
    }
}
