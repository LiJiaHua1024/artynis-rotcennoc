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
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.entity.EntityTeleportEvent;

import java.util.UUID;

/**
 * Q0540: {@code net/minecraft/server/commands/TeleportCommand#m_139014_} (performTeleport).
 *
 * <p>Covers {@code TeleportCommand.java.patch#1.1}: posting
 * {@code EntityTeleportEvent.TeleportCommand}, canceling teleport, and applying modified coords.
 */
public final class Q0540Scenario implements QuestionScenario {
    private static final UUID PIG_UUID = UUID.fromString("00000000-0000-4000-8000-000000000540");
    private static final BlockPos BASE = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q0540";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Pig pig = EntityType.PIG.create(level);
        pig.setUUID(PIG_UUID);
        pig.setCustomName(Component.literal("Q0540Pig"));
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
            events.on((EntityTeleportEvent.TeleportCommand event) -> {
                if (event.getEntity() != pig) {
                    return;
                }
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("origX", NbtJson.d(event.getTargetX()));
                ev.addProperty("origY", NbtJson.d(event.getTargetY()));
                ev.addProperty("origZ", NbtJson.d(event.getTargetZ()));
                if (shouldOverride[0]) {
                    event.setTargetX(BASE.getX() + 6.5);
                    event.setTargetY(BASE.getY() + 2.0);
                    event.setTargetZ(BASE.getZ() + 2.5);
                }
                if (shouldCancel[0]) {
                    event.setCanceled(true);
                }
                ev.addProperty("canceled", event.isCanceled());
                ev.addProperty("finalX", NbtJson.d(event.getTargetX()));
                ev.addProperty("finalY", NbtJson.d(event.getTargetY()));
                ev.addProperty("finalZ", NbtJson.d(event.getTargetZ()));
                ctx.recordEvent("EntityTeleportEvent.TeleportCommand", ev);
            });

            String cmd = "tp @e[name=Q0540Pig] " + (BASE.getX() + 4.5) + " " + (BASE.getY() + 1.0) + " " + (BASE.getZ() + 4.5);

            currentCase[0] = "allow_default";
            shouldOverride[0] = false;
            shouldCancel[0] = false;
            pig.moveTo(BASE.getX() + 0.5, BASE.getY(), BASE.getZ() + 0.5, 0.0F, 0.0F);
            int res1 = server.getCommands().performPrefixedCommand(source, cmd);
            recordCase(ctx, currentCase[0], res1, pig);

            currentCase[0] = "allow_override";
            shouldOverride[0] = true;
            shouldCancel[0] = false;
            pig.moveTo(BASE.getX() + 0.5, BASE.getY(), BASE.getZ() + 0.5, 0.0F, 0.0F);
            int res2 = server.getCommands().performPrefixedCommand(source, cmd);
            recordCase(ctx, currentCase[0], res2, pig);

            currentCase[0] = "cancel";
            shouldOverride[0] = false;
            shouldCancel[0] = true;
            pig.moveTo(BASE.getX() + 0.5, BASE.getY(), BASE.getZ() + 0.5, 0.0F, 0.0F);
            int res3 = server.getCommands().performPrefixedCommand(source, cmd);
            recordCase(ctx, currentCase[0], res3, pig);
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
        ctx.recordReturn("TeleportCommand.performTeleport", out);
    }
}
