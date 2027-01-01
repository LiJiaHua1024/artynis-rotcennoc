package io.github.lijiahua1024.rotcennoc.kernel;

import net.fabricmc.loader.api.LanguageAdapter;
import net.fabricmc.loader.api.LanguageAdapterException;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.impl.FabricLoaderImpl;
import net.fabricmc.loader.impl.launch.FabricLauncherBase;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import sun.misc.Unsafe;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

/**
 * Instantiated by {@code FabricLoaderImpl.setupLanguageAdapters()} right before
 * {@code FabricLoaderImpl.setupMods()} populates {@code EntrypointStorage} and before
 * {@code FabricMixinBootstrap.init()} registers mod Mixin configurations.
 *
 * <p>Installs two order-preserving bootstrap hooks:
 * <ol>
 *   <li>A fronting {@link LinkedHashSet} under Mixin's {@code "mixin.configs"} and
 *       {@code "mixin.configs.queue"} global properties so {@code artynis_rotcennoc.mixins.json}
 *       stays at index 0 of {@code Mixins.getConfigs()} during {@code MixinProcessor.selectConfigs()}.</li>
 *   <li>A fronting {@code "preLaunch"} list wrapper on {@code FabricLoaderImpl.INSTANCE.entrypointStorage}
 *       so {@link ArtynisPreLaunch#onPreLaunch()} always executes before other Fabric mods'
 *       {@code PreLaunchEntrypoint} implementations regardless of mod ID alphabetical or dependency order.</li>
 * </ol>
 */
public final class ArtynisBootstrapLanguageAdapter implements LanguageAdapter {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis-bootstrap");
    private static final String[] MIXIN_CONFIG_KEYS = {
            "mixin.configs",
            "mixin.configs.queue"
    };
    private static final String ARTYNIS_MIXIN_CONFIG = "artynis_rotcennoc.mixins.json";
    private static final String ARTYNIS_MOD_ID = "artynis_rotcennoc";
    private static final String PRE_LAUNCH_KEY = "preLaunch";

    static {
        installBootstrapHooks();
    }

    public ArtynisBootstrapLanguageAdapter() {
        installBootstrapHooks();
    }

    static synchronized void installBootstrapHooks() {
        installFrontingMixinConfigSet();
        installFrontingPreLaunchEntrypointMap();
    }

    static synchronized void installFrontingMixinConfigSet() {
        Map<String, Object> props = FabricLauncherBase.getProperties();
        if (props == null) {
            return;
        }
        for (String key : MIXIN_CONFIG_KEYS) {
            Object existing = props.get(key);
            if (existing instanceof FrontingMixinConfigSet) {
                continue;
            }
            FrontingMixinConfigSet fronting = new FrontingMixinConfigSet(ARTYNIS_MIXIN_CONFIG);
            if (existing instanceof Collection<?> col) {
                for (Object item : col) {
                    fronting.add(item);
                }
            }
            props.put(key, fronting);
        }
    }

    @SuppressWarnings("unchecked")
    static synchronized void installFrontingPreLaunchEntrypointMap() {
        FabricLoaderImpl loader = FabricLoaderImpl.INSTANCE;
        if (loader == null) {
            return;
        }
        try {
            Field storageField = FabricLoaderImpl.class.getDeclaredField("entrypointStorage");
            storageField.setAccessible(true);
            Object storage = storageField.get(loader);
            if (storage == null) {
                return;
            }
            Field entryMapField = storage.getClass().getDeclaredField("entryMap");
            entryMapField.setAccessible(true);
            Map<String, List<Object>> origMap = (Map<String, List<Object>>) entryMapField.get(storage);
            if (origMap == null) {
                return;
            }
            if (origMap instanceof FrontingPreLaunchEntryMap alreadyWrapped) {
                alreadyWrapped.wrapExistingPreLaunchIfPresent();
                return;
            }
            FrontingPreLaunchEntryMap wrapped = new FrontingPreLaunchEntryMap(origMap);
            try {
                entryMapField.set(storage, wrapped);
            } catch (IllegalAccessException iae) {
                Field unsafeField = Unsafe.class.getDeclaredField("theUnsafe");
                unsafeField.setAccessible(true);
                Unsafe unsafe = (Unsafe) unsafeField.get(null);
                long offset = unsafe.objectFieldOffset(entryMapField);
                unsafe.putObjectVolatile(storage, offset, wrapped);
            }
        } catch (ReflectiveOperationException e) {
            LOGGER.error("Failed to install fronting preLaunch entrypoint map on FabricLoaderImpl", e);
            throw new IllegalStateException("Failed to install fronting preLaunch entrypoint map", e);
        }
    }

    @Override
    public <T> T create(ModContainer mod, String value, Class<T> type) throws LanguageAdapterException {
        throw new LanguageAdapterException(
                "ArtynisBootstrapLanguageAdapter is a bootstrap hook and cannot instantiate entrypoint: " + value
        );
    }

    static final class FrontingPreLaunchEntryMap implements Map<String, List<Object>> {
        private final Map<String, List<Object>> delegate;

        FrontingPreLaunchEntryMap(Map<String, List<Object>> delegate) {
            this.delegate = Objects.requireNonNull(delegate);
            wrapExistingPreLaunchIfPresent();
        }

        void wrapExistingPreLaunchIfPresent() {
            if (!delegate.containsKey(PRE_LAUNCH_KEY)) {
                return;
            }
            List<Object> existing = delegate.get(PRE_LAUNCH_KEY);
            if (existing != null && !(existing instanceof FrontingPreLaunchList)) {
                delegate.put(PRE_LAUNCH_KEY, new FrontingPreLaunchList(existing));
            }
        }

