package io.github.lijiahua1024.rotcennoc.testmods.render.mixin;

import io.github.lijiahua1024.rotcennoc.testmods.render.client.RenderProbeState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * Mirrors fabric-rendering-v1 ShaderProgramImportProcessorMixin anchor on ShaderInstance$1#applyImport.
 */
@Mixin(targets = "net.minecraft.client.renderer.ShaderInstance$1", priority = 500)
public abstract class ShaderImportProbeMixin {
    @ModifyVariable(
            method = "applyImport(ZLjava/lang/String;)Ljava/lang/String;",
            at = @At("STORE"),
            ordinal = 0,
            argsOnly = true
    )
    private String artynis$probeImportVar(String id, boolean inline) {
        if (RenderProbeState.shaderProbeActive && id != null) {
            if (id.contains("probe_rel")) {
                RenderProbeState.shaderImportVarHits.add((inline ? "rel" : "inc") + ":probe_rel");
            } else if (id.contains("probe_inc")) {
                RenderProbeState.shaderImportVarHits.add((inline ? "rel" : "inc") + ":probe_inc");
            }
        }
        return id;
    }
}
