package io.github.lijiahua1024.rotcennoc.testmods.render.mixin;

import com.mojang.blaze3d.shaders.Program;
import io.github.lijiahua1024.rotcennoc.testmods.render.client.RenderProbeState;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.server.packs.resources.ResourceProvider;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * Mirrors fabric-rendering-v1 ShaderProgramMixin anchors on ShaderInstance.<init> and getOrCreate.
 */
@Mixin(value = ShaderInstance.class, priority = 500)
public abstract class ShaderInstanceProbeMixin {
    @ModifyArg(
            method = "<init>(Lnet/minecraft/server/packs/resources/ResourceProvider;Ljava/lang/String;Lcom/mojang/blaze3d/vertex/VertexFormat;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/resources/ResourceLocation;<init>(Ljava/lang/String;)V"
            ),
            allow = 1
    )
    private String artynis$probeCtorArg(String id) {
        if (RenderProbeState.shaderProbeActive && id != null && id.contains("probe_shader")) {
            RenderProbeState.shaderCtorArgHits++;
        }
        return id;
    }

    @ModifyVariable(
            method = "getOrCreate",
            at = @At("STORE"),
            ordinal = 1
    )
    private static String artynis$probeStageVar(String path, ResourceProvider factory, Program.Type type, String name) {
        if (RenderProbeState.shaderProbeActive && name != null && name.contains("probe_shader")) {
            RenderProbeState.shaderStageVarTypes.add(type.name());
        }
        return path;
    }
}
