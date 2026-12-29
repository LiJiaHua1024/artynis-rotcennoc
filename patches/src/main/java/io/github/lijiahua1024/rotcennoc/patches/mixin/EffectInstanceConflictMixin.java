package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import net.minecraft.client.renderer.EffectInstance;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Handwritten patch for conflict methods EffectInstance#<init> and #getOrCreate (m_172566_):
 * keeps the vanilla single-argument ResourceLocation constructor call sites that Architectury API
 * redirects, while applying Forge's namespace-aware shader path construction.
 */
@Mixin(value = EffectInstance.class, priority = 900)
public abstract class EffectInstanceConflictMixin {
    private static final String ARTYNIS_PREFIX = "shaders/program/";

    @WrapOperation(
            method = "<init>(Lnet/minecraft/server/packs/resources/ResourceManager;Ljava/lang/String;)V",
            at = @At(value = "NEW", target = "(Ljava/lang/String;)Lnet/minecraft/resources/ResourceLocation;")
    )
    private ResourceLocation artynis$namespacedProgramPath(String path, Operation<ResourceLocation> original) {
        if (KernelConfig.isEnabled()) {
            return artynis$namespacedLocation(path);
        }
        return original.call(path);
    }

    @WrapOperation(
            method = "getOrCreate(Lnet/minecraft/server/packs/resources/ResourceManager;Lcom/mojang/blaze3d/shaders/Program$Type;Ljava/lang/String;)Lcom/mojang/blaze3d/shaders/EffectProgram;",
            at = @At(value = "NEW", target = "(Ljava/lang/String;)Lnet/minecraft/resources/ResourceLocation;")
    )
    private static ResourceLocation artynis$namespacedProgramPathStatic(String path, Operation<ResourceLocation> original) {
        if (KernelConfig.isEnabled()) {
            return artynis$namespacedLocation(path);
        }
        return original.call(path);
    }

    private static ResourceLocation artynis$namespacedLocation(String path) {
        if (path.startsWith(ARTYNIS_PREFIX)) {
            String rest = path.substring(ARTYNIS_PREFIX.length());
            int dot = rest.lastIndexOf('.');
            if (dot > 0) {
                String shaderName = rest.substring(0, dot);
                String extension = rest.substring(dot);
                ResourceLocation parsed = ResourceLocation.tryParse(shaderName);
                return new ResourceLocation(parsed.getNamespace(),
                        ARTYNIS_PREFIX + parsed.getPath() + extension);
            }
        }
        return new ResourceLocation(path);
    }
}
