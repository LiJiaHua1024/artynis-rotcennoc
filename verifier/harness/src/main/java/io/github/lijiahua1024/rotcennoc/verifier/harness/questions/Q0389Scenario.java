package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import com.mojang.brigadier.CommandDispatcher;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.RegisterCommandsEvent;

/**
 * Q0389: {@code net/minecraft/commands/Commands#<init>}.
 *
 * <p>Covers {@code patches/net/minecraft/commands/Commands.java.patch#1.1}, {@code #2.1}, and {@code #2.2}:
 * gametest command gating, {@code RegisterCommandsEvent}, and the duplicated {@code onCommandComplete} call.
 */
public final class Q0389Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0389";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        final boolean[] eventFired = new boolean[]{false};
        final int[] completeCalls = new int[]{0};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((RegisterCommandsEvent event) -> {
                eventFired[0] = true;
                event.getDispatcher().register(Commands.literal("q0389_probe").executes(c -> 1));
            });

            CommandBuildContext buildCtx = Commands.createValidationContext(server.registryAccess());
            Commands commands = new Commands(Commands.CommandSelection.DEDICATED, buildCtx);
            CommandDispatcher<CommandSourceStack> dispatcher = commands.getDispatcher();

            boolean hasTestCmd = dispatcher.getRoot().getChild("test") != null;
            boolean hasSpawnArmorTrims = dispatcher.getRoot().getChild("spawnarmortrims") != null;
            boolean hasProbeCmd = dispatcher.getRoot().getChild("q0389_probe") != null;

            CommandSourceStack stack = new CommandSourceStack(
                    CommandSource.NULL,
                    Vec3.ZERO,
                    Vec2.ZERO,
                    level,
                    2,
                    "q0389",
                    Component.literal("q0389"),
                    server,
                    null
            ) {
                @Override
                public void onCommandComplete(com.mojang.brigadier.context.CommandContext<CommandSourceStack> context,
                                              boolean success, int result) {
                    completeCalls[0]++;
                }
            };

            int execResult = -1;
            if (hasProbeCmd) {
                try {
                    execResult = dispatcher.execute("q0389_probe", stack);
                } catch (com.mojang.brigadier.exceptions.CommandSyntaxException e) {
                    throw new IllegalStateException("Failed to execute q0389_probe", e);
                }
            }

            JsonObject out = new JsonObject();
            out.addProperty("eventFired", eventFired[0]);
            out.addProperty("hasTestCmd", hasTestCmd);
            out.addProperty("hasSpawnArmorTrims", hasSpawnArmorTrims);
            out.addProperty("hasProbeCmd", hasProbeCmd);
            out.addProperty("execResult", execResult);
            out.addProperty("onCommandCompleteCalls", completeCalls[0]);
            ctx.recordReturn("Commands.<init>", out);
        }
    }
}
