package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagEntry;
import net.minecraft.tags.TagFile;

import java.util.List;

/**
 * Q0649: {@code net/minecraft/tags/TagFile#<init>(Ljava/util/List;Z)V}.
 *
 * <p>Covers {@code TagFile.java.patch#1.3}: Forge's 2-arg delegating constructor passing
 * {@code List.of()} for {@code remove}.
 */
public final class Q0649Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0649";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        TagEntry stone = TagEntry.element(new ResourceLocation("minecraft", "stone"));
        TagFile tagFile = new TagFile(List.of(stone), true);

        JsonObject out = new JsonObject();
        out.addProperty("entriesCount", tagFile.entries().size());
        out.addProperty("replace", tagFile.replace());
        out.addProperty("removeCount", tagFile.remove().size());
        ctx.recordReturn("TagFile.init", out);
    }
}
