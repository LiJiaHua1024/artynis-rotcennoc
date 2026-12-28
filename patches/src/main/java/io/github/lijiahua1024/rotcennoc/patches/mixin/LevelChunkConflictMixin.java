package io.github.lijiahua1024.rotcennoc.patches.mixin;

import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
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

    @Unique
    private static final ThreadLocal<int[]> ARTYNIS_BE_STATE = ThreadLocal.withInitial(() -> new int[2]);

    @Inject(
            method = "getBlockEntity(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/chunk/LevelChunk$EntityCreationType;)Lnet/minecraft/world/level/block/entity/BlockEntity;",
            at = @At("HEAD")
    )
    private void artynis$recordRemovedState(
            BlockPos pos, LevelChunk.EntityCreationType creationType, CallbackInfoReturnable<BlockEntity> cir) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        int[] state = ARTYNIS_BE_STATE.get();
        int depth = state[0];
        state[0] = depth + 1;
        BlockEntity existing = this.getBlockEntities().get(pos);
        boolean hadRemoved = existing != null && existing.isRemoved();
        if (depth < 30) {
            if (hadRemoved) {
                state[1] |= (1 << depth);
            } else {
                state[1] &= ~(1 << depth);
            }
        }
    }

    @Inject(
            method = "getBlockEntity(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/chunk/LevelChunk$EntityCreationType;)Lnet/minecraft/world/level/block/entity/BlockEntity;",
            at = @At("RETURN"),
            cancellable = true
    )
    private void artynis$retryAfterRemovedEviction(
            BlockPos pos, LevelChunk.EntityCreationType creationType, CallbackInfoReturnable<BlockEntity> cir) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        int[] state = ARTYNIS_BE_STATE.get();
        int depth = state[0] - 1;
        state[0] = Math.max(0, depth);
        boolean hadRemoved = depth >= 0 && depth < 30 && (state[1] & (1 << depth)) != 0;
        if (hadRemoved && cir.getReturnValue() == null) {
            cir.setReturnValue(this.getBlockEntity(pos, creationType));
        }
    }
}
