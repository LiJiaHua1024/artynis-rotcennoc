package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagEntry;
import net.minecraft.tags.TagLoader;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Q0656: {@code net/minecraft/tags/TagLoader#m_203898_} (build).
 *
 * <p>Covers {@code patches/net/minecraft/tags/TagLoader.java.patch#3.1}:
 * joins missing tag references with {@code ", \n\t"} instead of {@code ", "} in the error log.
 */
public final class Q0656Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0656";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        TagLoader<Object> loader = new TagLoader<>(id -> Optional.empty(), "tags/q0656");
        ResourceLocation tagId = new ResourceLocation("rotcennoc_testmod", "q0656_missing_tag");
        List<TagLoader.EntryWithSource> entries = List.of(
                new TagLoader.EntryWithSource(TagEntry.element(new ResourceLocation("rotcennoc_testmod", "missing_a")), "q0656_pack"),
                new TagLoader.EntryWithSource(TagEntry.element(new ResourceLocation("rotcennoc_testmod", "missing_b")), "q0656_pack")
        );
        Map<ResourceLocation, Collection<Object>> built = loader.build(Map.of(tagId, entries));

        JsonObject out = new JsonObject();
        out.addProperty("builtSize", built.size());
        ctx.recordReturn("TagLoader.build", out);
    }
}
