package io.github.lijiahua1024.rotcennoc.kernel.bridge;

import com.google.gson.JsonElement;
import com.mojang.serialization.Codec;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import net.fabricmc.fabric.api.event.registry.DynamicRegistries;
import net.minecraft.Util;
import net.minecraft.core.DefaultedRegistry;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.RegistryDataLoader;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.minecraft.world.level.storage.loot.LootDataManager;
import net.minecraft.world.level.storage.loot.LootDataType;
import org.apache.commons.lang3.Validate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Common & dedicated-server bridge methods invoked by hand-written conflict patches in patches/
 * (preserves D15 module boundary: patches/ depends only on :kernel, not on forge-universal).
 */
public final class ArtynisForgeBootstrap {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis-forge-bootstrap");

    private static volatile boolean forgeModLoadingStarted = false;
    private static volatile boolean deferClientRegistryFreeze = false;
    private static volatile boolean forgeFluidTypesPreRegistered = false;
    private static volatile boolean forgeBuiltInsPreRegistered = false;
    private static volatile Class<?> namespacedWrapperClass;
    private static volatile Field namespacedWrapperLockedField;
    private static volatile Method readAdditionalLevelSaveDataMethod;
    private static volatile Method lootDataTypeDeserializeMethod;
    private static volatile MethodHandle lootDataManagerVanillaBodyHandle;
    private static final ThreadLocal<ResourceManager> CURRENT_LOOT_RESOURCE_MANAGER = new ThreadLocal<>();

    private static final String[] FORGE_DEFERRED_REGISTRY_FIELDS = {
            "DEFERRED_ENTITY_DATA_SERIALIZERS",
            "DEFERRED_GLOBAL_LOOT_MODIFIER_SERIALIZERS",
            "DEFERRED_BIOME_MODIFIER_SERIALIZERS",
            "DEFERRED_FLUID_TYPES",
            "DEFERRED_STRUCTURE_MODIFIER_SERIALIZERS",
            "DEFERRED_HOLDER_SET_TYPES",
            "DEFERRED_DISPLAY_CONTEXTS"
    };

    private static final String[] FORGE_MOD_DEFERRED_REGISTER_FIELDS = {
            "ATTRIBUTES",
            "COMMAND_ARGUMENT_TYPES",
            "BIOME_MODIFIER_SERIALIZERS",
            "STRUCTURE_MODIFIER_SERIALIZERS",
            "HOLDER_SET_TYPES",
            "VANILLA_FLUID_TYPES"
    };

    private ArtynisForgeBootstrap() {}

    public static boolean shouldDeferClientRegistryFreeze() {
        return deferClientRegistryFreeze;
    }

    public static void setDeferClientRegistryFreeze(boolean defer) {
        deferClientRegistryFreeze = defer;
    }

    /**
     * Called inside Bootstrap.bootStrap() right after Forge GameData.vanillaSnapshot() locks the
     * NamespacedWrapper registries so Fabric mod initializers can register entries into
     * BuiltInRegistries and read Forge's own built-in registries/entries (D27) before Forge mod
     * loading begins.
     */
    public static void unlockRegistriesForFabricInit() {
        if (!KernelConfig.isEnabled() || forgeModLoadingStarted) return;
        int count = setNamespacedWrapperLocked(false);
        preRegisterForgeBuiltInRegistries();
        int unlockedAfter = setNamespacedWrapperLocked(false);
        LOGGER.info("Unlocked {} Forge NamespacedWrapper registries ({} after D27 early registration) for Fabric mod initialization",
                count, unlockedAfter);
    }

    /**
     * Re-locks Forge NamespacedWrapper registries right before Forge mod loading runs
     * (GameData.unfreezeData() / RegisterEvent then manages Forge registration normally).
     */
    public static void lockRegistriesForForgeInit() {
        if (!KernelConfig.isEnabled()) return;
        forgeModLoadingStarted = true;
        int count = setNamespacedWrapperLocked(true);
        LOGGER.info("Re-locked {} Forge NamespacedWrapper registries before Forge mod loading", count);
    }

