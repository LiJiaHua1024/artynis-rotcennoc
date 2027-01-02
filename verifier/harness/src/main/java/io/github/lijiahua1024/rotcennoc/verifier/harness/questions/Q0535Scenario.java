package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.commands.Commands;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.ReloadableServerResources;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import net.minecraft.server.packs.resources.PreparableReloadListener;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraftforge.event.AddReloadListenerEvent;

import java.util.List;

/**
 * Q0535: {@code net/minecraft/server/ReloadableServerResources#m_247740_} (loadResources).
 *
 * <p>Covers {@code patches/net/minecraft/server/ReloadableServerResources.java.patch#3.1}:
 * invoking {@code ForgeEventFactory.onResourceReload} and running returned reload listeners.
 */
public final class Q0535Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0535";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        final boolean[] eventFired = new boolean[]{false};
        final boolean[] listenerRan = new boolean[]{false};
        final int[] listenerCountBefore = new int[]{0};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((AddReloadListenerEvent event) -> {
                eventFired[0] = true;
                listenerCountBefore[0] = event.getListeners().size();
                PreparableReloadListener probe = (ResourceManagerReloadListener) rm -> listenerRan[0] = true;
                event.addListener(probe);
            });

            MultiPackResourceManager emptyResources = new MultiPackResourceManager(PackType.SERVER_DATA, List.of());
            try {
                ReloadableServerResources loaded = ReloadableServerResources.loadResources(
                        emptyResources,
                        server.registryAccess(),
                        server.getWorldData().enabledFeatures(),
                        Commands.CommandSelection.DEDICATED,
                        2,
                        Runnable::run,
                        Runnable::run
                ).join();

                JsonObject out = new JsonObject();
                out.addProperty("eventFired", eventFired[0]);
                out.addProperty("listenerRan", listenerRan[0]);
                out.addProperty("listenerCountBefore", listenerCountBefore[0]);
                out.addProperty("hasConditionContext", loaded.getConditionContext() != null);
                ctx.recordReturn("ReloadableServerResources.loadResources", out);
            } finally {
                emptyResources.close();
            }
        }
    }
}
