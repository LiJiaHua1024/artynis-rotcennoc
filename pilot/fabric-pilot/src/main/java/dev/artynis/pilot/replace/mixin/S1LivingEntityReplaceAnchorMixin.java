package dev.artynis.pilot.replace.mixin;

import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(value = LivingEntity.class, priority = 0)
public class S1LivingEntityReplaceAnchorMixin {}
