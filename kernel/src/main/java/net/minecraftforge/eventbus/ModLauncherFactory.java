package net.minecraftforge.eventbus;

import net.minecraftforge.eventbus.internal.Cache;
import org.objectweb.asm.tree.ClassNode;

import java.lang.reflect.Method;

/**
 * Artynis Rotcennoc replacement #1/8 (eventbus-6.2.33.jar):
 * Delegates listener wrapper generation directly to ClassLoaderFactory's in-memory ASMClassLoader
 * instead of enqueuing dynamic classes through ModLauncher's LaunchPluginHandler.
 * Keeps PENDING field intact for EventBus.clearInternalData() reflective cache clearing.
 */
public class ModLauncherFactory extends ClassLoaderFactory {
    private static final Cache<String, Method> PENDING = Cache.create();

    public ModLauncherFactory() {
        super();
    }

    @Override
    protected Class<?> createWrapper(Method callback) throws ClassNotFoundException {
        return super.createWrapper(callback);
    }

    public static boolean hasPendingWrapperClass(String name) {
        return PENDING.get(name) != null;
    }

    public static void processWrapperClass(String name, ClassNode node) {
        Method method = PENDING.get(name);
        if (method != null) {
            transformNode(name, method, node);
        }
    }
}
