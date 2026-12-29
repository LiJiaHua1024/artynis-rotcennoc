package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ClientModConflictBridge;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Handwritten patch for conflict method ClientPacketListener#m_205555_ (intermediary
 * method_38542, the synthetic handleBlockEntityData lambda): keeps the vanilla
 * BlockEntity.load call site that moonlight injects into, and routes the load through Forge's
 * BlockEntity.onDataPacket hook.
 */
@Mixin(value = ClientPacketListener.class, priority = 900)
public abstract class ClientPacketListenerConflictMixin {
    @Shadow
    @Final
    private Connection connection;

    @WrapOperation(
            method = "method_38542(Lnet/minecraft/class_2622;Lnet/minecraft/class_2586;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/class_2586;method_11014(Lnet/minecraft/class_2487;)V"
            ),
            remap = false
    )
    private void artynis$onDataPacket(
            BlockEntity blockEntity,
            CompoundTag tag,
            Operation<Void> original,
            @Local(argsOnly = true) ClientboundBlockEntityDataPacket packet
    ) {
        if (KernelConfig.isEnabled()) {
            ClientModConflictBridge.onDataPacket(blockEntity, this.connection, packet);
            return;
        }
        original.call(blockEntity, tag);
    }
}
