package io.github.lijiahua1024.rotcennoc.testmods.reach.client;

import net.minecraft.client.Minecraft;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Coordinates probe completion across client conflict groups sharing one game instance.
 * Title-screen probes finish quickly while world probes take longer; the game must only
 * stop once every active client probe has written its report section.
 */
public final class ProbeCoordinator {
    private static final Set<String> WORLD_PROBE_GROUPS = Set.of("rclient");
    private static final Set<String> KNOWN_CLIENT_GROUPS = Set.of("rclient", "ccolors", "csound", "cparticles");
    private static final Set<String> finished = ConcurrentHashMap.newKeySet();

    private ProbeCoordinator() {
    }

    /** Groups with an active client probe in this run, derived from artynis.reach.groups. */
    public static Set<String> activeClientGroups() {
        String csv = System.getProperty("artynis.reach.groups", "all");
        Set<String> groups = new LinkedHashSet<>(Arrays.asList(csv.split(",")));
        if (groups.contains("all")) {
            return KNOWN_CLIENT_GROUPS;
        }
        groups.retainAll(KNOWN_CLIENT_GROUPS);
        return groups;
    }

    /**
     * Marks one probe group finished and stops the game when every active client probe is done.
     * World probes manage their own lifecycle and are excluded here; they stop the game themselves
     * after their measurements, which is always after the title-screen probes finished.
     */
    public static void titleProbeFinished(Minecraft mc, String group) {
        finished.add(group);
        Set<String> allActive = activeClientGroups();
        if (allActive.stream().anyMatch(WORLD_PROBE_GROUPS::contains)) {
            return;
        }
        if (!allActive.isEmpty() && finished.containsAll(allActive)) {
            mc.stop();
        }
    }
}
