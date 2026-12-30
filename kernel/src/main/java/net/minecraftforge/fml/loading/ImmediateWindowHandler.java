package net.minecraftforge.fml.loading;

import net.minecraftforge.fml.loading.progress.ProgressMeter;
import net.minecraftforge.fml.loading.progress.StartupNotificationManager;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * Artynis Rotcennoc replacement #3/8 (fmlloader-1.20.1-47.4.32.jar):
 * Avoids ModLauncher SERVICE ModuleLayer lookup and fmlearlydisplay early GLFW window creation
 * (which would conflict with Fabric/vanilla Minecraft window creation), delegating window creation
 * directly to vanilla's callback and loadingOverlay to Forge's NoVizFallback.
 */
public class ImmediateWindowHandler {
    private static final Logger LOGGER = LogManager.getLogger();
    private static ProgressMeter earlyProgress;

    public ImmediateWindowHandler() {}

    public static void load(String launchTarget, String[] arguments) {
        LOGGER.info("ImmediateWindowHandler using no-early-window mode under Fabric (target={})", launchTarget);
        FMLLoader.progressWindowTick = () -> {};
        earlyProgress = StartupNotificationManager.addProgressBar("EARLY", 0);
        earlyProgress.label("Bootstrapping Minecraft");
    }

    public static long setupMinecraftWindow(
            IntSupplier width,
            IntSupplier height,
            Supplier<String> title,
            LongSupplier monitor
    ) {
        try {
            ClassLoader cl = ImmediateWindowHandler.class.getClassLoader();
            Class<?> glfw = Class.forName("org.lwjgl.glfw.GLFW", true, cl);
            Method createWindow = glfw.getMethod("glfwCreateWindow", int.class, int.class, CharSequence.class, long.class, long.class);
            Object handle = createWindow.invoke(null, width.getAsInt(), height.getAsInt(), title.get(), monitor.getAsLong(), 0L);
            return ((Long) handle).longValue();
        } catch (InvocationTargetException ite) {
            Throwable cause = ite.getTargetException() != null ? ite.getTargetException() : ite;
            if (cause instanceof RuntimeException re) {
                throw re;
            }
            if (cause instanceof Error err) {
                throw err;
            }
            throw new RuntimeException("Failed to create Minecraft GLFW window", cause);
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable t) {
            throw new RuntimeException("Failed to create Minecraft GLFW window", t);
        }
    }

    public static boolean positionWindow(
            Optional<Object> monitor,
            IntConsumer widthSetter,
            IntConsumer heightSetter,
            IntConsumer xSetter,
            IntConsumer ySetter
    ) {
        return false;
    }

    public static void updateFBSize(IntConsumer width, IntConsumer height) {}

    @SuppressWarnings("unchecked")
    public static <T> Supplier<T> loadingOverlay(
            Supplier<?> mc,
            Supplier<?> ri,
            Consumer<Optional<Throwable>> ex,
            boolean fade
    ) {
        if (earlyProgress != null) {
            earlyProgress.complete();
        }
        try {
            ClassLoader cl = ImmediateWindowHandler.class.getClassLoader();
            Class<?> noViz = Class.forName("net.minecraftforge.client.loading.NoVizFallback", true, cl);
            Method m = noViz.getMethod("loadingOverlay", Supplier.class, Supplier.class, Consumer.class, boolean.class);
            return (Supplier<T>) m.invoke(null, mc, ri, ex, fade);
        } catch (InvocationTargetException ite) {
            Throwable cause = ite.getTargetException() != null ? ite.getTargetException() : ite;
            if (cause instanceof RuntimeException re) {
                throw re;
            }
            if (cause instanceof Error err) {
                throw err;
            }
            throw new RuntimeException("Failed to create Forge NoVizFallback loadingOverlay", cause);
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable t) {
            throw new RuntimeException("Failed to create Forge NoVizFallback loadingOverlay", t);
        }
    }

    public static void acceptGameLayer(ModuleLayer layer) {}

    public static void renderTick() {}

    public static String getGLVersion() {
        return "3.2";
    }

    public static void updateProgress(String message) {
        if (earlyProgress != null) {
            earlyProgress.label(message);
        }
    }
}
