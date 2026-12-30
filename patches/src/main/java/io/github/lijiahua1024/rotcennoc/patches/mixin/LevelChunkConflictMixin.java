package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalBooleanRef;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Map;

/**
 * Group 4 (LevelChunk#m_5685_ / getBlockEntity) conflict patch:
 * Preserves vanilla bytecode so Fabric {@code fabric-lifecycle-events-v1}'s
 * {@code server/WorldChunkMixin#onRemoveBlockEntity(Map, Object)} fires
 * {@code ServerBlockEntityEvents.BLOCK_ENTITY_UNLOAD} when evicting a removed block entity,
 * then retries once so pending NBT promotion or {@code IMMEDIATE} recreation runs just like Forge.
 */
@Mixin(value = LevelChunk.class, priority = 1500)
public abstract class LevelChunkConflictMixin {
    @Shadow
    public abstract @Nullable BlockEntity getBlockEntity(BlockPos pos, LevelChunk.EntityCreationType creationType);

    @Shadow
    public abstract Map<BlockPos, BlockEntity> getBlockEntities();

    @Inject(
            method = "getBlockEntity(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/chunk/LevelChunk$EntityCreationType;)Lnet/minecraft/world/level/block/entity/BlockEntity;",
            at = @At("HEAD")
    )
    private void artynis$recordRemovedState(
            BlockPos pos,
            LevelChunk.EntityCreationType creationType,
            CallbackInfoReturnable<BlockEntity> cir,
            @Share("hadRemoved") LocalBooleanRef hadRemoved) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        BlockEntity existing = this.getBlockEntities().get(pos);
        hadRemoved.set(existing != null && existing.isRemoved());
    }

    @Inject(
            method = "getBlockEntity(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/chunk/LevelChunk$EntityCreationType;)Lnet/minecraft/world/level/block/entity/BlockEntity;",
            at = @At("RETURN"),
            cancellable = true
    )
    private void artynis$retryAfterRemovedEviction(
            BlockPos pos,
            LevelChunk.EntityCreationType creationType,
            CallbackInfoReturnable<BlockEntity> cir,
            @Share("hadRemoved") LocalBooleanRef hadRemoved) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        if (hadRemoved.get()) {
            cir.setReturnValue(this.getBlockEntity(pos, creationType));
        }
    }
}
