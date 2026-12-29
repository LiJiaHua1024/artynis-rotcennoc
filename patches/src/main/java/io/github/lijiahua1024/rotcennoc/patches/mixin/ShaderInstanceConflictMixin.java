package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.mojang.blaze3d.shaders.Program;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ClientShaderBridge;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.server.packs.resources.ResourceProvider;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Handwritten patch for ShaderInstance.<init>(ResourceProvider, String, VertexFormat) and
 * ShaderInstance#getOrCreate (m_173340_): keeps vanilla anchors intact for fabric-rendering-v1
 * ShaderProgramMixin while supporting Forge namespaced core shader JSON and stage lookups.
 */
@Mixin(value = ShaderInstance.class, priority = 1100)
public abstract class ShaderInstanceConflictMixin {
    @Mutable
    @Shadow
    @Final
    private String name;

    @ModifyArg(
            method = "<init>(Lnet/minecraft/server/packs/resources/ResourceProvider;Ljava/lang/String;Lcom/mojang/blaze3d/vertex/VertexFormat;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/resources/ResourceLocation;<init>(Ljava/lang/String;)V"
            ),
            allow = 1
    )
    private String artynis$rewriteCoreJsonId(String id) {
        if (!KernelConfig.isEnabled()) {
            return id;
        }
        return ClientShaderBridge.rewriteCoreJsonLocation(id, this.name);
    }

    @Inject(
            method = "<init>(Lnet/minecraft/server/packs/resources/ResourceProvider;Ljava/lang/String;Lcom/mojang/blaze3d/vertex/VertexFormat;)V",
            at = @At("RETURN")
    )
    private void artynis$normalizeMinecraftShaderName(CallbackInfo ci) {
        if (!KernelConfig.isEnabled() || this.name == null) {
            return;
        }
        if (this.name.startsWith("minecraft:")) {
            this.name = this.name.substring("minecraft:".length());
        }
    }

    @ModifyVariable(
            method = "getOrCreate",
            at = @At("STORE"),
            ordinal = 1
    )
    private static String artynis$rewriteStageId(String path, ResourceProvider provider, Program.Type type, String name) {
        if (!KernelConfig.isEnabled()) {
            return path;
        }
        return ClientShaderBridge.rewriteStagePath(path, name);
    }
}