    /**
     * D27 early registration step 1 (called during BuiltInRegistries.createContents right after
     * SoundEvents and Fluids load and right before Blocks.<clinit>):
     * Creates Forge's forge:fluid_type registry and registers ForgeMod's vanilla FluidTypes
     * (minecraft:empty, minecraft:water, minecraft:lava) so IForgeFluid queries during Blocks.<clinit>
     * (e.g. BlockStateBase cache initialization) and Fabric mod init work directly through Forge's
     * real Fluid#getFluidType() with no FluidMixin workaround.
     */
    public static synchronized void preRegisterForgeFluidTypes() {
        if (!KernelConfig.isEnabled() || forgeFluidTypesPreRegistered) {
            return;
        }
        try {
            ClassLoader cl = ArtynisForgeBootstrap.class.getClassLoader();
            Class<?> forgeRegistriesCls = Class.forName("net.minecraftforge.registries.ForgeRegistries", true, cl);
            Field deferredFluidTypesField = forgeRegistriesCls.getDeclaredField("DEFERRED_FLUID_TYPES");
            deferredFluidTypesField.setAccessible(true);
            Object deferredFluidTypes = deferredFluidTypesField.get(null);
            boolean created = createDeferredRegistryEarly(deferredFluidTypes, cl);

            Class<?> forgeModCls = Class.forName("net.minecraftforge.common.ForgeMod", true, cl);
            Field vanillaFluidTypesField = forgeModCls.getDeclaredField("VANILLA_FLUID_TYPES");
            vanillaFluidTypesField.setAccessible(true);
            Object vanillaFluidTypes = vanillaFluidTypesField.get(null);
            int entries = populateDeferredRegisterEarly(vanillaFluidTypes, "forge", cl);

            forgeFluidTypesPreRegistered = true;
            LOGGER.info("D27 pre-registered forge:fluid_type (created={}) with {} vanilla FluidType entries before Blocks.<clinit>",
                    created, entries);
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable t) {
            throw new IllegalStateException("Failed to pre-register Forge vanilla FluidTypes (D27)", t);
        }
    }

    /**
     * D27 early registration step 2 (called right after GameData.vanillaSnapshot() and strictly
     * before Fabric mod initializers run):
     * Creates all remaining Forge built-in custom registries from ForgeRegistries.DEFERRED_* and
     * registers all remaining ForgeMod built-in entries (ATTRIBUTES, COMMAND_ARGUMENT_TYPES,
     * BIOME_MODIFIER_SERIALIZERS, STRUCTURE_MODIFIER_SERIALIZERS, HOLDER_SET_TYPES) while preserving
     * exact Forge registry IDs, RegistryObject identities, and RegisterEvent ordering.
     */
    public static synchronized void preRegisterForgeBuiltInRegistries() {
        if (!KernelConfig.isEnabled() || forgeBuiltInsPreRegistered) {
            return;
        }
        preRegisterForgeFluidTypes();
        try {
            ClassLoader cl = ArtynisForgeBootstrap.class.getClassLoader();
            Class<?> forgeRegistriesCls = Class.forName("net.minecraftforge.registries.ForgeRegistries", true, cl);
            int registriesCreated = 0;
            for (String fieldName : FORGE_DEFERRED_REGISTRY_FIELDS) {
                Field df = forgeRegistriesCls.getDeclaredField(fieldName);
                df.setAccessible(true);
                Object deferred = df.get(null);
                if (createDeferredRegistryEarly(deferred, cl)) {
                    registriesCreated++;
                }
            }

            Class<?> forgeModCls = Class.forName("net.minecraftforge.common.ForgeMod", true, cl);
            int entriesRegistered = 0;
            for (String fieldName : FORGE_MOD_DEFERRED_REGISTER_FIELDS) {
                Field f = forgeModCls.getDeclaredField(fieldName);
                f.setAccessible(true);
                Object deferred = f.get(null);
                entriesRegistered += populateDeferredRegisterEarly(deferred, "forge", cl);
            }

            forgeBuiltInsPreRegistered = true;
            LOGGER.info("D27 pre-registered {} Forge custom registries and {} ForgeMod built-in entries before Fabric mod init",
                    registriesCreated, entriesRegistered);
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable t) {
            throw new IllegalStateException("Failed to pre-register Forge built-in registries/entries (D27)", t);
        }
    }

