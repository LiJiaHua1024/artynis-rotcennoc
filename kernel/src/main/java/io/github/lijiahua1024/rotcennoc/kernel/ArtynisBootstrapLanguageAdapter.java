package io.github.lijiahua1024.rotcennoc.kernel;

import net.fabricmc.loader.api.LanguageAdapter;
import net.fabricmc.loader.api.LanguageAdapterException;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.impl.launch.FabricLauncherBase;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Instantiated by {@code FabricLoaderImpl.setupLanguageAdapters()} right before
 * {@code FabricMixinBootstrap.init()} registers mod Mixin configurations.
 *
 * <p>Installs a fronting {@link LinkedHashSet} under Mixin's {@code "mixin.configs"} and
 * {@code "mixin.configs.queue"} global properties so {@code artynis_rotcennoc.mixins.json} stays
 * at index 0 of {@code Mixins.getConfigs()} during {@code MixinProcessor.selectConfigs()},
 * ensuring {@link ArtynisEarlyPlugin#onLoad(String)} installs D28 merged
 * {@code net.minecraftforge.*} classes before any other Fabric {@code IMixinConfigPlugin} can
 * trigger class loading on {@code KnotClassLoader}.
 */
public final class ArtynisBootstrapLanguageAdapter implements LanguageAdapter {
    private static final String[] MIXIN_CONFIG_KEYS = {
            "mixin.configs",
            "mixin.configs.queue"
    };
    private static final String ARTYNIS_MIXIN_CONFIG = "artynis_rotcennoc.mixins.json";

    static {
        installFrontingMixinConfigSet();
    }

    public ArtynisBootstrapLanguageAdapter() {
        installFrontingMixinConfigSet();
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

    @Override
    public <T> T create(ModContainer mod, String value, Class<T> type) throws LanguageAdapterException {
        throw new LanguageAdapterException(
                "ArtynisBootstrapLanguageAdapter is a bootstrap hook and cannot instantiate entrypoint: " + value
        );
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
