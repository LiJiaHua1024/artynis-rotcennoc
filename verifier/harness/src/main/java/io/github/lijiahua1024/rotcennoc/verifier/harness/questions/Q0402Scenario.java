package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.Suggestion;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.commands.arguments.selector.EntitySelector;
import net.minecraft.commands.arguments.selector.EntitySelectorParser;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraftforge.common.command.EntitySelectorManager;
import net.minecraftforge.common.command.IEntitySelectorType;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Q0402: {@code net/minecraft/commands/arguments/selector/EntitySelectorParser#fillSelectorSuggestions}.
 *
 * <p>Covers {@code EntitySelectorParser.java.patch#2.1}:
 * {@code EntitySelectorManager.fillSelectorSuggestions(builder);}.
 */
public final class Q0402Scenario implements QuestionScenario {
    private static final String CUSTOM_TOKEN = "q0402_probe";

    @Override
    public String questionId() {
        return "Q0402";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        // Idempotent registration (HashMap.put) so repeated daemon runs produce identical output.
        EntitySelectorManager.register(CUSTOM_TOKEN, new IEntitySelectorType() {
            @Override
            public EntitySelector build(EntitySelectorParser parser) {
                return null;
            }

            @Override
            public Component getSuggestionTooltip() {
                return Component.literal("q0402_tip");
            }
        });

        recordSuggestions(ctx, "empty_input", "");
        recordSuggestions(ctx, "at_prefix", "@");
    }

    private static void recordSuggestions(ScenarioContext ctx, String caseName, String input) {
        EntitySelectorParser parser = new EntitySelectorParser(new StringReader(input), true);
        try {
            parser.parse();
        } catch (CommandSyntaxException ignored) {
            // Expected on incomplete selector input; leaves parser.suggestions configured.
        }
        SuggestionsBuilder builder = new SuggestionsBuilder(input, 0);
        Suggestions suggestions = parser.fillSuggestions(builder, b -> {}).join();

        List<Suggestion> sorted = new ArrayList<>(suggestions.getList());
        sorted.sort(Comparator.comparing(Suggestion::getText));

        boolean foundCustom = false;
        JsonArray entries = new JsonArray();
        for (Suggestion s : sorted) {
            JsonObject item = new JsonObject();
            item.addProperty("text", s.getText());
            item.addProperty("tooltip", s.getTooltip() == null ? "" : s.getTooltip().getString());
            entries.add(item);
            if ("@q0402_probe".equals(s.getText())) {
                foundCustom = true;
            }
        }

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("foundCustom", foundCustom);
        out.add("suggestions", entries);
        ctx.recordReturn("EntitySelectorParser.fillSelectorSuggestions", out);
    }
}