    private static boolean createDeferredRegistryEarly(Object deferredRegister, ClassLoader cl) throws Throwable {
        Class<?> drCls = deferredRegister.getClass();
        Field factoryField = drCls.getDeclaredField("registryFactory");
        factoryField.setAccessible(true);
        Supplier<?> factory = (Supplier<?>) factoryField.get(deferredRegister);
        if (factory == null) {
            return false;
        }

        Object builder = factory.get();
        Class<?> builderCls = builder.getClass();
        Method createMethod = builderCls.getDeclaredMethod("create");
        createMethod.setAccessible(true);
        Object forgeReg = createMethod.invoke(builder);

        Method getHasWrapperMethod = builderCls.getDeclaredMethod("getHasWrapper");
        getHasWrapperMethod.setAccessible(true);
        boolean hasWrapper = (boolean) getHasWrapperMethod.invoke(builder);
        if (hasWrapper) {
            Class<?> iForgeRegCls = Class.forName("net.minecraftforge.registries.IForgeRegistry", true, cl);
            ResourceLocation regName = (ResourceLocation) iForgeRegCls.getMethod("getRegistryName").invoke(forgeReg);
            if (!BuiltInRegistries.REGISTRY.containsKey(regName)) {
                Class<?> rmCls = Class.forName("net.minecraftforge.registries.RegistryManager", true, cl);
                Class<?> frCls = Class.forName("net.minecraftforge.registries.ForgeRegistry", true, cl);
                Method registerToRoot = rmCls.getDeclaredMethod("registerToRootRegistry", frCls);
                registerToRoot.setAccessible(true);
                invokeWithMappedRegistryUnfreezeIfNeeded(BuiltInRegistries.REGISTRY, () -> registerToRoot.invoke(null, forgeReg));
            }
        }

        Class<?> iForgeRegCls = Class.forName("net.minecraftforge.registries.IForgeRegistry", true, cl);
        Method onFill = drCls.getDeclaredMethod("onFill", iForgeRegCls);
        onFill.setAccessible(true);
        onFill.invoke(deferredRegister, forgeReg);

        // Clear registryFactory so ForgeDeferredRegistriesSetup.setup() later will not re-create it
        factoryField.set(deferredRegister, null);
        return true;
    }

    @SuppressWarnings("unchecked")
    private static int populateDeferredRegisterEarly(Object deferredRegister, String ownerModId, ClassLoader cl) throws Throwable {
        Class<?> drCls = deferredRegister.getClass();
        Field entriesField = drCls.getDeclaredField("entries");
        entriesField.setAccessible(true);
        Map<Object, Supplier<?>> entries = (Map<Object, Supplier<?>>) entriesField.get(deferredRegister);
        if (entries.isEmpty()) {
            return 0;
        }

        Field registryKeyField = drCls.getDeclaredField("registryKey");
        registryKeyField.setAccessible(true);
        ResourceKey<? extends Registry<?>> registryKey = (ResourceKey<? extends Registry<?>>) registryKeyField.get(deferredRegister);

        Class<?> rmCls = Class.forName("net.minecraftforge.registries.RegistryManager", true, cl);
        Object activeRm = rmCls.getField("ACTIVE").get(null);
        Method getRegByKey = rmCls.getMethod("getRegistry", ResourceKey.class);
        Object forgeReg = getRegByKey.invoke(activeRm, registryKey);

        Class<?> roCls = Class.forName("net.minecraftforge.registries.RegistryObject", true, cl);
        Method roGetId = roCls.getMethod("getId");

        int count = 0;
        if (forgeReg != null) {
            Class<?> frCls = Class.forName("net.minecraftforge.registries.ForgeRegistry", true, cl);
            Class<?> iForgeRegCls = Class.forName("net.minecraftforge.registries.IForgeRegistry", true, cl);
            Method isLockedMethod = frCls.getMethod("isLocked");
            Method unfreezeMethod = frCls.getMethod("unfreeze");
            Method freezeMethod = frCls.getMethod("freeze");
            Method addMethod = frCls.getDeclaredMethod("add", int.class, ResourceLocation.class, Object.class, String.class);
            addMethod.setAccessible(true);
            Method updateRefMethod = roCls.getDeclaredMethod("updateReference", iForgeRegCls);
            updateRefMethod.setAccessible(true);

            boolean wasFrozen = (boolean) isLockedMethod.invoke(forgeReg);
            if (wasFrozen) {
                unfreezeMethod.invoke(forgeReg);
            }
            try {
                for (Map.Entry<Object, Supplier<?>> entry : entries.entrySet()) {
                    Object ro = entry.getKey();
                    ResourceLocation id = (ResourceLocation) roGetId.invoke(ro);
                    Object value = entry.getValue().get();
                    addMethod.invoke(forgeReg, -1, id, value, ownerModId);
                    updateRefMethod.invoke(ro, forgeReg);
                    count++;
                }
            } finally {
                if (wasFrozen) {
                    freezeMethod.invoke(forgeReg);
                }
            }
        } else {
            Registry<Object> vanillaReg = (Registry<Object>) BuiltInRegistries.REGISTRY.get(registryKey.location());
            if (vanillaReg == null) {
                throw new IllegalStateException("Target registry not found for early D27 registration: " + registryKey.location());
            }
            Method updateRefVanilla = roCls.getDeclaredMethod("updateReference", Registry.class);
            updateRefVanilla.setAccessible(true);
            for (Map.Entry<Object, Supplier<?>> entry : entries.entrySet()) {
                Object ro = entry.getKey();
                ResourceLocation id = (ResourceLocation) roGetId.invoke(ro);
                Object value = entry.getValue().get();
                invokeWithMappedRegistryUnfreezeIfNeeded(vanillaReg, () -> Registry.register(vanillaReg, id, value));
                updateRefVanilla.invoke(ro, vanillaReg);
                count++;
            }
        }

        // Clear entries so ForgeMod.<init> RegisterEvent dispatch will not double-register or replace instances
        entries.clear();
        return count;
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Throwable;
    }

