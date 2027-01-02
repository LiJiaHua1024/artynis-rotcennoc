package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.commands.Commands;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.ReloadableServerResources;
import net.minecraft.server.level.ServerLevel;
import net.minecraftforge.event.TagsUpdatedEvent;

/**
 * Q0533: {@code net/minecraft/server/ReloadableServerResources#m_206868_} (updateRegistryTags).
 *
 * <p>Covers {@code patches/net/minecraft/server/ReloadableServerResources.java.patch#4.1}:
 * {@code MinecraftForge.EVENT_BUS.post(new TagsUpdatedEvent(registryAccess, false, false))}.
 */
public final class Q0533Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0533";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        final int[] count = new int[]{0};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((TagsUpdatedEvent event) -> {
                count[0]++;
                JsonObject ev = new JsonObject();
                ev.addProperty("updateCause", event.getUpdateCause().name());
                ev.addProperty("shouldUpdateStaticData", event.shouldUpdateStaticData());
                ev.addProperty("sameRegistryAccess", event.getRegistryAccess() == server.registryAccess());
                ctx.recordEvent("TagsUpdatedEvent", ev);
            });

            ReloadableServerResources resources = new ReloadableServerResources(
                    server.registryAccess(),
                    level.enabledFeatures(),
                    Commands.CommandSelection.DEDICATED,
                    2
            );
            resources.updateRegistryTags(server.registryAccess());
        }

        JsonObject out = new JsonObject();
        out.addProperty("eventCount", count[0]);
        ctx.recordReturn("ReloadableServerResources.updateRegistryTags", out);
    }
}
