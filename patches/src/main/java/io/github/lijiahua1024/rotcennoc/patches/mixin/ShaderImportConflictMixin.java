package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ClientShaderBridge;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Handwritten patch for ShaderInstance$1#applyImport (m_142138_): preserves vanilla structure
 * for fabric-rendering-v1 ShaderProgramImportProcessorMixin while resolving namespaced GLSL
 * #moj_import paths (both relative and include) via ForgeHooksClient.getShaderImportLocation.
 */
@Mixin(targets = "net.minecraft.client.renderer.ShaderInstance$1", priority = 1100)
public abstract class ShaderImportConflictMixin {
    @Unique
    private String artynis$rawImport;

    @Unique
    private String artynis$rawBasePath;

    @Inject(method = "applyImport(ZLjava/lang/String;)Ljava/lang/String;", at = @At("HEAD"))
    private void artynis$captureRawImport(boolean isRelative, String importName, CallbackInfoReturnable<String> cir) {
        this.artynis$rawImport = importName;
        this.artynis$rawBasePath = null;
    }

    @WrapOperation(
            method = "applyImport(ZLjava/lang/String;)Ljava/lang/String;",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/FileUtil;normalizeResourcePath(Ljava/lang/String;)Ljava/lang/String;"
            )
    )
    private String artynis$captureBasePath(String combined, Operation<String> original) {
        if (this.artynis$rawImport != null && combined != null && combined.endsWith(this.artynis$rawImport)) {
            this.artynis$rawBasePath = combined.substring(0, combined.length() - this.artynis$rawImport.length());
        }
        return original.call(combined);
    }

    @ModifyVariable(
            method = "applyImport(ZLjava/lang/String;)Ljava/lang/String;",
            at = @At("STORE"),
            ordinal = 0,
            argsOnly = true
    )
    private String artynis$resolveForgeImport(String currentPath, boolean isRelative) {
        if (!KernelConfig.isEnabled()) {
            return currentPath;
        }
        return ClientShaderBridge.resolveImportLocation(
                this.artynis$rawBasePath, isRelative, this.artynis$rawImport, currentPath);
    }

    @Inject(method = "applyImport(ZLjava/lang/String;)Ljava/lang/String;", at = @At("RETURN"))
    private void artynis$clearRawImport(boolean isRelative, String importName, CallbackInfoReturnable<String> cir) {
        this.artynis$rawImport = null;
        this.artynis$rawBasePath = null;
    }
}
