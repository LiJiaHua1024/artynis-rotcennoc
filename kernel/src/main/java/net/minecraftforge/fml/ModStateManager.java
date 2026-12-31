package net.minecraftforge.fml;

import com.google.common.graph.GraphBuilder;
import com.google.common.graph.MutableGraph;
import cpw.mods.modlauncher.util.ServiceLoaderUtils;
import io.github.lijiahua1024.rotcennoc.kernel.bridge.ArtynisForgeBootstrap;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.fml.event.IModBusEvent;
import net.minecraftforge.fml.loading.progress.ProgressMeter;
import net.minecraftforge.fml.loading.toposort.TopologicalSort;

import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.ServiceLoader;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.ToIntFunction;
import java.util.stream.Collectors;

/**
 * Artynis Rotcennoc replacement #6/8 (fmlcore-1.20.1-47.4.32.jar):
 * Loads IModStateProvider services (ModStateProvider + ForgeStatesProvider) via KnotClassLoader
 * instead of FMLLoader.getGameLayer(), and synchronizes Forge DataPackRegistryEvent.NewRegistry
 * entries into Fabric DynamicRegistries immediately upon CREATE_REGISTRIES completion so both
 * server and client FMLCommonSetupEvent see all custom datapack registries.
 */
public class ModStateManager {
    static volatile ModStateManager INSTANCE;
    private final EnumMap<ModLoadingPhase, List<IModLoadingState>> stateMap;

    public ModStateManager() {
        ServiceLoader<IModStateProvider> sl = ServiceLoader.load(IModStateProvider.class, ModStateManager.class.getClassLoader());
        this.stateMap = ServiceLoaderUtils.streamWithErrorHandling(sl, sce -> {})
                .map(IModStateProvider::getAllStates)
                .<IModLoadingState>mapMulti(Iterable::forEach)
                .map(ModStateManager::wrapStateIfNeeded)
                .collect(Collectors.groupingBy(
                        IModLoadingState::phase,
                        () -> new EnumMap<>(ModLoadingPhase.class),
                        Collectors.toUnmodifiableList()
                ));
        INSTANCE = this;
    }

    private static IModLoadingState wrapStateIfNeeded(IModLoadingState state) {
        if (!"CREATE_REGISTRIES".equals(state.name())) {
            return state;
        }
        Optional<Consumer<ModList>> origInline = state.inlineRunnable();
        Optional<Consumer<ModList>> wrappedInline = Optional.of(modList -> {
            origInline.ifPresent(c -> c.accept(modList));
            ArtynisForgeBootstrap.syncDataPackRegistriesWithFabric();
        });
        return new IModLoadingState() {
            @Override
            public String name() {
                return state.name();
            }

            @Override
            public String previous() {
                return state.previous();
            }

            @Override
            public ModLoadingPhase phase() {
                return state.phase();
            }

            @Override
            public Function<ModList, String> message() {
                return state.message();
            }

            @Override
            public ToIntFunction<ModList> size() {
                return state.size();
            }

            @Override
            public Optional<Consumer<ModList>> inlineRunnable() {
                return wrappedInline;
            }

            @Override
            public <T extends Event & IModBusEvent> Optional<CompletableFuture<Void>> buildTransition(
                    Executor syncExecutor,
                    Executor parallelExecutor,
                    ProgressMeter progressBar,
                    Function<Executor, CompletableFuture<Void>> preSyncTask,
                    Function<Executor, CompletableFuture<Void>> postSyncTask
            ) {
                return state.buildTransition(syncExecutor, parallelExecutor, progressBar, preSyncTask, postSyncTask);
            }
        };
    }

    public List<IModLoadingState> getStates(ModLoadingPhase phase) {
        List<IModLoadingState> states = stateMap.getOrDefault(phase, List.of());
        Map<String, IModLoadingState> stateByName = states.stream()
                .collect(Collectors.toMap(IModLoadingState::name, Function.identity()));
        MutableGraph<IModLoadingState> graph = GraphBuilder.directed().allowsSelfLoops(false).build();
        ModLoadingState empty = ModLoadingState.empty("", "", phase);
        states.forEach(graph::addNode);
        graph.addNode(empty);
        states.forEach(s -> graph.putEdge(stateByName.getOrDefault(s.previous(), empty), s));
        return TopologicalSort.topologicalSort(graph, Comparator.comparingInt(states::indexOf))
                .stream()
                .filter(s -> s != empty)
                .toList();
    }

    public IModLoadingState findState(String name) {
        return stateMap.values().stream()
                .flatMap(List::stream)
                .filter(s -> s.name().equals(name))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown state " + name));
    }
}
