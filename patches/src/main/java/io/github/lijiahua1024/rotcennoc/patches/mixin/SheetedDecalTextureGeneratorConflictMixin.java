package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import com.mojang.blaze3d.vertex.SheetedDecalTextureGenerator;
import net.minecraft.core.Direction;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ClientRenderBridge;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * Handwritten patch for SheetedDecalTextureGenerator.endVertex: keeps the vanilla
 * Direction.getNearest call as the fabric-api redirect anchor and replaces the stored
 * direction with Forge's stable-direction result.
 */
@Mixin(SheetedDecalTextureGenerator.class)
public abstract class SheetedDecalTextureGeneratorConflictMixin {
    @ModifyVariable(method = "endVertex", at = @At("STORE"), ordinal = 0)
    private Direction artynis$useStableDirection(Direction original, @Local Vector3f vector3f) {
        if (!KernelConfig.isEnabled()) {
            return original;
        }
        return ClientRenderBridge.getNearestStable(vector3f.x(), vector3f.y(), vector3f.z());
    }
}