    private static void invokeWithMappedRegistryUnfreezeIfNeeded(Registry<?> registry, ThrowingRunnable action) throws Throwable {
        try {
            action.run();
        } catch (InvocationTargetException ite) {
            Throwable cause = ite.getCause();
            if (cause instanceof IllegalStateException && registry instanceof MappedRegistry<?> mapped) {
                unfreezeRunAndRefreeze(mapped, action);
            } else {
                throw cause != null ? cause : ite;
            }
        } catch (IllegalStateException ise) {
            if (registry instanceof MappedRegistry<?> mapped) {
                unfreezeRunAndRefreeze(mapped, action);
            } else {
                throw ise;
            }
        }
    }

    private static void unfreezeRunAndRefreeze(MappedRegistry<?> mapped, ThrowingRunnable action) throws Throwable {
        Method unfreeze = MappedRegistry.class.getMethod("unfreeze");
        unfreeze.invoke(mapped);
        try {
            action.run();
        } finally {
            mapped.freeze();
        }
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
        syncDataPackRegistriesWithFabric();
    }

    /**
     * Bridges Forge's DataPackRegistriesHooks (e.g. forge:biome_modifier, forge:structure_modifier,
     * and any mod DataPackRegistryEvent.NewRegistry entries) into Fabric API's DynamicRegistries so
     * Fabric's SaveLoadingMixin (which overrides WorldLoader.load's registry list with
     * DynamicRegistries.getDynamicRegistries()) loads all vanilla + Fabric + Forge datapack registries.
     */
    @SuppressWarnings("unchecked")
    public static void syncDataPackRegistriesWithFabric() {
        if (!KernelConfig.isEnabled()) return;
        try {
            List<RegistryDataLoader.RegistryData<?>> forgeEntries =
                    (List<RegistryDataLoader.RegistryData<?>>) invokeStatic(
                            "net.minecraftforge.registries.DataPackRegistriesHooks",
                            "getDataPackRegistries"
                    );
            Set<ResourceKey<? extends Registry<?>>> syncedCustom =
                    (Set<ResourceKey<? extends Registry<?>>>) invokeStatic(
                            "net.minecraftforge.registries.DataPackRegistriesHooks",
                            "getSyncedCustomRegistries"
                    );
            ClassLoader cl = ArtynisForgeBootstrap.class.getClassLoader();
            Class<?> hooksClass = Class.forName("net.minecraftforge.registries.DataPackRegistriesHooks", true, cl);
            Field netField = hooksClass.getDeclaredField("NETWORKABLE_REGISTRIES");
            netField.setAccessible(true);
            Map<ResourceKey<? extends Registry<?>>, Object> forgeNetMap =
                    (Map<ResourceKey<? extends Registry<?>>, Object>) netField.get(null);

            Set<ResourceKey<? extends Registry<?>>> existingFabricKeys = new HashSet<>();
            for (RegistryDataLoader.RegistryData<?> entry : DynamicRegistries.getDynamicRegistries()) {
                existingFabricKeys.add(entry.key());
            }

            List<String> syncedNames = new ArrayList<>();
            for (RegistryDataLoader.RegistryData<?> entry : forgeEntries) {
                if (existingFabricKeys.add(entry.key())) {
                    registerDynamicRegistryEntry(entry, syncedCustom.contains(entry.key()), forgeNetMap);
                    syncedNames.add(entry.key().location().toString());
                }
            }
            LOGGER.info("Synced {} Forge datapack registries into Fabric DynamicRegistries: {}",
                    syncedNames.size(), syncedNames);
        } catch (Throwable t) {
            throw new RuntimeException("Failed to sync Forge datapack registries into Fabric DynamicRegistries", t);
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> void registerDynamicRegistryEntry(
            RegistryDataLoader.RegistryData<T> entry,
            boolean isSynced,
            Map<ResourceKey<? extends Registry<?>>, Object> forgeNetMap
    ) throws ReflectiveOperationException {
        if (isSynced) {
            Object netData = forgeNetMap.get(entry.key());
            Codec<T> netCodec = entry.elementCodec();
            if (netData != null) {
                for (var rc : netData.getClass().getRecordComponents()) {
                    if (Codec.class.isAssignableFrom(rc.getType())) {
                        Method acc = rc.getAccessor();
                        acc.setAccessible(true);
                        Object val = acc.invoke(netData);
                        if (val instanceof Codec<?>) {
                            netCodec = (Codec<T>) val;
                            break;
                        }
                    }
                }
            }
            DynamicRegistries.registerSynced(entry.key(), entry.elementCodec(), netCodec);
        } else {
            DynamicRegistries.register(entry.key(), entry.elementCodec());
        }
    }

    /**
     * Validates BuiltInRegistries after both Fabric and Forge mod loading finish.
     * On real Forge, BuiltInRegistries.validate runs during Bootstrap before custom Forge registries
     * (such as forge:entity_data_serializers and forge:global_loot_modifier_serializers, which are
     * legitimately empty when no mods add entries) are registered into BuiltInRegistries.REGISTRY.
     * Fabric API defers validate() until after mod loading; this keeps strict validation for all
     * vanilla registries and all DefaultedRegistry default entries while allowing legitimately empty
     * non-vanilla Forge-managed registries present in RegistryManager.ACTIVE.
     */
    public static <T extends Registry<?>> boolean validateBuiltInRegistries(Registry<T> root) {
        if (!KernelConfig.isEnabled()) return false;
        root.forEach(reg -> {
            ResourceLocation key = root.getKey(reg);
            if (reg.keySet().isEmpty() && !isCustomForgeRegistry(key)) {
                Util.logAndPauseIfInIde("Registry '" + key + "' was empty after loading");
            }
            if (reg instanceof DefaultedRegistry<?> defReg) {
                ResourceLocation defKey = defReg.getDefaultKey();
                Validate.notNull(
                        defReg.get(defKey),
                        "Missing default of DefaultedMappedRegistry: " + key + ", Entry: " + defKey
                );
            }
        });
        return true;
    }

    private static boolean isCustomForgeRegistry(ResourceLocation key) {
        if (key == null || "minecraft".equals(key.getNamespace())) {
            return false;
        }
        try {
            ClassLoader cl = ArtynisForgeBootstrap.class.getClassLoader();
            Class<?> rmClass = Class.forName("net.minecraftforge.registries.RegistryManager", true, cl);
            Object active = rmClass.getField("ACTIVE").get(null);
            Method getReg = rmClass.getMethod("getRegistry", ResourceLocation.class);
            return getReg.invoke(active, key) != null;
        } catch (Throwable t) {
            LOGGER.warn("Failed to query Forge RegistryManager.ACTIVE for {}", key, t);
            return false;
        }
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
     * Binds the active {@link ResourceManager} for the current async loot-table worker thread so
     * vanilla {@code LootDataManager#method_51189} (which runs Fabric API's
     * {@code fabric:load_conditions} check in {@code method_51195}) forwards the real
     * {@link ResourceManager} to Forge's 3-arg {@code LootDataType#deserialize}.
     */
    public static void runWithLootResourceManager(ResourceManager resourceManager, Runnable action) {
        ResourceManager prev = CURRENT_LOOT_RESOURCE_MANAGER.get();
        CURRENT_LOOT_RESOURCE_MANAGER.set(resourceManager);
        try {
            action.run();
        } finally {
            if (prev != null) {
                CURRENT_LOOT_RESOURCE_MANAGER.set(prev);
            } else {
                CURRENT_LOOT_RESOURCE_MANAGER.remove();
            }
        }
    }

    /**
     * Invokes vanilla {@code LootDataManager#method_51189(ResourceManager, LootDataType, Map)}
     * (the lambda body targeted by Fabric API's {@code fabric-resource-conditions-api-v1}
     * {@code LootManagerMixin}) via a cached {@link MethodHandle}.
     */
    public static void invokeLootDataManagerVanillaBody(
            ResourceManager resourceManager, LootDataType<?> type, Map<?, ?> map
    ) {
        try {
            MethodHandle mh = lootDataManagerVanillaBodyHandle;
            if (mh == null) {
                Method m = LootDataManager.class.getDeclaredMethod(
                        "method_51189", ResourceManager.class, LootDataType.class, Map.class
                );
                m.setAccessible(true);
                mh = MethodHandles.lookup().unreflect(m);
                lootDataManagerVanillaBodyHandle = mh;
            }
            mh.invoke(resourceManager, type, map);
        } catch (Throwable t) {
            throw unwrap(t);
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
            return (Optional<?>) m.invoke(lootDataType, id, json, CURRENT_LOOT_RESOURCE_MANAGER.get());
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
