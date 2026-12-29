package io.github.lijiahua1024.rotcennoc.testmods.reach.mixin.client;

import net.minecraft.client.color.item.ItemColor;
import net.minecraft.client.color.item.ItemColors;
import net.minecraft.core.IdMapper;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Items;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Replicates fabric-api's ItemColorsMixin injection pattern: shadows the vanilla
 * IdMapper field and injects at the createDefault factory RETURN.
 */
@Mixin(ItemColors.class)
public abstract class ItemColorsProbeMixin {
    @Shadow
    @Final
    private IdMapper<ItemColor> itemColors;

    @Inject(method = "createDefault", at = @At("RETURN"))
    private static void artynis$probeRegister(CallbackInfoReturnable<ItemColors> cir) {
        io.github.lijiahua1024.rotcennoc.testmods.reach.client.ColorProbeState.lastCreatedItemColors = cir.getReturnValue();
        ((ItemColorsProbeMixin) (Object) cir.getReturnValue()).artynis$writeProbeColor();
    }

    private void artynis$writeProbeColor() {
        itemColors.addMapping((stack, tint) -> 0x778890 + tint,
                BuiltInRegistries.ITEM.getId(Items.BEDROCK));
    }
}