        @Override
        public int size() {
            return delegate.size();
        }

        @Override
        public boolean isEmpty() {
            return delegate.isEmpty();
        }

        @Override
        public boolean containsKey(Object key) {
            return delegate.containsKey(key);
        }

        @Override
        public boolean containsValue(Object value) {
            return delegate.containsValue(value);
        }

        @Override
        public List<Object> get(Object key) {
            return delegate.get(key);
        }

        @Override
        public List<Object> put(String key, List<Object> value) {
            if (PRE_LAUNCH_KEY.equals(key) && value != null && !(value instanceof FrontingPreLaunchList)) {
                value = new FrontingPreLaunchList(value);
            }
            return delegate.put(key, value);
        }

        @Override
        public List<Object> remove(Object key) {
            return delegate.remove(key);
        }

        @Override
        public void putAll(Map<? extends String, ? extends List<Object>> m) {
            for (Entry<? extends String, ? extends List<Object>> e : m.entrySet()) {
                put(e.getKey(), e.getValue());
            }
        }

        @Override
        public void clear() {
            delegate.clear();
        }

        @Override
        public Set<String> keySet() {
            return delegate.keySet();
        }

        @Override
        public Collection<List<Object>> values() {
            return delegate.values();
        }

        @Override
        public Set<Entry<String, List<Object>>> entrySet() {
            return delegate.entrySet();
        }

        @Override
        public List<Object> computeIfAbsent(String key, Function<? super String, ? extends List<Object>> mappingFunction) {
            if (!PRE_LAUNCH_KEY.equals(key)) {
                return delegate.computeIfAbsent(key, mappingFunction);
            }
            return delegate.computeIfAbsent(key, k -> {
                List<Object> created = mappingFunction.apply(k);
                if (created == null || created instanceof FrontingPreLaunchList) {
                    return created;
                }
                return new FrontingPreLaunchList(created);
            });
        }
    }

    static final class FrontingPreLaunchList extends ArrayList<Object> {
        private static volatile Method entryGetDefinitionMethod;
        private static volatile Method entryGetModContainerMethod;

        FrontingPreLaunchList() {
            super();
        }

        FrontingPreLaunchList(Collection<?> initial) {
            super(initial != null ? initial.size() : 4);
            if (initial != null) {
                for (Object item : initial) {
                    add(item);
                }
            }
        }

        @Override
        public boolean add(Object element) {
            if (!isArtynisPreLaunchEntry(element)) {
                return super.add(element);
            }
            int insertAt = 0;
            while (insertAt < size() && isArtynisPreLaunchEntry(get(insertAt))) {
                insertAt++;
            }
            super.add(insertAt, element);
            return true;
        }

        private static boolean isArtynisPreLaunchEntry(Object entry) {
            if (entry == null) {
                return false;
            }
            try {
                Method getDef = entryGetDefinitionMethod;
                Method getMod = entryGetModContainerMethod;
                if (getDef == null || getMod == null) {
                    Class<?> entryItf = Class.forName(
                            "net.fabricmc.loader.impl.entrypoint.EntrypointStorage$Entry",
                            false,
                            entry.getClass().getClassLoader()
                    );
                    getDef = entryItf.getDeclaredMethod("getDefinition");
                    getDef.setAccessible(true);
                    getMod = entryItf.getDeclaredMethod("getModContainer");
                    getMod.setAccessible(true);
                    entryGetDefinitionMethod = getDef;
                    entryGetModContainerMethod = getMod;
                }
                Object def = getDef.invoke(entry);
                if (ArtynisPreLaunch.class.getName().equals(def)) {
                    return true;
                }
                Object modObj = getMod.invoke(entry);
                if (modObj instanceof ModContainer mc
                        && mc.getMetadata() != null
                        && ARTYNIS_MOD_ID.equals(mc.getMetadata().getId())) {
                    return true;
                }
            } catch (ReflectiveOperationException e) {
                LOGGER.debug("Could not inspect EntrypointStorage$Entry metadata on {}: {}", entry.getClass().getName(), e.toString());
            }
            return false;
        }
    }

    static final class FrontingMixinConfigSet extends LinkedHashSet<Object> {
        private final String targetConfigName;
        private transient Class<?> cachedConfigClass;
        private transient Method cachedGetNameMethod;

        FrontingMixinConfigSet(String targetConfigName) {
            this.targetConfigName = Objects.requireNonNull(targetConfigName);
        }

        @Override
        public boolean add(Object element) {
            if (!isTargetConfig(element)) {
                return super.add(element);
            }
            if (isEmpty()) {
                return super.add(element);
            }
            Object first = iterator().next();
            if (Objects.equals(first, element)) {
                return false;
            }
            boolean wasAbsent = !contains(element);
            List<Object> remaining = new ArrayList<>(this);
            remaining.remove(element);
            super.clear();
            super.add(element);
            super.addAll(remaining);
            return wasAbsent;
        }

        private boolean isTargetConfig(Object element) {
            if (element == null) {
                return false;
            }
            if (targetConfigName.equals(element)) {
                return true;
            }
            Class<?> cls = element.getClass();
            try {
                Method m = cachedGetNameMethod;
                if (m == null || cachedConfigClass != cls) {
                    m = cls.getMethod("getName");
                    cachedConfigClass = cls;
                    cachedGetNameMethod = m;
                }
                Object name = m.invoke(element);
                if (targetConfigName.equals(name)) {
                    return true;
                }
            } catch (ReflectiveOperationException ignored) {
                // Fall back to toString comparison for non-Config elements
            }
            return targetConfigName.equals(element.toString());
        }
    }
}
