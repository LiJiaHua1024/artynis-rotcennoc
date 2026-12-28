package io.github.lijiahua1024.rotcennoc.kernel.bridge;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackType;

/**
 * Duck interface implemented by {@code D32ResourceMixin} on {@link net.minecraft.server.packs.resources.Resource}
 * so pack-origin metadata stamped by {@code FallbackResourceManager} travels directly with each
 * {@link net.minecraft.server.packs.resources.Resource} across worker threads without relying on
 * mod IDs or thread-local state.
 */
public interface D32ResourceAccess {
    void artynis$stampPackOrigin(PackType packType, ResourceLocation resourceId);

    boolean artynis$isFabricModResource();
}
