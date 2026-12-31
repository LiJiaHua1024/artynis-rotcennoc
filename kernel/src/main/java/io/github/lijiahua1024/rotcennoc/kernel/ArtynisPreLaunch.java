package io.github.lijiahua1024.rotcennoc.kernel;

import io.github.lijiahua1024.rotcennoc.kernel.fml.ArtynisFmlBootstrap;
import net.fabricmc.loader.api.entrypoint.PreLaunchEntrypoint;
import net.fabricmc.loader.impl.launch.FabricLauncherBase;

/**
 * PreLaunch entrypoint ensuring patch installation completed (fallback if no mixin config triggered early)
 * and executing Criterion 2 pre-Mixin bytecode verification when requested via system property.
 */
public final class ArtynisPreLaunch implements PreLaunchEntrypoint {
    @Override
    public void onPreLaunch() {
        ArtynisMixinErrorHandler.installTransformerWrapper(FabricLauncherBase.getLauncher().getTargetClassLoader());
        ArtynisPatchInstaller.installOnce("PreLaunchEntrypoint");
        ArtynisMixinErrorHandler.installTransformerWrapper(FabricLauncherBase.getLauncher().getTargetClassLoader());
        ArtynisPatchInstaller.adaptLateFabricMixins();
        ArtynisPatchInstaller.registerCompatMixins();
        ArtynisPatchInstaller.registerExternalModMixins();
        ArtynisPatchInstaller.invokeCompatPreLaunch();
        ArtynisFmlBootstrap.startBackgroundScan();
        ArtynisPatchInstaller.runOptionalBytecodeVerification();
        ArtynisPatchInstaller.runOptionalCrossRefVerification();
        ArtynisPatchInstaller.initializeFml();
    }
}
