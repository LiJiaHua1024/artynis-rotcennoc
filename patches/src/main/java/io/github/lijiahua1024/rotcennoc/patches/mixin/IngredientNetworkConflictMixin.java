package io.github.lijiahua1024.rotcennoc.patches.mixin;

import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ForgeRuntimeBridge;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.crafting.Ingredient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Unlisted Fabric API conflict ({@code fabric-recipe-api-v1 :: IngredientMixin#injectFromPacket}):
 * Both Forge and Fabric API prefix custom network ingredients with sentinel varint {@code -1}
 * followed by the serializer {@link ResourceLocation}. Fabric's HEAD injector (priority 1000)
 * throws {@link IllegalArgumentException} for any serializer ID absent from Fabric's
 * {@code CustomIngredientSerializer} registry before Forge's {@code CraftingHelper.getIngredient}
 * can run. Intercepting at priority 900 dispatches registered Forge custom ingredients while
 * rewinding the buffer for all Fabric custom ingredients (D31), vanilla ingredients, and unknown IDs.
 */
@Mixin(value = Ingredient.class, priority = 900)
public abstract class IngredientNetworkConflictMixin {
    @Inject(
            method = "fromNetwork(Lnet/minecraft/network/FriendlyByteBuf;)Lnet/minecraft/world/item/crafting/Ingredient;",
            at = @At("HEAD"),
            cancellable = true
    )
    private static void artynis$readForgeCustomIngredient(
            FriendlyByteBuf buf, CallbackInfoReturnable<Ingredient> cir) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        int startIndex = buf.readerIndex();
        boolean consumed = false;
        try {
            if (buf.readVarInt() == -1) {
                ResourceLocation type = buf.readResourceLocation();
                if (!ForgeRuntimeBridge.hasFabricCustomIngredientSerializer(type)
                        && ForgeRuntimeBridge.hasForgeIngredientSerializer(type)) {
                    cir.setReturnValue(ForgeRuntimeBridge.getForgeIngredientFromNetwork(type, buf));
                    consumed = true;
                }
            }
        } finally {
            if (!consumed) {
                buf.readerIndex(startIndex);
            }
        }
    }
}
