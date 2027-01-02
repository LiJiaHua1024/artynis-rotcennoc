package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.ParseResults;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import io.github.lijiahua1024.rotcennoc.testmod.TestHooks;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.advancements.Advancement;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

/**
 * Q0397: {@code net/minecraft/commands/arguments/ResourceLocationArgument#m_106987_} (getAdvancement).
 *
 * <p>Covers {@code patches/net/minecraft/commands/arguments/ResourceLocationArgument.java.patch#1.1}:
 * calls {@code source.getAdvancement(id)} instead of {@code source.getServer().getAdvancements().getAdvancement(id)}.
 */
public final class Q0397Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0397";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
        final String[] lastId = new String[]{""};
        dispatcher.register(Commands.literal("q0397")
                .then(Commands.argument("advancement", ResourceLocationArgument.id())
                        .executes(cmdCtx -> {
                            Advancement adv = ResourceLocationArgument.getAdvancement(cmdCtx, "advancement");
                            lastId[0] = adv.getId().toString();
                            return 1;
                        })));

        final String[] currentCase = new String[]{""};
        try (QuestionArena.TestHookScope hooks = QuestionArena.testHooks(ctx, () -> currentCase[0])) {
            CommandSourceStack customSource = new CustomAdvancementSource(server, level);

            currentCase[0] = "known_advancement";
            runCmd(ctx, currentCase[0], dispatcher, customSource, "q0397 minecraft:story/root", lastId);

            currentCase[0] = "unknown_advancement";
            runCmd(ctx, currentCase[0], dispatcher, customSource, "q0397 minecraft:does_not_exist", lastId);
        }
    }

    private static void runCmd(ScenarioContext ctx, String caseName,
                               CommandDispatcher<CommandSourceStack> dispatcher,
                               CommandSourceStack source, String input, String[] lastId) {
        lastId[0] = "";
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        try {
            ParseResults<CommandSourceStack> parsed = dispatcher.parse(input, source);
            int res = dispatcher.execute(parsed);
            out.addProperty("ok", true);
            out.addProperty("result", res);
            out.addProperty("advancementId", lastId[0]);
        } catch (CommandSyntaxException e) {
            out.addProperty("ok", false);
        }
        ctx.recordReturn("ResourceLocationArgument.getAdvancement", out);
    }

    private static final class CustomAdvancementSource extends CommandSourceStack {
        CustomAdvancementSource(MinecraftServer server, ServerLevel level) {
            super(CommandSource.NULL, Vec3.ZERO, Vec2.ZERO, level, 2, "q0397", Component.literal("q0397"), server, null);
        }

        @Override
        public Advancement getAdvancement(ResourceLocation id) {
            TestHooks.emit("Q0397.getAdvancement", "id", id.toString());
            return super.getAdvancement(id);
        }
    }
}
