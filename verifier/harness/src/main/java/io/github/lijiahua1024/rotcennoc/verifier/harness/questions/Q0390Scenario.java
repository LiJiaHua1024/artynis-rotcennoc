package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.ParseResults;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraftforge.event.CommandEvent;

/**
 * Q0390: {@code net/minecraft/commands/Commands#m_242674_} (performCommand).
 *
 * <p>Covers {@code Commands.java.patch#3.1}: posting {@link CommandEvent}, rethrowing
 * {@link Exception} or unchecked {@link Throwable} on cancel, returning {@code 1} when canceled
 * without exception, and executing {@code event.getParseResults()} otherwise.
 */
public final class Q0390Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0390";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        CommandSourceStack source = server.createCommandSourceStack().withSuppressedOutput();
        CommandDispatcher<CommandSourceStack> dispatcher = server.getCommands().getDispatcher();
        final String[] currentCase = new String[]{""};
        final String[] mode = new String[]{"allow"};

        try (QuestionArena.EventScope events = QuestionArena.events();
             QuestionArena.TestHookScope hooks = QuestionArena.testHooks(ctx, () -> currentCase[0])) {
            events.on((CommandEvent event) -> {
                String raw = event.getParseResults().getReader().getString();
                if (!raw.startsWith("rotcennoc_echo ")) {
                    return;
                }
                if ("modify".equals(mode[0])) {
                    event.setParseResults(dispatcher.parse("rotcennoc_echo replaced", source));
                } else if ("cancel_no_ex".equals(mode[0])) {
                    event.setCanceled(true);
                } else if ("cancel_checked_ex".equals(mode[0])) {
                    event.setException(new IllegalArgumentException("q0390_checked_boom"));
                    event.setCanceled(true);
                } else if ("cancel_error".equals(mode[0])) {
                    event.setException(new AssertionError("q0390_error_boom"));
                    event.setCanceled(true);
                }
                JsonObject data = new JsonObject();
                data.addProperty("case", currentCase[0]);
                data.addProperty("command", event.getParseResults().getReader().getString());
                data.addProperty("canceled", event.isCanceled());
                data.addProperty("hasException", event.getException() != null);
                ctx.recordEvent("CommandEvent", data);
            });

            runCase(server, dispatcher, source, ctx, currentCase, mode, "allow");
            runCase(server, dispatcher, source, ctx, currentCase, mode, "modify");
            runCase(server, dispatcher, source, ctx, currentCase, mode, "cancel_no_ex");
            runCase(server, dispatcher, source, ctx, currentCase, mode, "cancel_checked_ex");
            runCase(server, dispatcher, source, ctx, currentCase, mode, "cancel_error");
        }
    }

    private static void runCase(MinecraftServer server, CommandDispatcher<CommandSourceStack> dispatcher,
                                CommandSourceStack source, ScenarioContext ctx,
                                String[] currentCase, String[] mode, String caseName) {
        currentCase[0] = caseName;
        mode[0] = caseName;
        ParseResults<CommandSourceStack> parsed = dispatcher.parse("rotcennoc_echo hi", source);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        try {
            int ret = server.getCommands().performCommand(parsed, "rotcennoc_echo hi");
            out.addProperty("outcome", "ok");
            out.addProperty("returned", ret);
        } catch (Throwable t) {
            out.addProperty("outcome", "thrown:" + t.getClass().getSimpleName());
        }
        ctx.recordReturn("Commands.performCommand", out);
    }
}
