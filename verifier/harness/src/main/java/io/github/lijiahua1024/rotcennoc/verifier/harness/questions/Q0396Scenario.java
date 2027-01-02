package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.ObjectiveArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.scores.criteria.ObjectiveCriteria;

/**
 * Q0396: {@code net/minecraft/commands/arguments/ObjectiveArgument#m_101960_} (getObjective).
 *
 * <p>Covers {@code patches/net/minecraft/commands/arguments/ObjectiveArgument.java.patch#1.1}:
 * {@code context.getSource().getScoreboard()} instead of {@code context.getSource().getServer().getScoreboard()}.
 */
public final class Q0396Scenario implements QuestionScenario {
    private static final String CUSTOM_OBJ = "q0396_custom";
    private static final String SERVER_OBJ = "q0396_server";

    @Override
    public String questionId() {
        return "Q0396";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Scoreboard serverScoreboard = server.getScoreboard();
        Objective serverObjective = serverScoreboard.addObjective(
                SERVER_OBJ, ObjectiveCriteria.DUMMY, Component.literal(SERVER_OBJ),
                ObjectiveCriteria.RenderType.INTEGER);
        Scoreboard customScoreboard = new Scoreboard();
        customScoreboard.addObjective(
                CUSTOM_OBJ, ObjectiveCriteria.DUMMY, Component.literal(CUSTOM_OBJ),
                ObjectiveCriteria.RenderType.INTEGER);

        CommandSourceStack customSource = new CommandSourceStack(
                CommandSource.NULL, Vec3.ZERO, Vec2.ZERO, level, 4, "q0396", Component.literal("q0396"), server, null) {
            @Override
            public Scoreboard getScoreboard() {
                return customScoreboard;
            }
        };
        CommandSourceStack vanillaSource = new CommandSourceStack(
                CommandSource.NULL, Vec3.ZERO, Vec2.ZERO, level, 4, "q0396v", Component.literal("q0396v"), server, null);

        CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
        dispatcher.register(LiteralArgumentBuilder.<CommandSourceStack>literal("q0396_cmd")
                .then(RequiredArgumentBuilder.<CommandSourceStack, String>argument("name", ObjectiveArgument.objective())
                        .executes(c -> {
                            Objective found = ObjectiveArgument.getObjective(c, "name");
                            JsonObject out = new JsonObject();
                            out.addProperty("found", found.getName());
                            out.addProperty("fromCustom", found.getScoreboard() == customScoreboard);
                            ctx.recordReturn("ObjectiveArgument.getObjective", out);
                            return 1;
                        })));

        try {
            runCmd(dispatcher, customSource, "custom_source_custom_obj", "q0396_cmd " + CUSTOM_OBJ, ctx);
            runCmd(dispatcher, customSource, "custom_source_server_obj", "q0396_cmd " + SERVER_OBJ, ctx);
            runCmd(dispatcher, vanillaSource, "vanilla_source_server_obj", "q0396_cmd " + SERVER_OBJ, ctx);
        } finally {
            serverScoreboard.removeObjective(serverObjective);
        }
    }

    private static void runCmd(CommandDispatcher<CommandSourceStack> dispatcher, CommandSourceStack source,
                               String caseName, String cmd, ScenarioContext ctx) {
        boolean threw = false;
        try {
            dispatcher.execute(cmd, source);
        } catch (CommandSyntaxException ex) {
            threw = true;
        }
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("threw", threw);
        ctx.recordReturn("ObjectiveArgument.status", out);
    }
}
