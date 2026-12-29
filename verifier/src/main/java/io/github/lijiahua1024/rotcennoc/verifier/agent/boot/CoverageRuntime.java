package io.github.lijiahua1024.rotcennoc.verifier.agent.boot;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Zero-dependency bootstrap-classloader runtime for method execution coverage tracking.
 *
 * Placed on Boot-Class-Path by the verifier Java agent so instrumented Minecraft/Forge classes
 * in any named JPMS module can invoke {@link #hit(int)} once their module reads the unnamed
 * bootstrap module (via {@code Instrumentation.redefineModule}).
 */
public final class CoverageRuntime {
    private static final int INITIAL_CAPACITY = 65536;

    // Written by instrumented methods; volatile reference for safe resize publication.
    public static volatile boolean[] hits = new boolean[INITIAL_CAPACITY];
    public static volatile boolean[] branchHits = new boolean[INITIAL_CAPACITY];
    private static final Object LOCK = new Object();
    private static final Object BRANCH_LOCK = new Object();
    private static final List<String> idToKey = new ArrayList<>(8192);
    private static final Map<String, Integer> keyToId = new ConcurrentHashMap<>(8192);
    private static volatile boolean recording = false;
    private static int branchNextId = 0;

    private CoverageRuntime() {
    }

    public static int allocateBranchEdges(int count) {
        if (count <= 0) {
            return -1;
        }
        synchronized (BRANCH_LOCK) {
            int base = branchNextId;
            int end = base + count;
            if (end > branchHits.length) {
                int newCap = Math.max(branchHits.length * 2, end + 4096);
                branchHits = Arrays.copyOf(branchHits, newCap);
            }
            branchNextId = end;
            return base;
        }
    }

    public static void hitBranch(int id) {
        boolean[] arr = branchHits;
        if (id >= 0 && id < arr.length && !arr[id]) {
            arr[id] = true;
        }
    }

    public static boolean isBranchHit(int id) {
        boolean[] arr = branchHits;
        return id >= 0 && id < arr.length && arr[id];
    }

    public static void resetBranches() {
        synchronized (BRANCH_LOCK) {
            Arrays.fill(branchHits, false);
        }
    }

    public static int registerMethod(String methodKey) {
        Integer existing = keyToId.get(methodKey);
        if (existing != null) {
            return existing;
        }
        synchronized (LOCK) {
            existing = keyToId.get(methodKey);
            if (existing != null) {
                return existing;
            }
            int id = idToKey.size();
            idToKey.add(methodKey);
            keyToId.put(methodKey, id);
            if (id >= hits.length) {
                int newCap = Math.max(hits.length * 2, id + 4096);
                hits = Arrays.copyOf(hits, newCap);
            }
            return id;
        }
    }

    public static void hit(int id) {
        if (!recording) {
            return;
        }
        boolean[] arr = hits;
        if (id >= 0 && id < arr.length && !arr[id]) {
            arr[id] = true;
        }
    }

    public static void beginRecording() {
        synchronized (LOCK) {
            Arrays.fill(hits, false);
            recording = true;
        }
    }

    public static List<String> endRecordingAndSnapshot() {
        synchronized (LOCK) {
            recording = false;
            boolean[] arr = hits;
            int n = idToKey.size();
            List<String> executed = new ArrayList<>();
            for (int i = 0; i < n && i < arr.length; i++) {
                if (arr[i]) {
                    executed.add(idToKey.get(i));
                }
            }
            Arrays.fill(arr, false);
            return executed;
        }
    }

    public static int registeredCount() {
        synchronized (LOCK) {
            return idToKey.size();
        }
    }
}
