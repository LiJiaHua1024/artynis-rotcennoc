package io.github.lijiahua1024.rotcennoc.testmods.blocks.mixin;

import io.github.lijiahua1024.rotcennoc.testmods.blocks.BlocksProbeState;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.function.Consumer;

/**
 * Mimics modernfix BlocksMixin: @ModifyArg on rebuildCache's IdMapper.forEach and
 * @Redirect(require = 0) on Blocks.<clinit> BlockState.initCache().
 */
@Mixin(value = Blocks.class, priority = 1100)
abstract class BlocksProbeMixin {
    @SuppressWarnings({"unchecked", "rawtypes"})
    @ModifyArg(
            method = "rebuildCache",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/core/IdMapper;forEach(Ljava/util/function/Consumer;)V"),
            index = 0
    )
    private static Consumer<BlockState> artynis$getEmptyConsumer(Consumer<BlockState> original) {
        BlocksProbeState.modifyArgCalls++;
        return state -> {
        };
    }

    @Redirect(
            method = "<clinit>",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/state/BlockState;initCache()V"),
            require = 0
    )
    private static void artynis$skipCacheInit(BlockState state) {
        BlocksProbeState.redirectCalls++;
    }
}
