package io.github.lijiahua1024.rotcennoc.testmods.structure.mixin;

import io.github.lijiahua1024.rotcennoc.testmods.structure.StructureProbeState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevelAccessor;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Mimics yungs-api StructureTemplate mixin: @Inject at placeEntities call in placeInWorld.
 */
@Mixin(StructureTemplate.class)
abstract class StructureProbeMixin {
    @Inject(
            method = "placeInWorld(Lnet/minecraft/world/level/ServerLevelAccessor;Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/levelgen/structure/templatesystem/StructurePlaceSettings;Lnet/minecraft/util/RandomSource;I)Z",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/level/levelgen/structure/templatesystem/StructureTemplate;placeEntities(Lnet/minecraft/world/level/ServerLevelAccessor;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/Mirror;Lnet/minecraft/world/level/block/Rotation;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/levelgen/structure/BoundingBox;Z)V"
            )
    )
    private void artynis$afterPlaceEntities(ServerLevelAccessor level, BlockPos pos, BlockPos pivot,
                                           StructurePlaceSettings settings, RandomSource random, int flags,
                                           CallbackInfoReturnable<Boolean> cir) {
        StructureProbeState.hits++;
    }
}
