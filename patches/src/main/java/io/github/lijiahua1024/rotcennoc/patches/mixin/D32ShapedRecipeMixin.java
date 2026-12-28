package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonSyntaxException;
import io.github.lijiahua1024.rotcennoc.kernel.bridge.ArtynisD32Bridge;
import net.minecraft.util.GsonHelper;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.ShapedRecipe;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * D32: Restores pure vanilla {@link ShapedRecipe#itemStackFromJson(JsonObject)} behavior while
 * deserializing Fabric mod recipes (ignoring Forge {@code CraftingHelper.getItemStack} extensions).
 */
@Mixin(ShapedRecipe.class)
public abstract class D32ShapedRecipeMixin {
    @Inject(method = "itemStackFromJson", at = @At("HEAD"), cancellable = true)
    private static void artynis$useVanillaItemStackFromJsonForFabric(
            JsonObject json, CallbackInfoReturnable<ItemStack> cir
    ) {
        if (!ArtynisD32Bridge.isInFabricDataScope()) {
            return;
        }
        Item item = ShapedRecipe.itemFromJson(json);
        if (json.has("data")) {
            throw new JsonParseException("Disallowed data tag found");
        }
        int count = GsonHelper.getAsInt(json, "count", 1);
        if (count < 1) {
            throw new JsonSyntaxException("Invalid output count: " + count);
        }
        cir.setReturnValue(new ItemStack(item, count));
    }
}
