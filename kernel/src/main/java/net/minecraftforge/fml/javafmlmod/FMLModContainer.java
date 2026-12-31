package net.minecraftforge.fml.javafmlmod;

import net.minecraftforge.eventbus.EventBusErrorMessage;
import net.minecraftforge.eventbus.api.BusBuilder;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.eventbus.api.IEventListener;
import net.minecraftforge.fml.ModContainer;
import net.minecraftforge.fml.ModLoadingException;
import net.minecraftforge.fml.ModLoadingStage;
import net.minecraftforge.fml.event.IModBusEvent;
import net.minecraftforge.forgespi.language.IModInfo;
import net.minecraftforge.forgespi.language.ModFileScanData;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.apache.logging.log4j.Marker;
import org.apache.logging.log4j.MarkerManager;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.util.Objects;
import java.util.Optional;

/**
 * Artynis Rotcennoc replacement #7/8 (javafmllanguage-1.20.1-47.4.32.jar):
 * Identical to Forge's FMLModContainer except loads the @Mod class via KnotClassLoader
 * instead of gameLayer.findModule(info.getOwningFile().moduleName()).
 */
public class FMLModContainer extends ModContainer {
    private static final Logger LOGGER = LogManager.getLogger();
    private static final Marker LOADING = MarkerManager.getMarker("LOADING");
    private final ModFileScanData scanResults;
    private final IEventBus eventBus;
    private volatile Object modInstance;
    private final Class<?> modClass;
    private final FMLJavaModLoadingContext context;

    public FMLModContainer(IModInfo info, String className, ModFileScanData modFileScanResults, ModuleLayer gameLayer) {
        super(info);
        this.context = new FMLJavaModLoadingContext(this);
        LOGGER.debug(LOADING, "Creating FMLModContainer instance for {}", className);
        this.scanResults = modFileScanResults;
        this.activityMap.put(ModLoadingStage.CONSTRUCT, this::constructMod);
        this.eventBus = BusBuilder.builder()
                .setExceptionHandler(this::onEventFailed)
                .setTrackPhases(false)
                .markerType(IModBusEvent.class)
                .useModLauncher()
                .build();
        this.configHandler = Optional.of(ce -> this.eventBus.post(ce.self()));
        this.contextExtension = () -> this.context;
        try {
            ClassLoader cl = FMLModContainer.class.getClassLoader();
            if (cl == null) {
                cl = Thread.currentThread().getContextClassLoader();
            }
            this.modClass = Class.forName(className, false, cl);
            LOGGER.trace(LOADING, "Loaded modclass {} with {}", this.modClass.getName(), this.modClass.getClassLoader());
        } catch (Throwable e) {
            LOGGER.error(LOADING, "Failed to load class {}", className, e);
            throw new ModLoadingException(info, ModLoadingStage.CONSTRUCT, "fml.modloading.failedtoloadmodclass", e);
        }
    }

    private void onEventFailed(IEventBus iEventBus, Event event, IEventListener[] iEventListeners, int i, Throwable throwable) {
        LOGGER.error(new EventBusErrorMessage(event, i, iEventListeners, throwable));
    }

    private void constructMod() {
        try {
            LOGGER.trace(LOADING, "Loading mod instance {} of type {}", getModId(), modClass.getName());
            Constructor<?> constructor;
            try {
                constructor = modClass.getDeclaredConstructor(context.getClass());
            } catch (NoSuchMethodException | SecurityException exception) {
                constructor = modClass.getDeclaredConstructor();
            }
            this.modInstance = constructor.getParameterCount() == 0
                    ? constructor.newInstance()
                    : constructor.newInstance(context);
            LOGGER.trace(LOADING, "Loaded mod instance {} of type {}", getModId(), modClass.getName());
        } catch (Throwable e) {
            if (e instanceof InvocationTargetException ite) {
                e = Objects.requireNonNullElse(ite.getCause(), e);
            }
            LOGGER.error(LOADING, "Failed to create mod instance. ModID: {}, class {}", getModId(), modClass.getName(), e);
            throw new ModLoadingException(modInfo, ModLoadingStage.CONSTRUCT, "fml.modloading.failedtoloadmod", e, modClass);
        }
        try {
            LOGGER.trace(LOADING, "Injecting Automatic event subscribers for {}", getModId());
            AutomaticEventSubscriber.inject(this, this.scanResults, this.modClass.getClassLoader());
            LOGGER.trace(LOADING, "Completed Automatic event subscribers for {}", getModId());
        } catch (Throwable e) {
            LOGGER.error(LOADING, "Failed to register automatic subscribers. ModID: {}, class {}", getModId(), modClass.getName(), e);
            throw new ModLoadingException(modInfo, ModLoadingStage.CONSTRUCT, "fml.modloading.failedtoloadmod", e, modClass);
        }
    }

    @Override
    public boolean matches(Object mod) {
        return mod == modInstance;
    }

    @Override
    public Object getMod() {
        return modInstance;
    }

    public IEventBus getEventBus() {
        return this.eventBus;
    }

    @Override
    protected <T extends Event & IModBusEvent> void acceptEvent(T e) {
        try {
            LOGGER.trace(LOADING, "Firing event for modid {} : {}", getModId(), e);
            if ("forge".equals(getModId())
                    && io.github.lijiahua1024.rotcennoc.kernel.bridge.ArtynisForgeBootstrap
                            .postForgeContainerModBusEvent(this.modInstance, this.eventBus, e)) {
                LOGGER.trace(LOADING, "Posted D27-filtered event for modid forge : {}", e);
                return;
            }
            this.eventBus.post(e);
            LOGGER.trace(LOADING, "Fired event for modid {} : {}", getModId(), e);
        } catch (Throwable t) {
            LOGGER.error(LOADING, "Caught exception during event {} dispatch for modid {}", e, getModId(), t);
            throw new ModLoadingException(modInfo, modLoadingStage, "fml.modloading.errorduringevent", t);
        }
    }
}
