package io.github.lijiahua1024.rotcennoc.kernel.bridge;

import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.packs.repository.PackRepository;
import net.minecraft.server.packs.resources.ReloadableResourceManager;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.fml.ModLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Client-only bridge methods invoked by MinecraftMixin in patches/ (isolated from ArtynisForgeBootstrap
 * so dedicated server JVMs never link client-only Minecraft classes).
 */
public final class ArtynisClientForgeBootstrap {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis-forge-client-bootstrap");
    private static final AtomicBoolean CLIENT_MOD_LOADING_COMPLETED = new AtomicBoolean(false);

    private ArtynisClientForgeBootstrap() {}

    public static void beginClientModLoading(
            Minecraft minecraft,
            PackRepository packRepository,
            ReloadableResourceManager resourceManager
    ) {
        if (!KernelConfig.isEnabled()) return;
        ArtynisForgeBootstrap.lockRegistriesForForgeInit();
        ArtynisForgeBootstrap.setDeferClientRegistryFreeze(true);
        LOGGER.info("Starting Forge ClientModLoader.begin()");
        ArtynisForgeBootstrap.invokeStatic(
                "net.minecraftforge.client.loading.ClientModLoader",
                "begin",
                new Class<?>[]{Minecraft.class, PackRepository.class, ReloadableResourceManager.class},
                minecraft, packRepository, resourceManager
        );
        LOGGER.info("Completed Forge ClientModLoader.begin()");
        ArtynisForgeBootstrap.syncDataPackRegistriesWithFabric();
    }

    public static void postRegisterRenderLevelStageEvent() {
        if (!KernelConfig.isEnabled()) return;
        try {
            ClassLoader cl = ArtynisClientForgeBootstrap.class.getClassLoader();
            Class<?> evtClass = Class.forName(
                    "net.minecraftforge.client.event.RenderLevelStageEvent$RegisterStageEvent", true, cl
            );
            Event event = (Event) evtClass.getConstructor().newInstance();
            Method postEvent = ModLoader.class.getMethod("postEvent", Event.class);
            postEvent.invoke(ModLoader.get(), event);
        } catch (InvocationTargetException ite) {
            throw ArtynisForgeBootstrap.unwrap(ite.getCause());
        } catch (Throwable t) {
            throw new RuntimeException("Failed to post RenderLevelStageEvent.RegisterStageEvent", t);
        }
    }

    public static void onRegisterParticleProviders(ParticleEngine particleEngine) {
        if (!KernelConfig.isEnabled()) return;
        ArtynisForgeBootstrap.invokeStatic(
                "net.minecraftforge.client.ForgeHooksClient",
                "onRegisterParticleProviders",
                new Class<?>[]{ParticleEngine.class},
                particleEngine
        );
    }

    public static void initClientHooks(Minecraft minecraft, ReloadableResourceManager resourceManager) {
        if (!KernelConfig.isEnabled()) return;
        ArtynisForgeBootstrap.invokeStatic(
                "net.minecraftforge.client.ForgeHooksClient",
                "initClientHooks",
                new Class<?>[]{Minecraft.class, ReloadableResourceManager.class},
                minecraft, resourceManager
        );
    }

    /**
     * Invoked at Minecraft.onGameLoadFinished() TAIL after ClientModLoader's initial resource reload
     * has finished LOAD + COMPLETE + GameData.freezeData().
     */
    public static void completeClientModLoading(Minecraft minecraft, Runnable freezeBuiltInRegistries) {
        if (!KernelConfig.isEnabled()) return;
        if (!CLIENT_MOD_LOADING_COMPLETED.compareAndSet(false, true)) {
            return;
        }
        ArtynisForgeBootstrap.setDeferClientRegistryFreeze(false);
        Boolean hasErrors = (Boolean) ArtynisForgeBootstrap.invokeStatic(
                "net.minecraftforge.client.loading.ClientModLoader",
                "completeModLoading"
        );
        LOGGER.info("Completed Forge ClientModLoader.completeModLoading() (hasErrors={})", hasErrors);
        ArtynisForgeBootstrap.syncDataPackRegistriesWithFabric();
        freezeBuiltInRegistries.run();
        ArtynisForgeBootstrap.validateBuiltInRegistries(BuiltInRegistries.REGISTRY);
        CreativeModeTabs.validate();
        LOGGER.info("Finalized deferred BuiltInRegistries.freeze() after Forge client mod loading");
        if (Boolean.getBoolean("artynis.test.bootExit")) {
            if (Boolean.TRUE.equals(hasErrors)) {
                throw new IllegalStateException("Forge ClientModLoader reported loading errors during boot check");
            }
            LOGGER.info("artynis.test.bootExit=true: scheduling clean Minecraft.stop() after Forge client boot");
            minecraft.execute(minecraft::stop);
        }
    }
}
