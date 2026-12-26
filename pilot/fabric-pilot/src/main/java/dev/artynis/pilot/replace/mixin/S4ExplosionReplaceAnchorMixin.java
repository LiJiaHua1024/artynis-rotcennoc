package dev.artynis.pilot.replace.mixin;

import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(value = {Explosion.class, BlockState.class}, priority = 0)
public class S4ExplosionReplaceAnchorMixin {}
