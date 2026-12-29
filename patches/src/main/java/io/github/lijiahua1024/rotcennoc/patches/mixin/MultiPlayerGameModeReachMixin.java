package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ForgeRuntimeBridge;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.world.level.GameType;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Keeps the vanilla creative/survival constants in getPickRange as Fabric injection anchors,
 * then composes their modified result with Forge's BLOCK_REACH attribute value.
 */
@Mixin(MultiPlayerGameMode.class)
public abstract class MultiPlayerGameModeReachMixin {
    @Shadow
    @Final
    private Minecraft minecraft;

    @Shadow
    private GameType localPlayerMode;

    @ModifyReturnValue(method = "getPickRange()F", at = @At("RETURN"))
    private float artynis$composeForgeBlockReach(float original) {
        if (!KernelConfig.isEnabled() || this.minecraft.player == null) {
            return original;
        }
        return ForgeRuntimeBridge.composeClientBlockReach(
                original, this.minecraft.player, this.localPlayerMode.isCreative());
    }
}
