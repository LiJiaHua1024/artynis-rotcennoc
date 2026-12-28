package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.mojang.datafixers.util.Either;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ForgeRuntimeBridge;
import io.github.lijiahua1024.rotcennoc.patches.bridge.TagConflictContext;
import io.github.lijiahua1024.rotcennoc.patches.bridge.TagFileConflictAccess;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.tags.TagEntry;
import net.minecraft.tags.TagFile;
import net.minecraft.tags.TagLoader;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.Slice;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * Group 2 (TagLoader) conflict patch:
 * Preserves vanilla {@link TagLoader#load(ResourceManager)}'s single {@code List.forEach} target
 * for Fabric's {@code TagGroupLoaderMixin#loadRemoveEntries} while appending Forge's {@code "remove"}
 * entries as {@code EntryWithSource(entry, source, true)} in pack order and executing both Forge
 * and Fabric removals cleanly during tag building.
 */
@Mixin(value = TagLoader.class, priority = 1500)
public abstract class TagLoaderConflictMixin<T> {
    @ModifyVariable(
            method = "load(Lnet/minecraft/server/packs/resources/ResourceManager;)Ljava/util/Map;",
            slice = @Slice(to = @At(
                    value = "INVOKE",
                    target = "Ljava/util/List;forEach(Ljava/util/function/Consumer;)V"
            )),
            at = @At(value = "STORE", ordinal = 0),
            ordinal = 0
    )
    private List<TagLoader.EntryWithSource> artynis$captureLoadedList(List<TagLoader.EntryWithSource> list) {
        if (KernelConfig.isEnabled()) {
            TagConflictContext.setInLoadForEach(false);
            TagConflictContext.loadFrame().currentList = list;
        }
        return list;
    }

    @ModifyVariable(
            method = "load(Lnet/minecraft/server/packs/resources/ResourceManager;)Ljava/util/Map;",
            slice = @Slice(to = @At(
                    value = "INVOKE",
                    target = "Ljava/util/List;forEach(Ljava/util/function/Consumer;)V"
            )),
            at = @At(value = "STORE", ordinal = 0),
            ordinal = 0
    )
    private TagFile artynis$captureTagFile(TagFile tagFile) {
        if (KernelConfig.isEnabled()) {
            TagConflictContext.loadFrame().currentTagFile = tagFile;
        }
        return tagFile;
    }

    @ModifyVariable(
            method = "load(Lnet/minecraft/server/packs/resources/ResourceManager;)Ljava/util/Map;",
            slice = @Slice(to = @At(
                    value = "INVOKE",
                    target = "Ljava/util/List;forEach(Ljava/util/function/Consumer;)V"
            )),
            at = @At(value = "STORE", ordinal = 0),
            ordinal = 0
    )
    private String artynis$captureSourceId(String sourceId) {
        if (KernelConfig.isEnabled()) {
            TagConflictContext.loadFrame().currentSource = sourceId;
        }
        return sourceId;
    }

    @Inject(
            method = "load(Lnet/minecraft/server/packs/resources/ResourceManager;)Ljava/util/Map;",
            at = @At(
                    value = "INVOKE",
                    target = "Ljava/util/List;forEach(Ljava/util/function/Consumer;)V",
                    shift = At.Shift.BEFORE
            )
    )
    private void artynis$beforeEntriesForEach(
            ResourceManager resourceManager,
            CallbackInfoReturnable<Map<ResourceLocation, List<TagLoader.EntryWithSource>>> cir) {
        if (KernelConfig.isEnabled()) {
            TagConflictContext.setInLoadForEach(true);
        }
    }

    @Inject(
            method = "load(Lnet/minecraft/server/packs/resources/ResourceManager;)Ljava/util/Map;",
            at = @At(
                    value = "INVOKE",
                    target = "Ljava/util/List;forEach(Ljava/util/function/Consumer;)V",
                    shift = At.Shift.AFTER
            )
    )
    private void artynis$appendForgeRemoveEntries(
            ResourceManager resourceManager,
            CallbackInfoReturnable<Map<ResourceLocation, List<TagLoader.EntryWithSource>>> cir) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        TagConflictContext.setInLoadForEach(false);
        TagConflictContext.LoadFrame frame = TagConflictContext.loadFrame();
        List<TagLoader.EntryWithSource> list = frame.currentList;
        TagFile tagFile = frame.currentTagFile;
        String source = frame.currentSource;
        frame.clear();
        if (list == null || tagFile == null || source == null) {
            return;
        }
        List<TagEntry> forgeRemoves = ((TagFileConflictAccess) (Object) tagFile).artynis$getForgeRemove();
        for (int i = 0; i < forgeRemoves.size(); i++) {
            list.add(ForgeRuntimeBridge.newTagEntryWithSource(forgeRemoves.get(i), source, true));
        }
    }

    @Inject(
            method = "load(Lnet/minecraft/server/packs/resources/ResourceManager;)Ljava/util/Map;",
            at = @At("RETURN")
    )
    private void artynis$cleanupLoadState(
            ResourceManager resourceManager,
            CallbackInfoReturnable<Map<ResourceLocation, List<TagLoader.EntryWithSource>>> cir) {
        TagConflictContext.clearLoadState();
    }

    @Inject(
            method = "build(Lnet/minecraft/tags/TagEntry$Lookup;Ljava/util/List;)Lcom/mojang/datafixers/util/Either;",
            at = @At("HEAD"),
            cancellable = true
    )
    private void artynis$buildWithForgeAndFabricRemovals(
            TagEntry.Lookup<T> lookup,
            List<TagLoader.EntryWithSource> entries,
            CallbackInfoReturnable<Either<Collection<TagLoader.EntryWithSource>, Collection<T>>> cir) {
        if (!KernelConfig.isEnabled() || entries == null || entries.isEmpty()) {
            return;
        }
        boolean hasForgeRemove = false;
        for (int i = 0; i < entries.size(); i++) {
            if (ForgeRuntimeBridge.isTagEntryRemove(entries.get(i))) {
                hasForgeRemove = true;
                break;
            }
        }
        if (!hasForgeRemove) {
            return;
        }
        LinkedHashSet<T> values = new LinkedHashSet<>();
        List<TagLoader.EntryWithSource> missing = new ArrayList<>();
        for (int i = 0; i < entries.size(); i++) {
            TagLoader.EntryWithSource entry = entries.get(i);
            boolean isRemove = ForgeRuntimeBridge.isTagEntryRemove(entry)
                    || ForgeRuntimeBridge.isFabricTagEntryRemove(entry);
            if (isRemove) {
                entry.entry().build(lookup, values::remove);
            } else if (!entry.entry().build(lookup, values::add)) {
                missing.add(entry);
            }
        }
        cir.setReturnValue(missing.isEmpty() ? Either.right(List.copyOf(values)) : Either.left(missing));
    }
}
