package io.github.lijiahua1024.rotcennoc.patches.bridge;

import net.minecraft.tags.TagEntry;

import java.util.List;

/**
 * Duck interface implemented on {@link net.minecraft.tags.TagFile} by {@code TagFileConflictMixin}
 * to keep Forge's JSON {@code "remove"} entries and Fabric's {@code "fabric:remove"} entries
 * separately addressable while exposing both through {@code TagFile#remove()}.
 */
public interface TagFileConflictAccess {
    List<TagEntry> artynis$getForgeRemove();

    List<TagEntry> artynis$getFabricRemove();

    void artynis$setRemovals(List<TagEntry> forgeRemove, List<TagEntry> fabricRemove);
}
