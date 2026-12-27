package net.minecraftforge.fml;

import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.config.IConfigEvent;

import java.util.ServiceLoader;
import java.util.function.Supplier;

/**
 * Artynis Rotcennoc replacement #5/8 (fmlcore-1.20.1-47.4.32.jar):
 * Loads IBindingsProvider (ForgeBindings) via KnotClassLoader instead of FMLLoader.getGameLayer().
 */
public class Bindings {
    private static final IBindingsProvider PROVIDER = ServiceLoader
            .load(IBindingsProvider.class, Bindings.class.getClassLoader())
            .findFirst()
            .orElseThrow(() -> new IllegalStateException("Could not find bindings provider"));

    private Bindings() {}

    public static Supplier<IEventBus> getForgeBus() {
        return PROVIDER.getForgeBusSupplier();
    }

    public static Supplier<I18NParser> getMessageParser() {
        return PROVIDER.getMessageParser();
    }

    public static Supplier<IConfigEvent.ConfigConfig> getConfigConfiguration() {
        return PROVIDER.getConfigConfiguration();
    }
}
