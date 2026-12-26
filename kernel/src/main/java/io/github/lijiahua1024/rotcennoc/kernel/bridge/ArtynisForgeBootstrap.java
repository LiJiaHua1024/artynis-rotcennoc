package io.github.lijiahua1024.rotcennoc.kernel.bridge;

import com.google.gson.JsonElement;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.minecraft.world.level.storage.loot.LootDataType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Common & dedicated-server bridge methods invoked by hand-written conflict patches in patches/
 * (preserves D15 module boundary: patches/ depends only on :kernel, not on forge-universal).
 */
public final class ArtynisForgeBootstrap {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis-forge-bootstrap");

    private static final AtomicBoolean UNLOCKED_FOR_FABRIC_INIT = new AtomicBoolean(false);
    private static volatile boolean deferClientRegistryFreeze = false;
    private static volatile Class<?> namespacedWrapperClass;
    private static volatile Field namespacedWrapperLockedField;
    private static volatile Method readAdditionalLevelSaveDataMethod;
    private static volatile Method lootDataTypeDeserializeMethod;

    private ArtynisForgeBootstrap() {}

    public static boolean shouldDeferClientRegistryFreeze() {
        return deferClientRegistryFreeze;
    }

    public static void setDeferClientRegistryFreeze(boolean defer) {
        deferClientRegistryFreeze = defer;
    }

    /**
     * Called at Bootstrap.bootStrap() TAIL (after Forge GameData.vanillaSnapshot() locks the 27
     * NamespacedWrapper registries) so Fabric mod initializers can register entries into BuiltInRegistries
     * before Forge mod loading begins.
     */
    public static void unlockRegistriesForFabricInit() {
        if (!KernelConfig.isEnabled()) return;
        if (!UNLOCKED_FOR_FABRIC_INIT.compareAndSet(false, true)) return;
        int count = setNamespacedWrapperLocked(false);
        LOGGER.info("Unlocked {} Forge NamespacedWrapper registries for Fabric mod initialization", count);
    }

    /**
     * Re-locks Forge NamespacedWrapper registries right before Forge mod loading runs
     * (GameData.unfreezeData() / RegisterEvent then manages Forge registration normally).
     */
    public static void lockRegistriesForForgeInit() {
        if (!KernelConfig.isEnabled()) return;
        int count = setNamespacedWrapperLocked(true);
        LOGGER.info("Re-locked {} Forge NamespacedWrapper registries before Forge mod loading", count);
    }

    private static int setNamespacedWrapperLocked(boolean locked) {
        try {
            Class<?> wrapperClass = namespacedWrapperClass;
            Field lockedField = namespacedWrapperLockedField;
            if (wrapperClass == null || lockedField == null) {
                ClassLoader cl = ArtynisForgeBootstrap.class.getClassLoader();
                wrapperClass = Class.forName("net.minecraftforge.registries.NamespacedWrapper", false, cl);
                lockedField = wrapperClass.getDeclaredField("locked");
                lockedField.setAccessible(true);
                namespacedWrapperClass = wrapperClass;
                namespacedWrapperLockedField = lockedField;
            }
            int updated = 0;
            for (Registry<?> registry : BuiltInRegistries.REGISTRY) {
                if (wrapperClass.isInstance(registry)) {
                    lockedField.setBoolean(registry, locked);
                    updated++;
                }
            }
            return updated;
        } catch (Throwable t) {
            throw new RuntimeException("Failed to set NamespacedWrapper.locked=" + locked, t);
        }
    }

    /**
     * Invoked from MainMixin right after Util.startTimerHackThread() (strictly after Fabric's Hooks.startServer).
     */
    public static void loadServerMods(String[] args) {
        if (!KernelConfig.isEnabled()) return;
        if (args != null) {
            for (String arg : args) {
                if ("--initSettings".equals(arg)) {
                    LOGGER.info("Skipping Forge ServerModLoader.load() due to --initSettings");
                    return;
                }
            }
        }
        lockRegistriesForForgeInit();
        LOGGER.info("Starting Forge ServerModLoader.load()");
        invokeStatic("net.minecraftforge.server.loading.ServerModLoader", "load");
        LOGGER.info("Completed Forge ServerModLoader.load()");
    }

    /**
     * Invoked from MainMixin right after LevelStorageSource.validateAndCreateAccess() creates LevelStorageAccess.
     */
    public static LevelStorageSource.LevelStorageAccess readAdditionalLevelSaveData(
            LevelStorageSource.LevelStorageAccess access
    ) {
        if (!KernelConfig.isEnabled() || access == null) {
            return access;
        }
        try {
            Method m = readAdditionalLevelSaveDataMethod;
            if (m == null) {
                m = LevelStorageSource.LevelStorageAccess.class.getMethod("readAdditionalLevelSaveData");
                readAdditionalLevelSaveDataMethod = m;
            }
            m.invoke(access);
            return access;
        } catch (InvocationTargetException ite) {
            throw unwrap(ite.getCause());
        } catch (Throwable t) {
            throw new RuntimeException("Failed to invoke LevelStorageAccess.readAdditionalLevelSaveData()", t);
        }
    }

    /**
     * Backward-compatible vanilla 2-arg LootDataType.deserialize(ResourceLocation, JsonElement) bridge
     * delegating to Forge's 3-arg deserialize(ResourceLocation, JsonElement, ResourceManager).
     */
    public static Optional<?> deserializeLootDataType(
            LootDataType<?> lootDataType, ResourceLocation id, JsonElement json
    ) {
        try {
            Method m = lootDataTypeDeserializeMethod;
            if (m == null) {
                m = LootDataType.class.getMethod("deserialize", ResourceLocation.class, JsonElement.class, ResourceManager.class);
                lootDataTypeDeserializeMethod = m;
            }
            return (Optional<?>) m.invoke(lootDataType, id, json, null);
        } catch (InvocationTargetException ite) {
            throw unwrap(ite.getCause());
        } catch (Throwable t) {
            throw new RuntimeException("Failed to invoke LootDataType.deserialize(ResourceLocation, JsonElement, ResourceManager)", t);
        }
    }

    static Object invokeStatic(String className, String methodName, Class<?>[] paramTypes, Object... args) {
        try {
            ClassLoader cl = ArtynisForgeBootstrap.class.getClassLoader();
            Class<?> cls = Class.forName(className, true, cl);
            Method m = cls.getMethod(methodName, paramTypes);
            return m.invoke(null, args);
        } catch (InvocationTargetException ite) {
            throw unwrap(ite.getCause());
        } catch (Throwable t) {
            throw new RuntimeException("Failed to invoke " + className + "#" + methodName, t);
        }
    }

    static Object invokeStatic(String className, String methodName) {
        return invokeStatic(className, methodName, new Class<?>[0]);
    }

    static RuntimeException unwrap(Throwable cause) {
        if (cause instanceof Error e) throw e;
        if (cause instanceof RuntimeException re) return re;
        return new RuntimeException(cause);
    }
}
