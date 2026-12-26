package dev.artynis.pilot.replace.mixin;

import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(value = {ItemStack.class, Item.class}, priority = 0)
public class S3ItemStackReplaceAnchorMixin {}
