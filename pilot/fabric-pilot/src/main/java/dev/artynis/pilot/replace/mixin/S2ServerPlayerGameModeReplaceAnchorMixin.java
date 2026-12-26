package dev.artynis.pilot.replace.mixin;

import net.minecraft.server.level.ServerPlayerGameMode;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(value = ServerPlayerGameMode.class, priority = 0)
public class S2ServerPlayerGameModeReplaceAnchorMixin {}
