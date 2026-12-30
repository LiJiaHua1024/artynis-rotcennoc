package io.github.lijiahua1024.rotcennoc.compatrunner.forge;

import io.github.lijiahua1024.rotcennoc.compatrunner.ScriptRunner;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.fml.common.Mod;

@Mod("artynis_compat_runner")
public final class ForgeRunnerMod {
    public ForgeRunnerMod() {
        MinecraftForge.EVENT_BUS.addListener(this::onTick);
    }

    private void onTick(TickEvent.ServerTickEvent event) {
        if (event.phase == TickEvent.Phase.END) {
            ScriptRunner.onServerTick(event.getServer());
        }
    }
}
