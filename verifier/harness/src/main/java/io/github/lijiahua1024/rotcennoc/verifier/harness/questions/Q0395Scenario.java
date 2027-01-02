package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.ParseResults;
import com.mojang.brigadier.suggestion.Suggestion;
import com.mojang.brigadier.suggestion.Suggestions;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.ObjectiveArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.scores.criteria.ObjectiveCriteria;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Q0395: {@code net/minecraft/commands/arguments/ObjectiveArgument#listSuggestions}.
 *
 * <p>Covers {@code ObjectiveArgument.java.patch#2.1}: using
 * {@code commandsourcestack.getScoreboard().getObjectiveNames()} instead of
 * {@code commandsourcestack.getServer().getScoreboard().getObjectiveNames()}.
 */
public final class Q0395Scenario implements QuestionScenario {
    private static final String SERVER_OBJ = "q0395_server_obj";
    private static final String CUSTOM_OBJ = "q0395_custom_obj";

    @Override
    public String questionId() {
        return "Q0395";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
        dispatcher.register(Commands.literal("q0395")
                .then(Commands.argument("objective", ObjectiveArgument.objective())));

        Scoreboard serverBoard = server.getScoreboard();
        boolean addedServerObj = false;
        Objective serverObj = serverBoard.getObjective(SERVER_OBJ);
        if (serverObj == null) {
            serverObj = serverBoard.addObjective(
                    SERVER_OBJ, ObjectiveCriteria.DUMMY, Component.literal(SERVER_OBJ), ObjectiveCriteria.RenderType.INTEGER);
            addedServerObj = true;
        }

        try {
            // Case 1: Custom CommandSourceStack overriding IForgeCommandSourceStack#getScoreboard().
            // Forge returns CUSTOM_OBJ; reverting #2.1 calls getServer().getScoreboard() and returns SERVER_OBJ.
            CommandSourceStack customSource = new CustomScoreboardSource(server, level);
            recordSuggestions(ctx, "custom_scoreboard_override", dispatcher, customSource, "q0395 ");

            // Case 2: Standard server CommandSourceStack (default getScoreboard() delegates to server).
            CommandSourceStack defaultSource = server.createCommandSourceStack();
            recordSuggestions(ctx, "default_server_source", dispatcher, defaultSource, "q0395 ");
        } finally {
            if (addedServerObj && serverObj != null) {
                serverBoard.removeObjective(serverObj);
            }
        }
    }

    private static void recordSuggestions(ScenarioContext ctx, String caseName,
                                          CommandDispatcher<CommandSourceStack> dispatcher,
                                          CommandSourceStack source, String input) {
        ParseResults<CommandSourceStack> parsed = dispatcher.parse(input, source);
        Suggestions suggestions = dispatcher.getCompletionSuggestions(parsed).join();
        List<String> texts = new ArrayList<>();
        for (Suggestion s : suggestions.getList()) {
            texts.add(s.getText());
        }
        Collections.sort(texts);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("hasCustomObj", texts.contains(CUSTOM_OBJ));
        out.addProperty("hasServerObj", texts.contains(SERVER_OBJ));
        JsonArray arr = new JsonArray();
        for (String t : texts) {
            arr.add(t);
        }
        out.add("suggestions", arr);
        ctx.recordReturn("ObjectiveArgument.listSuggestions", out);
    }

    private static final class CustomScoreboardSource extends CommandSourceStack {
        CustomScoreboardSource(MinecraftServer server, ServerLevel level) {
            super(CommandSource.NULL, Vec3.ZERO, Vec2.ZERO, level, 2, "q0395", Component.literal("q0395"), server, null);
        }

        @Override
        public Scoreboard getScoreboard() {
            Scoreboard sb = new Scoreboard();
            sb.addObjective(CUSTOM_OBJ, ObjectiveCriteria.DUMMY, Component.literal(CUSTOM_OBJ),
                    ObjectiveCriteria.RenderType.INTEGER);
            return sb;
        }
    }
}
