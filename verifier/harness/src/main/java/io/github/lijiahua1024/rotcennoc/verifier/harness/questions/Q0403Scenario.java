package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import io.github.lijiahua1024.rotcennoc.testmod.TestHooks;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.commands.arguments.selector.EntitySelector;
import net.minecraft.commands.arguments.selector.EntitySelectorParser;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraftforge.common.command.EntitySelectorManager;
import net.minecraftforge.common.command.IEntitySelectorType;

/**
 * Q0403: {@code net/minecraft/commands/arguments/selector/EntitySelectorParser#m_121377_} (parse).
 *
 * <p>Covers {@code patches/net/minecraft/commands/arguments/selector/EntitySelectorParser.java.patch#1.1}:
 * delegates custom selector tokens to {@link EntitySelectorManager#parseSelector(EntitySelectorParser)}.
 */
public final class Q0403Scenario implements QuestionScenario {
    private static final String TOKEN = "q0403custom";

    @Override
    public String questionId() {
        return "Q0403";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        EntitySelectorManager.register(TOKEN, new IEntitySelectorType() {
            @Override
            public EntitySelector build(EntitySelectorParser parser) throws CommandSyntaxException {
                TestHooks.emit("Q0403.customSelector", "token", TOKEN);
                return new EntitySelectorParser(new StringReader("@e")).parse();
            }

            @Override
            public Component getSuggestionTooltip() {
                return Component.literal("Q0403 custom selector");
            }
        });

        final String[] currentCase = new String[]{""};
        try (QuestionArena.TestHookScope hooks = QuestionArena.testHooks(ctx, () -> currentCase[0])) {
            // Case 1: custom selector token -> Forge invokes registered handler, vanilla throws.
            currentCase[0] = "custom_selector";
            parseCase(ctx, currentCase[0], "@" + TOKEN);

            // Case 2: vanilla @e selector -> parseSelector returns null (false branch).
            currentCase[0] = "vanilla_all_entities";
            parseCase(ctx, currentCase[0], "@e");
        }
    }

    private static void parseCase(ScenarioContext ctx, String caseName, String input) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        try {
            EntitySelector sel = new EntitySelectorParser(new StringReader(input)).parse();
            out.addProperty("ok", true);
            out.addProperty("includesEntities", sel.includesEntities());
        } catch (CommandSyntaxException e) {
            out.addProperty("ok", false);
        }
        ctx.recordReturn("EntitySelectorParser.parse", out);
    }
}
