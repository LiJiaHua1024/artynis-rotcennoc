package net.minecraftforge.fml.mclanguageprovider;

import net.minecraftforge.forgespi.language.ILifecycleEvent;
import net.minecraftforge.forgespi.language.IModInfo;
import net.minecraftforge.forgespi.language.IModLanguageProvider;
import net.minecraftforge.forgespi.language.ModFileScanData;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.reflect.InvocationTargetException;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Artynis Rotcennoc replacement #8/8 (mclanguage-1.20.1-47.4.32.jar):
 * Identical to Forge's MinecraftModLanguageProvider except MinecraftModTarget loads
 * MinecraftModContainer via KnotClassLoader instead of gameLayer.findModule(...).
 */
public class MinecraftModLanguageProvider implements IModLanguageProvider {
    private static final Logger LOGGER = LogManager.getLogger();

    @Override
    public String name() {
        return "minecraft";
    }

    @Override
    public Consumer<ModFileScanData> getFileVisitor() {
        return sd -> sd.addLanguageLoader(Map.of("minecraft", new MinecraftModTarget()));
    }

    @Override
    public <R extends ILifecycleEvent<R>> void consumeLifecycleEvent(Supplier<R> consumeEvent) {}

    public static class MinecraftModTarget implements IModLanguageLoader {
        @SuppressWarnings("unchecked")
        @Override
        public <T> T loadMod(IModInfo info, ModFileScanData modFileScanResults, ModuleLayer gameLayer) {
            try {
                ClassLoader cl = MinecraftModLanguageProvider.class.getClassLoader();
                if (cl == null) {
                    cl = Thread.currentThread().getContextClassLoader();
                }
                Class<?> mcModClass = Class.forName(
                        "net.minecraftforge.fml.mclanguageprovider.MinecraftModContainer", true, cl
                );
                return (T) mcModClass.getConstructor(IModInfo.class).newInstance(info);
            } catch (InstantiationException | IllegalAccessException | NoSuchMethodException
                     | InvocationTargetException | ClassNotFoundException e) {
                LOGGER.fatal("Unable to load MinecraftModContainer, wut?", e);
                throw new RuntimeException(e);
            }
        }
    }
}
