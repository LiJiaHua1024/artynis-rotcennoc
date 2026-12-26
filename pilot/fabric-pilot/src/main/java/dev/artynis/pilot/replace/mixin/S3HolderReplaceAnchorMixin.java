package dev.artynis.pilot.replace.mixin;

import net.minecraft.core.Holder;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(value = Holder.class, priority = 0)
public interface S3HolderReplaceAnchorMixin {}
