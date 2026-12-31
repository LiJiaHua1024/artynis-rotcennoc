package io.github.lijiahua1024.rotcennoc.kernel;

import io.github.lijiahua1024.rotcennoc.kernel.fml.ArtynisFmlBootstrap;
import net.fabricmc.loader.api.LanguageAdapter;
import net.fabricmc.loader.api.LanguageAdapterException;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.entrypoint.PreLaunchEntrypoint;
import net.fabricmc.loader.impl.FabricLoaderImpl;
import net.fabricmc.loader.impl.launch.FabricLauncherBase;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import sun.misc.Unsafe;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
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
        private static volatile Class<?> cachedEntryItf;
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
            Object raw = unwrapEntry(element);
            if (!isArtynisPreLaunchEntry(raw)) {
                return super.add(raw);
            }
            int insertAt = 0;
            while (insertAt < size() && isArtynisPreLaunchEntry(get(insertAt))) {
                insertAt++;
            }
            super.add(insertAt, raw);
            return true;
        }

        @Override
        public Iterator<Object> iterator() {
            int n = size();
            if (n == 0) {
                return Collections.emptyIterator();
            }
            Class<?> entryItf = resolveEntryInterface(get(0));
            if (entryItf == null) {
                return super.iterator();
            }
            List<Object> snapshot = new ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                snapshot.add(unwrapEntry(get(i)));
            }
            AtomicInteger remainingSlots = new AtomicInteger(n);
            AtomicBoolean anyCreated = new AtomicBoolean(false);
            return new Iterator<>() {
                private int index = 0;

                @Override
                public boolean hasNext() {
                    return index < snapshot.size();
                }

                @Override
                public Object next() {
                    if (index >= snapshot.size()) {
                        throw new NoSuchElementException();
                    }
                    Object raw = snapshot.get(index++);
                    if (raw == null || !entryItf.isInstance(raw)) {
                        if (remainingSlots.decrementAndGet() == 0 && anyCreated.get()) {
                            ArtynisFmlBootstrap.startBackgroundScan();
                        }
                        return raw;
                    }
                    return Proxy.newProxyInstance(
                            entryItf.getClassLoader(),
                            new Class<?>[]{entryItf},
                            new PostPreLaunchEntryHandler(raw, remainingSlots, anyCreated)
                    );
                }
            };
        }

        private static Object unwrapEntry(Object entry) {
            if (entry != null && Proxy.isProxyClass(entry.getClass())) {
                InvocationHandler ih = Proxy.getInvocationHandler(entry);
                if (ih instanceof PostPreLaunchEntryHandler h) {
                    return h.rawEntry;
                }
            }
            return entry;
        }

        private static Class<?> resolveEntryInterface(Object sample) {
            Class<?> itf = cachedEntryItf;
            if (itf != null) {
                return itf;
            }
            if (sample == null) {
                return null;
            }
            try {
                itf = Class.forName(
                        "net.fabricmc.loader.impl.entrypoint.EntrypointStorage$Entry",
                        false,
                        sample.getClass().getClassLoader()
                );
                cachedEntryItf = itf;
                return itf;
            } catch (ClassNotFoundException e) {
                LOGGER.debug("Could not resolve EntrypointStorage$Entry interface: {}", e.toString());
                return null;
            }
        }

        private static boolean isArtynisPreLaunchEntry(Object entry) {
            Object raw = unwrapEntry(entry);
            if (raw == null) {
                return false;
            }
            try {
                Method getDef = entryGetDefinitionMethod;
                Method getMod = entryGetModContainerMethod;
                if (getDef == null || getMod == null) {
                    Class<?> entryItf = resolveEntryInterface(raw);
                    if (entryItf == null) {
                        return false;
                    }
                    getDef = entryItf.getDeclaredMethod("getDefinition");
                    getDef.setAccessible(true);
                    getMod = entryItf.getDeclaredMethod("getModContainer");
                    getMod.setAccessible(true);
                    entryGetDefinitionMethod = getDef;
                    entryGetModContainerMethod = getMod;
                }
                Object def = getDef.invoke(raw);
                if (ArtynisPreLaunch.class.getName().equals(def)) {
                    return true;
                }
                Object modObj = getMod.invoke(raw);
                if (modObj instanceof ModContainer mc
                        && mc.getMetadata() != null
                        && ARTYNIS_MOD_ID.equals(mc.getMetadata().getId())) {
                    return true;
                }
            } catch (ReflectiveOperationException e) {
                LOGGER.debug("Could not inspect EntrypointStorage$Entry metadata on {}: {}", raw.getClass().getName(), e.toString());
            }
            return false;
        }

        private static final class PostPreLaunchEntryHandler implements InvocationHandler {
            final Object rawEntry;
            private final AtomicInteger remainingSlots;
            private final AtomicBoolean anyCreated;

            PostPreLaunchEntryHandler(Object rawEntry, AtomicInteger remainingSlots, AtomicBoolean anyCreated) {
                this.rawEntry = rawEntry;
                this.remainingSlots = remainingSlots;
                this.anyCreated = anyCreated;
            }

            @Override
            public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
                String mName = method.getName();
                if (method.getDeclaringClass() == Object.class) {
                    if ("equals".equals(mName)) {
                        Object other = args != null && args.length == 1 ? unwrapEntry(args[0]) : null;
                        return Objects.equals(rawEntry, other);
                    }
                    if ("hashCode".equals(mName)) {
                        return Objects.hashCode(rawEntry);
                    }
                    if ("toString".equals(mName)) {
                        return String.valueOf(rawEntry);
                    }
                }
                method.setAccessible(true);
                if (!"getOrCreate".equals(mName)) {
                    try {
                        return method.invoke(rawEntry, args);
                    } catch (InvocationTargetException ite) {
                        throw ite.getTargetException();
                    }
                }
                AtomicBoolean slotConsumed = new AtomicBoolean(false);
                Object created;
                try {
                    created = method.invoke(rawEntry, args);
                } catch (InvocationTargetException ite) {
                    if (slotConsumed.compareAndSet(false, true)
                            && remainingSlots.decrementAndGet() == 0
                            && anyCreated.get()) {
                        ArtynisFmlBootstrap.startBackgroundScan();
                    }
                    throw ite.getTargetException();
                }
                if (!(created instanceof PreLaunchEntrypoint ep)) {
                    if (slotConsumed.compareAndSet(false, true)
                            && remainingSlots.decrementAndGet() == 0
                            && anyCreated.get()) {
                        ArtynisFmlBootstrap.startBackgroundScan();
                    }
                    return created;
                }
                anyCreated.set(true);
                return (PreLaunchEntrypoint) () -> {
                    try {
                        ep.onPreLaunch();
                    } finally {
                        if (slotConsumed.compareAndSet(false, true) && remainingSlots.decrementAndGet() == 0) {
                            ArtynisFmlBootstrap.startBackgroundScan();
                        }
                    }
                };
            }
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
        public synchronized boolean add(Object element) {
            if (!isTargetConfig(element)) {
                return super.add(element);
            }
            if (super.isEmpty()) {
                return super.add(element);
            }
            Object first = super.iterator().next();
            if (Objects.equals(first, element)) {
                return false;
            }
            boolean wasAbsent = !super.contains(element);
            List<Object> remaining = new ArrayList<>(super.size());
            for (Iterator<Object> it = super.iterator(); it.hasNext(); ) {
                Object item = it.next();
                if (!Objects.equals(item, element)) {
                    remaining.add(item);
                }
            }
            super.clear();
            super.add(element);
            super.addAll(remaining);
            return wasAbsent;
        }

        @Override
        public synchronized boolean addAll(Collection<?> c) {
            boolean modified = false;
            if (c != null) {
                for (Object item : c) {
                    if (add(item)) {
                        modified = true;
                    }
                }
            }
            return modified;
        }

        @Override
        public synchronized boolean remove(Object o) {
            return super.remove(o);
        }

        @Override
        public synchronized boolean removeAll(Collection<?> c) {
            return super.removeAll(c);
        }

        @Override
        public synchronized boolean retainAll(Collection<?> c) {
            return super.retainAll(c);
        }

        @Override
        public synchronized void clear() {
            super.clear();
        }

        @Override
        public synchronized boolean contains(Object o) {
            return super.contains(o);
        }

        @Override
        public synchronized boolean containsAll(Collection<?> c) {
            return super.containsAll(c);
        }

        @Override
        public synchronized int size() {
            return super.size();
        }

        @Override
        public synchronized boolean isEmpty() {
            return super.isEmpty();
        }

        @Override
        public synchronized Object[] toArray() {
            List<Object> snap = snapshotListLocked();
            return snap.toArray();
        }

        @Override
        public synchronized <T> T[] toArray(T[] a) {
            List<Object> snap = snapshotListLocked();
            return snap.toArray(a);
        }

        @Override
        public Iterator<Object> iterator() {
            final List<Object> snap;
            synchronized (this) {
                snap = snapshotListLocked();
            }
            return new Iterator<>() {
                private int cursor = 0;
                private Object lastReturned;
                private boolean canRemove = false;

                @Override
                public boolean hasNext() {
                    return cursor < snap.size();
                }

                @Override
                public Object next() {
                    if (cursor >= snap.size()) {
                        throw new NoSuchElementException();
                    }
                    lastReturned = snap.get(cursor++);
                    canRemove = true;
                    return lastReturned;
                }

                @Override
                public void remove() {
                    if (!canRemove) {
                        throw new IllegalStateException();
                    }
                    canRemove = false;
                    FrontingMixinConfigSet.this.remove(lastReturned);
                }
            };
        }

        private List<Object> snapshotListLocked() {
            List<Object> snap = new ArrayList<>(super.size());
            for (Iterator<Object> it = super.iterator(); it.hasNext(); ) {
                snap.add(it.next());
            }
            return snap;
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
                LOGGER.trace("Config element {} does not expose getName(): {}", cls.getName(), ignored.toString());
            }
            return targetConfigName.equals(element.toString());
        }
    }
}
