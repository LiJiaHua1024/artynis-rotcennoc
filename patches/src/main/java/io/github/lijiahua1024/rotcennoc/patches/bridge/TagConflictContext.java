package io.github.lijiahua1024.rotcennoc.patches.bridge;

import net.minecraft.tags.TagEntry;
import net.minecraft.tags.TagFile;
import net.minecraft.tags.TagLoader;

import java.util.AbstractList;
import java.util.List;
import java.util.RandomAccess;

/**
 * Per-thread coordination between {@code TagFileConflictMixin} and {@code TagLoaderConflictMixin}.
 */
public final class TagConflictContext {
    private static final ThreadLocal<Boolean> IN_LOAD_FOREACH = ThreadLocal.withInitial(() -> Boolean.FALSE);
    private static final ThreadLocal<LoadFrame> LOAD_FRAME = ThreadLocal.withInitial(LoadFrame::new);

    private TagConflictContext() {}

    public static boolean isInLoadForEach() {
        return Boolean.TRUE.equals(IN_LOAD_FOREACH.get());
    }

    public static void setInLoadForEach(boolean value) {
        if (value) {
            IN_LOAD_FOREACH.set(Boolean.TRUE);
        } else {
            IN_LOAD_FOREACH.remove();
        }
    }

    public static LoadFrame loadFrame() {
        return LOAD_FRAME.get();
    }

    public static void clearLoadState() {
        IN_LOAD_FOREACH.remove();
        LOAD_FRAME.remove();
    }

    public static final class LoadFrame {
        public List<TagLoader.EntryWithSource> currentList;
        public TagFile currentTagFile;
        public String currentSource;

        public void clear() {
            this.currentList = null;
            this.currentTagFile = null;
            this.currentSource = null;
        }
    }

    /**
     * List view passed into Fabric's {@code TagFileHooks#fabric_setRemove(List)}.
     * Because {@code TagFileMixin#remove()} returns {@code Collections.unmodifiableList(this.remove)},
     * reads during {@code TagLoader#load}'s {@code TagGroupLoaderMixin#loadRemoveEntries} see ONLY
     * Fabric's {@code "fabric:remove"} entries (preventing duplicate merge/mutation of Forge
     * {@code "remove"} entries), while all other callers see both Forge and Fabric removal entries.
     */
    public static final class CombinedRemoveList extends AbstractList<TagEntry> implements RandomAccess {
        private final List<TagEntry> forgeRemove;
        private final List<TagEntry> fabricRemove;

        public CombinedRemoveList(List<TagEntry> forgeRemove, List<TagEntry> fabricRemove) {
            this.forgeRemove = forgeRemove == null ? List.of() : List.copyOf(forgeRemove);
            this.fabricRemove = fabricRemove == null ? List.of() : List.copyOf(fabricRemove);
        }

        @Override
        public int size() {
            if (isInLoadForEach()) {
                return fabricRemove.size();
            }
            return forgeRemove.size() + fabricRemove.size();
        }

        @Override
        public TagEntry get(int index) {
            if (isInLoadForEach()) {
                return fabricRemove.get(index);
            }
            int fSize = forgeRemove.size();
            return index < fSize ? forgeRemove.get(index) : fabricRemove.get(index - fSize);
        }
    }
}
