package io.github.lijiahua1024.rotcennoc.compatrunner.fabric;

import io.github.lijiahua1024.rotcennoc.compatrunner.ScriptRunner;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;

public final class FabricRunnerMod implements ModInitializer {
    @Override
    public void onInitialize() {
        ServerTickEvents.END_SERVER_TICK.register(ScriptRunner::onServerTick);
    }
}
