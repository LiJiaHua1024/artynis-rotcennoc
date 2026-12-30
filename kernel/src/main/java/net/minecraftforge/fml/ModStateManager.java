package net.minecraftforge.fml;

import com.google.common.graph.GraphBuilder;
import com.google.common.graph.MutableGraph;
import cpw.mods.modlauncher.util.ServiceLoaderUtils;
import net.minecraftforge.fml.loading.toposort.TopologicalSort;

import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Artynis Rotcennoc replacement #6/8 (fmlcore-1.20.1-47.4.32.jar):
 * Loads IModStateProvider services (ModStateProvider + ForgeStatesProvider) via KnotClassLoader
 * instead of FMLLoader.getGameLayer().
 */
public class ModStateManager {
    static volatile ModStateManager INSTANCE;
    private final EnumMap<ModLoadingPhase, List<IModLoadingState>> stateMap;

    public ModStateManager() {
        ServiceLoader<IModStateProvider> sl = ServiceLoader.load(IModStateProvider.class, ModStateManager.class.getClassLoader());
        this.stateMap = ServiceLoaderUtils.streamWithErrorHandling(sl, sce -> {})
                .map(IModStateProvider::getAllStates)
                .<IModLoadingState>mapMulti(Iterable::forEach)
                .collect(Collectors.groupingBy(
                        IModLoadingState::phase,
                        () -> new EnumMap<>(ModLoadingPhase.class),
                        Collectors.toUnmodifiableList()
                ));
        INSTANCE = this;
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
