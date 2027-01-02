package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.TeamArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;

/**
 * Q0399: {@code net/minecraft/commands/arguments/TeamArgument#getTeam}.
 *
 * <p>Covers {@code TeamArgument.java.patch#1.1}: reading {@code context.getSource().getScoreboard()}
 * instead of {@code context.getSource().getServer().getScoreboard()}.
 */
public final class Q0399Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0399";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Scoreboard customBoard = new Scoreboard();
        PlayerTeam customTeam = customBoard.addPlayerTeam("q0399_custom_team");
        customTeam.setDisplayName(Component.literal("Q0399Custom"));

        CommandSourceStack customSource = new CommandSourceStack(
                CommandSource.NULL, Vec3.ZERO, Vec2.ZERO, level, 2,
                "q0399", Component.literal("q0399"), server, null) {
            @Override
            public Scoreboard getScoreboard() {
                return customBoard;
            }
        };

        CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
        final String[] foundName = new String[]{"NONE"};
        final boolean[] threwMissing = new boolean[]{false};
        dispatcher.register(Commands.literal("q0399")
                .then(Commands.argument("team", StringArgumentType.word())
                        .executes((CommandContext<CommandSourceStack> c) -> {
                            try {
                                PlayerTeam t = TeamArgument.getTeam(c, "team");
                                foundName[0] = t.getName();
                            } catch (CommandSyntaxException missing) {
                                threwMissing[0] = true;
                            }
                            return 1;
                        })));

        try {
            dispatcher.execute("q0399 q0399_custom_team", customSource);
        } catch (CommandSyntaxException e) {
            throw new IllegalStateException("Unexpected command dispatch failure in Q0399", e);
        }
        JsonObject customOut = new JsonObject();
        customOut.addProperty("case", "custom_scoreboard_team");
        customOut.addProperty("foundName", foundName[0]);
        customOut.addProperty("threwMissing", threwMissing[0]);
        ctx.recordReturn("TeamArgument.getTeam", customOut);

        foundName[0] = "NONE";
        threwMissing[0] = false;
        try {
            dispatcher.execute("q0399 q0399_nonexistent", customSource);
        } catch (CommandSyntaxException e) {
            throw new IllegalStateException("Unexpected command dispatch failure in Q0399", e);
        }
        JsonObject missingOut = new JsonObject();
        missingOut.addProperty("case", "missing_team");
        missingOut.addProperty("foundName", foundName[0]);
        missingOut.addProperty("threwMissing", threwMissing[0]);
        ctx.recordReturn("TeamArgument.getTeam", missingOut);
    }
}
