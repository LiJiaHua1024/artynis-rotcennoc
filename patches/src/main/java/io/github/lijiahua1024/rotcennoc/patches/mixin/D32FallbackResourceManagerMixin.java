package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.lijiahua1024.rotcennoc.kernel.bridge.ArtynisD32Bridge;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.FallbackResourceManager;
import net.minecraft.server.packs.resources.Resource;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * D32: Stamps resolved {@link Resource} instances with {@code (PackType, ResourceLocation)} so
 * Fabric {@code GroupResourcePack} wrappers (including {@code FabricWrappedVanillaResourcePack})
 * resolve to their winning child pack, and handles empty-path {@code listResources("", ...)}
 * queries across {@code listResources}, {@code listPackResources}, and {@code listResourceStacks}
 * on Forge {@code DelegatingPackResources}/{@code PathPackResources} (including wrapped child packs).
 */
@Mixin(FallbackResourceManager.class)
public abstract class D32FallbackResourceManagerMixin {
    @Shadow
    @Final
    private PackType type;

    @Inject(method = "getResource", at = @At("RETURN"))
    private void artynis$stampGetResource(ResourceLocation location, CallbackInfoReturnable<Optional<Resource>> cir) {
        cir.getReturnValue().ifPresent(r -> ArtynisD32Bridge.stampResource(r, this.type, location));
    }

    @Inject(method = "getResourceStack", at = @At("RETURN"))
    private void artynis$stampGetResourceStack(ResourceLocation location, CallbackInfoReturnable<List<Resource>> cir) {
        for (Resource r : cir.getReturnValue()) {
            ArtynisD32Bridge.stampResource(r, this.type, location);
        }
    }

    @Inject(method = "listResources", at = @At("RETURN"))
    private void artynis$stampListResources(
            String path, Predicate<ResourceLocation> filter, CallbackInfoReturnable<Map<ResourceLocation, Resource>> cir
    ) {
        cir.getReturnValue().forEach((loc, r) -> ArtynisD32Bridge.stampResource(r, this.type, loc));
    }

    @Inject(method = "listResourceStacks", at = @At("RETURN"))
    private void artynis$stampListResourceStacks(
            String path, Predicate<ResourceLocation> filter, CallbackInfoReturnable<Map<ResourceLocation, List<Resource>>> cir
    ) {
        cir.getReturnValue().forEach((loc, list) -> {
            for (Resource r : list) {
                ArtynisD32Bridge.stampResource(r, this.type, loc);
            }
        });
    }

    @WrapOperation(
            method = {"listResources", "listPackResources", "listResourceStacks"},
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/server/packs/PackResources;listResources(Lnet/minecraft/server/packs/PackType;Ljava/lang/String;Ljava/lang/String;Lnet/minecraft/server/packs/PackResources$ResourceOutput;)V"
            )
    )
    private void artynis$handleEmptyPathForgePackListResources(
            PackResources pack,
            PackType packType,
            String namespace,
            String path,
            PackResources.ResourceOutput output,
            Operation<Void> original
    ) {
        if (ArtynisD32Bridge.tryHandleEmptyPathPackListResources(pack, packType, namespace, path, output)) {
            return;
        }
        original.call(pack, packType, namespace, path, output);
    }
}
