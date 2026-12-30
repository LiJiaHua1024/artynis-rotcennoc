package io.github.lijiahua1024.rotcennoc.testmods.render.mixin;

import io.github.lijiahua1024.rotcennoc.testmods.render.client.RenderProbeState;
import net.minecraft.client.Minecraft;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.EntityHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.LocalCapture;

/**
 * Mirrors fabric-events-interaction-v0 MinecraftClientMixin#injectUseEntityCallback
 * exact anchor and 7-local CAPTURE_FAILHARD layout in Minecraft#startUseItem.
 */
@Mixin(value = Minecraft.class, priority = 500)
public abstract class StartUseItemProbeMixin {
    @Inject(
            method = "startUseItem",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;interactAt(Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/EntityHitResult;Lnet/minecraft/world/InteractionHand;)Lnet/minecraft/world/InteractionResult;"
            ),
            cancellable = true,
            locals = LocalCapture.CAPTURE_FAILHARD
    )
    private void artynis$probeUseEntity(
            CallbackInfo ci,
            InteractionHand[] hands,
            int i1,
            int i2,
            InteractionHand hand,
            ItemStack stack,
            EntityHitResult hitResult,
            Entity entity
    ) {
        if (!RenderProbeState.useEntityProbeActive) {
            return;
        }
        String entry = hand.name() + "|" + entity.getType() + "|" + stack.isEmpty() + "|" + (hands != null && hands.length == 2);
        RenderProbeState.useEntityProbeHits.add(entry);
        if (RenderProbeState.useEntityProbeCancel) {
            ci.cancel();
        }
    }
}
