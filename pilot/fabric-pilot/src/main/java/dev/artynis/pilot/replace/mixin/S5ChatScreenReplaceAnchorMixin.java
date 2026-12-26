package dev.artynis.pilot.replace.mixin;

import net.minecraft.client.gui.screens.ChatScreen;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(value = ChatScreen.class, priority = 0)
public class S5ChatScreenReplaceAnchorMixin {}
