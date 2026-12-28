package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ForgeRuntimeBridge;
import io.github.lijiahua1024.rotcennoc.patches.bridge.TagConflictContext;
import io.github.lijiahua1024.rotcennoc.patches.bridge.TagFileConflictAccess;
import net.minecraft.tags.TagEntry;
import net.minecraft.tags.TagFile;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

/**
 * Group 2 (TagFile) conflict patch:
 * Fabric API's {@code TagFileMixin} replaces {@link TagFile#CODEC} to decode {@code "fabric:remove"}
 * and implements {@code FabricTagFile#remove()}. Forge adds a 3-arg constructor and decodes
 * {@code "remove"}. At priority 1500 (after Fabric API), this mixin installs a combined codec that
 * supports both {@code "remove"} and {@code "fabric:remove"} cleanly and syncs Forge's 3-arg
 * constructor into Fabric's {@code remove()} list view.
 */
@Mixin(value = TagFile.class, priority = 1500)
public abstract class TagFileConflictMixin implements TagFileConflictAccess {
    @Shadow
    @Final
    @Mutable
    public static Codec<TagFile> CODEC;

    @Unique
    private List<TagEntry> artynis$forgeRemove = List.of();

    @Unique
    private List<TagEntry> artynis$fabricRemove = List.of();

    @Inject(method = "<init>(Ljava/util/List;ZLjava/util/List;)V", at = @At("TAIL"), remap = false)
    private void artynis$initForgeRemove(
            List<TagEntry> entries, boolean replace, List<TagEntry> remove, CallbackInfo ci) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        List<TagEntry> normalized = remove == null ? List.of() : List.copyOf(remove);
        this.artynis$forgeRemove = normalized;
        if (!normalized.isEmpty()) {
            ForgeRuntimeBridge.setFabricTagFileRemove(
                    (TagFile) (Object) this,
                    new TagConflictContext.CombinedRemoveList(normalized, this.artynis$fabricRemove));
        }
    }

    @Inject(method = "<clinit>", at = @At("TAIL"))
    private static void artynis$installCombinedCodec(CallbackInfo ci) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        CODEC = RecordCodecBuilder.create(instance -> instance.group(
                TagEntry.CODEC.listOf().fieldOf("values").forGetter(TagFile::entries),
                Codec.BOOL.optionalFieldOf("replace", false).forGetter(TagFile::replace),
                TagEntry.CODEC.listOf().optionalFieldOf("remove", List.of()).forGetter(
                        tf -> ((TagFileConflictAccess) (Object) tf).artynis$getForgeRemove()),
                TagEntry.CODEC.listOf().optionalFieldOf("fabric:remove", List.of()).forGetter(
                        tf -> ((TagFileConflictAccess) (Object) tf).artynis$getFabricRemove())
        ).apply(instance, (values, replace, forgeRemove, fabricRemove) -> {
            TagFile tf = ForgeRuntimeBridge.newTagFile(values, replace, forgeRemove);
            ((TagFileConflictAccess) (Object) tf).artynis$setRemovals(forgeRemove, fabricRemove);
            return tf;
        }));
    }

    @Override
    public List<TagEntry> artynis$getForgeRemove() {
        return this.artynis$forgeRemove;
    }

    @Override
    public List<TagEntry> artynis$getFabricRemove() {
        return this.artynis$fabricRemove;
    }

    @Override
    public void artynis$setRemovals(List<TagEntry> forgeRemove, List<TagEntry> fabricRemove) {
        this.artynis$forgeRemove = forgeRemove == null ? List.of() : List.copyOf(forgeRemove);
        this.artynis$fabricRemove = fabricRemove == null ? List.of() : List.copyOf(fabricRemove);
        if (!this.artynis$forgeRemove.isEmpty() || !this.artynis$fabricRemove.isEmpty()) {
            ForgeRuntimeBridge.setFabricTagFileRemove(
                    (TagFile) (Object) this,
                    new TagConflictContext.CombinedRemoveList(this.artynis$forgeRemove, this.artynis$fabricRemove));
        }
    }
}
