package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.DebugScreenOverlay;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

import java.util.List;

/**
 * Handwritten patch for conflict method DebugScreenOverlay#m_94078_ (getSystemInformation):
 * keeps the vanilla method body (including the local stores modernfix modifies) and appends the
 * entity type tag lines right after the Targeted Entity registry key line, matching Forge.
 */
@Mixin(DebugScreenOverlay.class)
public abstract class DebugScreenOverlayConflictMixin {
    @Shadow
    @Final
    private Minecraft minecraft;

    @WrapOperation(
            method = "getSystemInformation",
            at = @At(
                    value = "INVOKE",
                    target = "Ljava/util/List;add(Ljava/lang/Object;)Z",
                    ordinal = 10
            )
    )
    private boolean artynis$addTargetedEntityTags(
            List<String> list,
            Object value,
            Operation<Boolean> original
    ) {
        boolean added = original.call(list, value);
        if (KernelConfig.isEnabled()) {
            Entity entity = this.minecraft.crosshairPickEntity;
            if (entity != null) {
                entity.getType().builtInRegistryHolder().tags().forEach(t -> list.add("#" + t.location()));
            }
        }
        return added;
    }
}
