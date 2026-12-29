package io.github.lijiahua1024.rotcennoc.testmods.reach.mixin.client;

import net.minecraft.client.color.block.BlockColor;
import net.minecraft.client.color.block.BlockColors;
import net.minecraft.core.IdMapper;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Blocks;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Replicates fabric-api's BlockColorsMixin injection pattern: shadows the vanilla
 * IdMapper field and injects at the createDefault factory RETURN. The probe color
 * registration only works while the vanilla field type and factory structure survive.
 */
@Mixin(BlockColors.class)
abstract class BlockColorsProbeMixin {
    @Shadow
    @Final
    private IdMapper<BlockColor> blockColors;

    @Inject(method = "createDefault", at = @At("RETURN"))
    private static void artynis$probeRegister(CallbackInfoReturnable<BlockColors> cir) {
        ((BlockColorsProbeMixin) (Object) cir.getReturnValue()).artynis$writeProbeColor();
    }

    private void artynis$writeProbeColor() {
        blockColors.addMapping((state, level, pos, tint) -> 0x334450 + tint,
                BuiltInRegistries.BLOCK.getId(Blocks.BEDROCK));
    }
}
